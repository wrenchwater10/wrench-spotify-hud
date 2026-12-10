package com.wrench.spotifyhud.spotify;

import java.util.Locale;

/**
 * One reading of the Windows media session, normalised and validated.
 *
 * <p>{@link #positionSec} is the position the media API reported, {@link #observedAtNanos} is when it
 * was read. The API updates lazily, so never use {@code positionSec} as it is - call
 * {@link #positionAt(long)}.
 */
public final class Track {

	public static final char SEPARATOR = '\u001f';
	public static final int MAX_TEXT_LENGTH = 512;
	public static final double MAX_EXTRAPOLATION_SEC = 3.0;

	private final String title;
	private final String artist;
	private final String album;
	private final String canonicalKey;
	private final double durationSec;
	private final double positionSec;
	private final boolean playing;
	private final long observedAtNanos;

	private Track(String title, String artist, String album, double durationSec, double positionSec,
			boolean playing, long observedAtNanos) {
		this.title = title;
		this.artist = artist;
		this.album = album;
		this.durationSec = durationSec;
		this.positionSec = positionSec;
		this.playing = playing;
		this.observedAtNanos = observedAtNanos;
		this.canonicalKey = title + SEPARATOR + artist + SEPARATOR + album + SEPARATOR + Math.round(durationSec);
	}

	/**
	 * Builds a track from raw session values, or null when the values do not describe a playable song.
	 */
	public static Track of(String title, String artist, String album, double durationSec, double positionSec,
			boolean playing, long observedAtNanos) {
		String safeTitle = title == null ? "" : title.trim();
		String safeArtist = artist == null ? "" : artist.trim();
		String safeAlbum = album == null ? "" : album.trim();

		if (safeTitle.isEmpty() || safeArtist.isEmpty()) {
			return null;
		}
		if (safeTitle.length() > MAX_TEXT_LENGTH || safeArtist.length() > MAX_TEXT_LENGTH
				|| safeAlbum.length() > MAX_TEXT_LENGTH) {
			return null;
		}
		if (!Double.isFinite(durationSec) || !Double.isFinite(positionSec) || durationSec < 0.0 || positionSec < 0.0) {
			return null;
		}

		return new Track(safeTitle, safeArtist, safeAlbum, durationSec, Math.min(positionSec, durationSec), playing,
				observedAtNanos);
	}

	/** A stand-in track, so the HUD editor can show a realistic preview while nothing plays. */
	public static Track preview() {
		return new Track("Midnight City", "M83", "Hurry Up, We're Dreaming", 244.0, 73.0, true, System.nanoTime());
	}

	public String title() {
		return title;
	}

	public String artist() {
		return artist;
	}

	public String album() {
		return album;
	}

	public double durationSec() {
		return durationSec;
	}

	public double positionSec() {
		return positionSec;
	}

	public boolean playing() {
		return playing;
	}

	public long observedAtNanos() {
		return observedAtNanos;
	}

	/** Identity of the song, used as the lyrics cache key. */
	public String canonicalKey() {
		return canonicalKey;
	}

	/**
	 * Position at {@code nowNanos}, extrapolated from the last reading but never by more than
	 * {@link #MAX_EXTRAPOLATION_SEC}.
	 */
	public double positionAt(long nowNanos) {
		double base = clamp(positionSec, 0.0, durationSec);
		if (!playing) {
			return base;
		}
		double elapsed = (nowNanos - observedAtNanos) / 1e9;
		return clamp(base + clamp(elapsed, 0.0, MAX_EXTRAPOLATION_SEC), 0.0, durationSec);
	}

	/** Serialised identity, used as a texture name. */
	public String shortKey() {
		return Integer.toHexString(canonicalKey.hashCode()) + Integer.toHexString(title.hashCode());
	}

	@Override
	public String toString() {
		return String.format(Locale.ROOT, "%s - %s (%.1f/%.1f s, %s)", title, artist, positionSec, durationSec,
				playing ? "playing" : "paused");
	}

	private static double clamp(double value, double min, double max) {
		return value < min ? min : Math.min(value, max);
	}
}
