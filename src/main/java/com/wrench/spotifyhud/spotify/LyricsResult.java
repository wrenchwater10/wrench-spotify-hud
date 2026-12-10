package com.wrench.spotifyhud.spotify;

/**
 * One lyrics lookup result. Immutable, so it can be handed to the render thread as it is.
 */
public final class LyricsResult {

	public enum Kind {
		SYNCED,
		PLAIN,
		INSTRUMENTAL,
		NOT_FOUND,
		RATE_LIMITED,
		ERROR
	}

	private final Kind kind;
	private final TimedLyrics timed;
	private final String plainLine;
	private final String status;
	private final int retryAfterSeconds;

	private LyricsResult(Kind kind, TimedLyrics timed, String plainLine, String status, int retryAfterSeconds) {
		this.kind = kind;
		this.timed = timed;
		this.plainLine = plainLine;
		this.status = status;
		this.retryAfterSeconds = retryAfterSeconds;
	}

	public static LyricsResult synced(TimedLyrics timed) {
		return new LyricsResult(Kind.SYNCED, timed, null, "", 0);
	}

	public static LyricsResult plain(String line) {
		return new LyricsResult(Kind.PLAIN, null, line, SpotifyStrings.PLAIN_HINT, 0);
	}

	public static LyricsResult instrumental() {
		return new LyricsResult(Kind.INSTRUMENTAL, null, null, SpotifyStrings.INSTRUMENTAL, 0);
	}

	public static LyricsResult notFound() {
		return new LyricsResult(Kind.NOT_FOUND, null, null, SpotifyStrings.NO_LYRICS, 0);
	}

	public static LyricsResult rateLimited(int seconds) {
		return new LyricsResult(Kind.RATE_LIMITED, null, null, SpotifyStrings.RATE_LIMITED, seconds);
	}

	public static LyricsResult error(String status, int retryAfterSeconds) {
		return new LyricsResult(Kind.ERROR, null, null, status, retryAfterSeconds);
	}

	public Kind kind() {
		return kind;
	}

	public TimedLyrics timed() {
		return timed;
	}

	public String plainLine() {
		return plainLine;
	}

	public String status() {
		return status;
	}

	public int retryAfterSeconds() {
		return retryAfterSeconds;
	}

	/** Seconds to wait before another try, or null when the result is final for the session. */
	public Integer retryHintSeconds() {
		return switch (kind) {
			case RATE_LIMITED -> Math.max(1, retryAfterSeconds);
			case ERROR -> Math.max(1, retryAfterSeconds);
			case NOT_FOUND -> 600;
			case INSTRUMENTAL -> 600;
			default -> null;
		};
	}
}
