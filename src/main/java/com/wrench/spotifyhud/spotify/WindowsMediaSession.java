package com.wrench.spotifyhud.spotify;

import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

/**
 * Reads the Windows media session through WinRT and picks the Spotify one.
 *
 * <p>Not thread safe: one instance belongs to the one platform thread that owns it, see
 * {@link LyricsService}. Nothing here may run on a virtual thread.
 */
final class WindowsMediaSession {

	private static final String CLASS_ID = "Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager";
	private static final int MAX_SESSIONS = 256;
	private static final int MAX_ID_CHARS = 1024;
	private static final int MAX_TEXT_CHARS = 512;
	private static final int THUMBNAIL_SLOT = 15;
	private static final int MAX_ART_BYTES = 3 * 1024 * 1024;
	private static final double TICKS_PER_SECOND = 10_000_000.0;
	private static final long MAX_CATCH_UP_TICKS = 36_000_000_000L;

	private Pointer manager;
	private boolean started;
	private boolean sawSpotifySession;
	private byte[] artwork;
	private String artworkKey;

	/** True when the last {@link #read()} found a Spotify session, even when it had no song loaded. */
	boolean sawSpotifySession() {
		return sawSpotifySession;
	}

	/**
	 * Encoded album cover of the song the last read found, read from the session thumbnail. It is only
	 * filled when the song changed, and it is null when Windows has no thumbnail for it.
	 */
	byte[] artwork() {
		return artwork;
	}

	/** Initialises WinRT for the calling thread. */
	boolean open() {
		if (!WinRt.roInitialize()) {
			return false;
		}

		started = true;
		return true;
	}

	void close() {
		releaseManager();

		if (started) {
			WinRt.roUninitialize();
			started = false;
		}
	}

	/**
	 * Reads the current Spotify track, or null when Spotify is not running or has nothing loaded.
	 */
	Track read() {
		artwork = null;

		Pointer manager = obtainManager();
		if (manager == null) {
			return null;
		}

		Pointer sessions = sessions(manager);
		if (sessions == null) {
			return null;
		}

		try {
			Pointer chosen = pickSpotifySession(sessions);
			sawSpotifySession = chosen != null;

			if (chosen == null) {
				return null;
			}

			try {
				return readTrack(chosen);
			} finally {
				WinRt.release(chosen);
			}
		} finally {
			WinRt.release(sessions);
		}
	}

	private Pointer obtainManager() {
		if (manager != null) {
			return manager;
		}

		Pointer factory = WinRt.activationFactory(CLASS_ID, WinRt.IID_SESSION_MANAGER_STATICS);
		if (factory == null) {
			return null;
		}

		try {
			PointerByReference operation = new PointerByReference();

			// Slot 6 of the statics interface: RequestAsync.
			if (WinRt.call(factory, 6, operation) < 0) {
				return null;
			}

			Pointer request = operation.getValue();
			if (request == null) {
				return null;
			}

			try {
				Pointer obtained = WinRt.await(request);
				manager = obtained;
				return obtained;
			} finally {
				WinRt.release(request);
			}
		} finally {
			WinRt.release(factory);
		}
	}

	private Pointer sessions(Pointer manager) {
		PointerByReference out = new PointerByReference();

		// Slot 7: GetSessions.
		if (WinRt.call(manager, 7, out) < 0) {
			releaseManager();
			return null;
		}

		return out.getValue();
	}

	/**
	 * Returns the first playing Spotify session, or else the first Spotify session. All other sessions
	 * are released on the way.
	 */
	private Pointer pickSpotifySession(Pointer collection) {
		IntByReference count = new IntByReference();

		// Slot 7: IVectorView.Size.
		if (WinRt.call(collection, 7, count) < 0) {
			return null;
		}

		Pointer idle = null;
		Pointer playing = null;

		try {
			int sessions = Math.max(0, Math.min(count.getValue(), MAX_SESSIONS));

			for (int index = 0; index < sessions; index++) {
				PointerByReference out = new PointerByReference();

				// Slot 6: IVectorView.GetAt.
				if (WinRt.call(collection, 6, index, out) < 0) {
					continue;
				}

				Pointer session = out.getValue();
				if (session == null) {
					continue;
				}

				String id = WinRt.stringProperty(session, 6, MAX_ID_CHARS);
				if (id == null || !id.toLowerCase().contains("spotify")) {
					WinRt.release(session);
					continue;
				}

				boolean isPlaying = isPlaying(session);

				if (isPlaying && playing == null) {
					playing = session;
				} else if (!isPlaying && idle == null) {
					idle = session;
				} else {
					WinRt.release(session);
				}
			}

			Pointer chosen = playing != null ? playing : idle;
			if (chosen != playing) {
				WinRt.release(playing);
			} else {
				WinRt.release(idle);
			}

			return chosen;
		} catch (RuntimeException error) {
			WinRt.release(playing);
			WinRt.release(idle);
			throw error;
		}
	}

