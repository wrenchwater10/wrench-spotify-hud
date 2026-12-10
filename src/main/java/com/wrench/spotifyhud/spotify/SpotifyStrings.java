package com.wrench.spotifyhud.spotify;

/** Every user-facing string of the Spotify lyrics feature. */
public final class SpotifyStrings {

	public static final String WINDOWS_ONLY = "Spotify lyrics need Windows";
	public static final String LOOKING_FOR_SPOTIFY = "Looking for Spotify…";
	public static final String PLAY_A_SONG = "Open Spotify desktop and play a song";
	public static final String LOOKING_UP_LYRICS = "Looking up lyrics…";
	public static final String NO_LYRICS = "No lyrics found for this song";
	public static final String INSTRUMENTAL = "Instrumental track";
	public static final String RATE_LIMITED = "Lyrics service is busy, retrying later";
	public static final String PROVIDER_BUSY = "Lyrics service is busy, retrying";
	public static final String PLAIN_HINT = "No timed lyrics for this song";
	public static final String PAUSED_PREFIX = "Spotify paused: ";
	public static final String PLACEHOLDER = "Spotify Lyrics";

	public static String paused(String status) {
		return PAUSED_PREFIX + status;
	}

	public static String providerUnavailable(int code) {
		return "Lyrics service unavailable (HTTP " + code + ")";
	}

	private SpotifyStrings() {
	}
}
