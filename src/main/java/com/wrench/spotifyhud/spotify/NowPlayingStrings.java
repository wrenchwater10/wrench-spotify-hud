package com.wrench.spotifyhud.spotify;

/** Every user-facing string of the Now Playing card. */
public final class NowPlayingStrings {

	public static final String PLACEHOLDER_TITLE = "Now Playing";
	public static final String NO_TRACK = "Open Spotify desktop and play a song";
	public static final String PAUSED = "Paused";

	/** "2:11", or "0:00" for a missing or broken value. */
	public static String time(double seconds) {
		long whole = (Double.isFinite(seconds) && seconds > 0.0) ? (long) seconds : 0L;
		return (whole / 60) + ":" + String.format("%02d", whole % 60);
	}

	/** "2:11 / 3:48", or "2:11" when the duration is unknown. */
	public static String timestamp(double elapsed, double total) {
		String left = time(elapsed);
		return (Double.isFinite(total) && total > 0.0) ? left + " / " + time(total) : left;
	}

	private NowPlayingStrings() {
	}
}