	private boolean isPlaying(Pointer session) {
		Pointer info = playbackInfo(session);
		if (info == null) {
			return false;
		}

		try {
			Integer status = WinRt.intProperty(info, 7);
			return status != null && status == 4;
		} finally {
			WinRt.release(info);
		}
	}

	private Pointer playbackInfo(Pointer session) {
		PointerByReference out = new PointerByReference();

		// Slot 9: GetPlaybackInfo.
		if (WinRt.call(session, 9, out) < 0) {
			return null;
		}

		return out.getValue();
	}

	private Track readTrack(Pointer session) {
		boolean playing = isPlaying(session);

		Pointer properties = mediaProperties(session);
		if (properties == null) {
			return null;
		}

		Pointer thumbnail = null;

		try {
			String title = WinRt.stringProperty(properties, 6, MAX_TEXT_CHARS);
			String artist = WinRt.stringProperty(properties, 9, MAX_TEXT_CHARS);
			String album = WinRt.stringProperty(properties, 10, MAX_TEXT_CHARS);
			thumbnail = WinRt.objectProperty(properties, THUMBNAIL_SLOT);

			PointerByReference timelineRef = new PointerByReference();

			// Slot 8: GetTimelineProperties.
			if (WinRt.call(session, 8, timelineRef) < 0) {
				return null;
			}

			Pointer timeline = timelineRef.getValue();
			if (timeline == null) {
				return null;
			}

			Long durationTicks;
			Long positionTicks;
			Long lastUpdatedTicks;

			try {
				durationTicks = WinRt.longProperty(timeline, 7);
				positionTicks = WinRt.longProperty(timeline, 10);
				lastUpdatedTicks = WinRt.longProperty(timeline, 11);
			} finally {
				WinRt.release(timeline);
			}

			if (durationTicks == null || positionTicks == null) {
				return null;
			}

			double positionSec = positionTicks / TICKS_PER_SECOND;

			// The media API updates the position lazily, so add the time since it last did while playing.
			if (playing && lastUpdatedTicks != null && lastUpdatedTicks > 0L) {
				long elapsed = Math.max(0L, Math.min(WinRt.nowTicks() - lastUpdatedTicks, MAX_CATCH_UP_TICKS));
				positionSec += elapsed / TICKS_PER_SECOND;
			}

			Track track = Track.of(title, artist, album, durationTicks / TICKS_PER_SECOND, positionSec, playing,
					System.nanoTime());

			if (track == null) {
				return null;
			}

			readArtwork(track, thumbnail);
			return track;
		} finally {
			WinRt.release(thumbnail);
			WinRt.release(properties);
		}
	}

	/**
	 * Reads the cover of {@code track} once per song. A failure is not retried for that song, the art
	 * lookup fallback takes over instead.
	 */
	private void readArtwork(Track track, Pointer thumbnail) {
		if (track.canonicalKey().equals(artworkKey)) {
			return;
		}

		artworkKey = track.canonicalKey();
		artwork = thumbnail == null ? null : runSafely(thumbnail);
	}

	private byte[] runSafely(Pointer thumbnail) {
		try {
			return WinRt.readStream(thumbnail, MAX_ART_BYTES);
		} catch (RuntimeException error) {
			return null;
		}
	}

	private Pointer mediaProperties(Pointer session) {
		PointerByReference operationRef = new PointerByReference();

		// Slot 7: TryGetMediaPropertiesAsync.
		if (WinRt.call(session, 7, operationRef) < 0) {
			return null;
		}

		Pointer operation = operationRef.getValue();
		if (operation == null) {
			return null;
		}

		try {
			return WinRt.await(operation);
		} finally {
			WinRt.release(operation);
		}
	}

	private void releaseManager() {
		WinRt.release(manager);
		manager = null;
	}
}
