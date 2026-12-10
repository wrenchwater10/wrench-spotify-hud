package com.wrench.spotifyhud.spotify;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The one shared Spotify worker.
 *
 * <p>Consumers {@link #acquire(boolean, boolean)} it while they need it and release it again; the
 * worker runs while at least one consumer holds it. It owns the media scheduler, the HTTP executor and
 * the caches, so the render thread only ever reads {@link #snapshot()}.
 *
 * <p>A consumer says what it needs: the lyrics HUD asks for lyrics only, the Now Playing card for art
 * only, so neither pays for the other's lookups.
 */
public final class LyricsService {

	/** One immutable view of the worker, published about every 750 ms. */
	public record Snapshot(Track track, LyricsResult lyrics, String status, boolean loading, String media, byte[] art) {
	}

	private static final long POLL_INTERVAL_MILLIS = 750L;
	private static final long TRACK_MAX_AGE_NANOS = 4_000_000_000L;
	private static final int MAX_CACHE_ENTRIES = 16;
	private static final int MAX_ART_ENTRIES = 16;
	private static final long MIN_LOOKUP_GAP_NANOS = 1_000_000_000L;
	private static final long ART_MISS_TTL_NANOS = 600_000_000_000L;
	private static final long ART_BACKOFF_NANOS = 60_000_000_000L;

	private static final Logger LOGGER = LoggerFactory.getLogger("SpotifyHUD");
	private static final LyricsService INSTANCE = new LyricsService();
	private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");

	private final AtomicReference<Snapshot> snapshotRef = new AtomicReference<>(
			new Snapshot(null, null, idleStatus(), false, "", null));
	private final AtomicInteger consumers = new AtomicInteger();
	private final AtomicInteger artConsumers = new AtomicInteger();
	private final AtomicInteger lyricsConsumers = new AtomicInteger();
	private final Object lock = new Object();
	private Worker worker;

	public static LyricsService get() {
		return INSTANCE;
	}

	private static String idleStatus() {
		return WINDOWS ? SpotifyStrings.LOOKING_FOR_SPOTIFY : SpotifyStrings.WINDOWS_ONLY;
	}

	/** The latest snapshot. Safe to read from any thread. */
	public Snapshot snapshot() {
		return snapshotRef.get();
	}

	/** Starts the worker when the first consumer arrives. */
	public void acquire(boolean art, boolean lyrics) {
		synchronized (lock) {
			if (art) {
				artConsumers.incrementAndGet();
			}
			if (lyrics) {
				lyricsConsumers.incrementAndGet();
			}

			int count = consumers.incrementAndGet();
			if (count > 1 || worker != null) {
				return;
			}

			if (!WINDOWS) {
				snapshotRef.set(new Snapshot(null, null, SpotifyStrings.WINDOWS_ONLY, false, SpotifyStrings.WINDOWS_ONLY,
						null));
				return;
			}

			worker = new Worker(() -> lyricsConsumers.get() > 0, () -> artConsumers.get() > 0);
			worker.start();
		}
	}

	/** Stops the worker when the last consumer leaves. */
	public void release(boolean art, boolean lyrics) {
		synchronized (lock) {
			if (consumers.get() == 0) {
				return;
			}

			if (art && artConsumers.get() > 0) {
				artConsumers.decrementAndGet();
			}
			if (lyrics && lyricsConsumers.get() > 0) {
				lyricsConsumers.decrementAndGet();
			}

			if (consumers.decrementAndGet() > 0) {
				return;
			}

			stopWorker();
		}
	}

	/** Stops the worker whatever the consumer count says, for client shutdown. */
	public void shutdown() {
		synchronized (lock) {
			consumers.set(0);
			artConsumers.set(0);
			lyricsConsumers.set(0);
			stopWorker();
		}
	}

	private void stopWorker() {
		if (worker != null) {
			worker.stop();
			worker = null;
		}

		snapshotRef.set(new Snapshot(null, null, idleStatus(), false, "", null));
	}

	/**
	 * The worker itself: one scheduled media thread and one HTTP executor, both daemon threads.
	 */
	private final class Worker {

		private final BooleanSupplier wantsLyrics;
		private final BooleanSupplier wantsArt;

		private final ScheduledExecutorService mediaExecutor;
		private final java.util.concurrent.ExecutorService httpExecutor;
		private final AtomicBoolean running = new AtomicBoolean(true);

		private final AtomicReference<Track> trackRef = new AtomicReference<>();
		private final AtomicReference<String> lyricsKeyRef = new AtomicReference<>();
		private final AtomicReference<LyricsResult> lyricsRef = new AtomicReference<>();
		private final AtomicBoolean loadingRef = new AtomicBoolean(false);
		private final AtomicBoolean lookupInFlight = new AtomicBoolean(false);
		private volatile long lastLookupNanos;
		private volatile long lookupBlockedUntil;
		private volatile boolean sawSession;

		private final AtomicReference<String> artKeyRef = new AtomicReference<>();
		private final AtomicReference<byte[]> artRef = new AtomicReference<>();
		private final AtomicBoolean artInFlight = new AtomicBoolean(false);
		private volatile long artBlockedUntil;

		private final Map<String, CacheEntry> cache = new LinkedHashMap<>(MAX_CACHE_ENTRIES, 0.75f, true) {
			@Override
			protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> eldest) {
				return size() > MAX_CACHE_ENTRIES;
			}
		};
		private final Map<String, ArtEntry> artCache = new LinkedHashMap<>(MAX_ART_ENTRIES, 0.75f, true) {
			@Override
			protected boolean removeEldestEntry(Map.Entry<String, ArtEntry> eldest) {
				return size() > MAX_ART_ENTRIES;
			}
		};

		private String lastStatus = "";
		/** One reader for the whole session, so the cover is read once per song and not every poll. */
		private WindowsMediaSession reader;

		Worker(BooleanSupplier wantsLyrics, BooleanSupplier wantsArt) {
			this.wantsLyrics = wantsLyrics;
			this.wantsArt = wantsArt;
			this.mediaExecutor = Executors.newSingleThreadScheduledExecutor(runnable -> {
				Thread thread = new Thread(runnable, "SpotifyHUD-Media");
				thread.setDaemon(true);
				return thread;
			});
			this.httpExecutor = Executors.newSingleThreadExecutor(runnable -> {
				Thread thread = new Thread(runnable, "SpotifyHUD-HTTP");
				thread.setDaemon(true);
				return thread;
			});
		}

		void start() {
			mediaExecutor.scheduleWithFixedDelay(this::mediaTick, 0L, POLL_INTERVAL_MILLIS, TimeUnit.MILLISECONDS);
		}

		void stop() {
			running.set(false);
			mediaExecutor.shutdownNow();
			httpExecutor.shutdownNow();
		}

		/**
		 * Polls the media session. This is the only thread that touches WinRT, and it is a plain thread,
		 * never a virtual one - WinRT does not work on virtual threads.
		 */
		private void mediaTick() {
			if (!running.get()) {
				return;
			}

			try {
				if (reader == null) {
					reader = new WindowsMediaSession();
				}

				try {
					if (!reader.open()) {
						publish(SpotifyStrings.LOOKING_FOR_SPOTIFY);
						return;
					}

					Track track = reader.read();
					sawSession = reader.sawSpotifySession();

					if (track != null) {
						trackRef.set(track);

						if (wantsLyrics.getAsBoolean()) {
							considerLookup(track);
						}
						if (wantsArt.getAsBoolean()) {
							considerArt(track, reader.artwork());
						} else {
							clearArt();
						}
					} else {
						dropStaleTrack();
					}

					publish(null);
				} finally {
					reader.close();
				}
			} catch (RuntimeException | UnsatisfiedLinkError error) {
				LOGGER.warn("Spotify media reader stopped: {}", error.getMessage());
				publish(SpotifyStrings.PLAY_A_SONG);
			}
		}

		/**
		 * Queues a lyrics lookup when the song is not cached, none is running, and the provider did not
		 * ask us to wait.
		 */
		private void considerLookup(Track track) {
			if (System.nanoTime() < lookupBlockedUntil) {
				return;
			}

			LyricsResult cached = lookup(track.canonicalKey());
			if (cached != null) {
				if (!track.canonicalKey().equals(lyricsKeyRef.get())) {
					lyricsKeyRef.set(track.canonicalKey());
					lyricsRef.set(cached);
				}
				return;
			}

			if (!lookupInFlight.compareAndSet(false, true)) {
				return;
			}

			CompletableFuture.runAsync(() -> fetchLyrics(track), httpExecutor);
		}

		private void fetchLyrics(Track track) {
			if (!running.get() || !wantsLyrics.getAsBoolean()) {
				lookupInFlight.set(false);
				return;
			}

			long wait = lastLookupNanos + MIN_LOOKUP_GAP_NANOS - System.nanoTime();
			if (wait > 0) {
				try {
					Thread.sleep(Math.max(1L, wait / 1_000_000L));
				} catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
					lookupInFlight.set(false);
					return;
				}
			}

			loadingRef.set(true);
			publish(null);

			LyricsResult result;
			try {
				result = LrclibClient.fetch(track);
			} catch (RuntimeException error) {
				result = LyricsResult.error(SpotifyStrings.PROVIDER_BUSY, 30);
			}

			lastLookupNanos = System.nanoTime();

			Integer hint = result.retryHintSeconds();
			if (hint != null && result.kind() == LyricsResult.Kind.RATE_LIMITED) {
				lookupBlockedUntil = System.nanoTime() + hint * 1_000_000_000L;
			}

			store(track.canonicalKey(), result);

			Track current = trackRef.get();
			if (current != null && current.canonicalKey().equals(track.canonicalKey())) {
				lyricsKeyRef.set(track.canonicalKey());
				lyricsRef.set(result);
			}

			loadingRef.set(false);
			lookupInFlight.set(false);
			publish(null);
		}

		/** Takes the cover Windows gave us, or queues the art lookup fallback for this song. */
		private void considerArt(Track track, byte[] direct) {
			String key = track.canonicalKey();

			if (direct != null) {
				storeArt(key, direct, Long.MAX_VALUE);
				artKeyRef.set(key);
				artRef.set(direct);
				return;
			}

			// Already resolved for this song, either to bytes or to nothing.
			if (key.equals(artKeyRef.get())) {
				return;
			}

			ArtEntry entry = artEntry(key);
			if (entry != null) {
				artKeyRef.set(key);
				artRef.set(entry.bytes());
				return;
			}

			if (System.nanoTime() < artBlockedUntil || !artInFlight.compareAndSet(false, true)) {
				return;
			}

			CompletableFuture.runAsync(() -> fetchArt(track), httpExecutor);
		}

		private void fetchArt(Track track) {
			if (!running.get() || !wantsArt.getAsBoolean()) {
				artInFlight.set(false);
				return;
			}

			AlbumArtClient.Result result;
			try {
				result = AlbumArtClient.fetch(track);
			} catch (RuntimeException error) {
				result = new AlbumArtClient.Missing();
			}

			byte[] bytes = null;
			if (result instanceof AlbumArtClient.Found found) {
				bytes = found.bytes();
			} else if (result instanceof AlbumArtClient.Busy) {
				artBlockedUntil = System.nanoTime() + ART_BACKOFF_NANOS;
			}

			// A miss is remembered for a while, so a song without a cover is not looked up every tick.
			storeArt(track.canonicalKey(), bytes, System.nanoTime() + ART_MISS_TTL_NANOS);

			Track current = trackRef.get();
			if (current != null && current.canonicalKey().equals(track.canonicalKey())) {
				artKeyRef.set(track.canonicalKey());
				artRef.set(bytes);
			}

			artInFlight.set(false);
			publish(null);
		}

		private void dropStaleTrack() {
			Track track = trackRef.get();
			if (track == null) {
				return;
			}

			if (System.nanoTime() - track.observedAtNanos() > TRACK_MAX_AGE_NANOS) {
				trackRef.set(null);
				lyricsKeyRef.set(null);
				lyricsRef.set(null);
				clearArt();
			}
		}

		private void clearArt() {
			artKeyRef.set(null);
			artRef.set(null);
		}

		private LyricsResult lookup(String key) {
			synchronized (cache) {
				CacheEntry entry = cache.get(key);
				if (entry == null) {
					return null;
				}
				if (System.nanoTime() > entry.expiresAtNanos()) {
					cache.remove(key);
					return null;
				}
				return entry.result();
			}
		}

		private void store(String key, LyricsResult result) {
			synchronized (cache) {
				cache.put(key, new CacheEntry(result, expiryFor(result)));
			}
		}

		private ArtEntry artEntry(String key) {
			synchronized (artCache) {
				ArtEntry entry = artCache.get(key);
				if (entry == null) {
					return null;
				}
				if (System.nanoTime() > entry.expiresAtNanos()) {
					artCache.remove(key);
					return null;
				}
				return entry;
			}
		}

		private void storeArt(String key, byte[] bytes, long expiresAtNanos) {
			synchronized (artCache) {
				artCache.put(key, new ArtEntry(bytes, expiresAtNanos));
			}
		}

		/**
		 * Success is kept for the whole session, everything else carries the provider's hint plus up to
		 * 25 % jitter so that retries of different songs do not line up.
		 */
		private long expiryFor(LyricsResult result) {
			Integer hint = result.retryHintSeconds();
			if (hint == null) {
				return Long.MAX_VALUE;
			}

			double jitter = 1.0 + new Random().nextDouble() * 0.25;
			return System.nanoTime() + (long) (hint * jitter * 1e9);
		}

		private void publish(String forcedStatus) {
			Track track = trackRef.get();
			LyricsResult lyrics = track == null ? null : matchingLyrics(track);
			byte[] art = track == null ? null : matchingArt(track);
			String status = forcedStatus != null ? forcedStatus : statusFor(track, lyrics, sawSession);
			String media = mediaStatus(track, sawSession);

			snapshotRef.set(new Snapshot(track, lyrics, status, loadingRef.get(), media, art));

			if (!status.equals(lastStatus)) {
				lastStatus = status;
				LOGGER.info("Spotify lyrics: {}", status);
			}
		}

		private LyricsResult matchingLyrics(Track track) {
			LyricsResult lyrics = lyricsRef.get();
			return track.canonicalKey().equals(lyricsKeyRef.get()) ? lyrics : null;
		}

		private byte[] matchingArt(Track track) {
			byte[] art = artRef.get();
			return track.canonicalKey().equals(artKeyRef.get()) ? art : null;
		}

		private String statusFor(Track track, LyricsResult lyrics, boolean hasSession) {
			if (loadingRef.get()) {
				return SpotifyStrings.LOOKING_UP_LYRICS;
			}
			if (track == null) {
				return hasSession ? SpotifyStrings.PLAY_A_SONG : SpotifyStrings.LOOKING_FOR_SPOTIFY;
			}
			if (!track.playing()) {
				return SpotifyStrings.paused(NowPlayingStrings.PAUSED);
			}
			if (lyrics == null) {
				return SpotifyStrings.LOOKING_UP_LYRICS;
			}

			return lyrics.status();
		}

		private String mediaStatus(Track track, boolean hasSession) {
			if (track == null) {
				return hasSession ? NowPlayingStrings.NO_TRACK : SpotifyStrings.LOOKING_FOR_SPOTIFY;
			}
			if (!track.playing()) {
				return NowPlayingStrings.PAUSED;
			}

			return "";
		}

		private record CacheEntry(LyricsResult result, long expiresAtNanos) {
		}

		private record ArtEntry(byte[] bytes, long expiresAtNanos) {
		}
	}

	private interface BooleanSupplier {
		boolean getAsBoolean();
	}

	private LyricsService() {
	}
}
