package com.wrench.spotifyhud.spotify;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * LRCLIB client. No account, no token, one host.
 */
public final class LrclibClient {

	private static final String BASE = "https://lrclib.net/api";
	private static final String USER_AGENT = "SpotifyHUD-Fabric/1.0.0 (SpotifyLyrics)";
	private static final int CONNECT_TIMEOUT_MILLIS = 4_000;
	private static final int READ_TIMEOUT_MILLIS = 10_000;
	private static final long DEADLINE_NANOS = 12_000_000_000L;
	private static final int MAX_BODY_BYTES = 512 * 1024;
	private static final long SEARCH_DELAY_MILLIS = 300L;
	private static final int MAX_SEARCH_RESULTS = 100;
	private static final double MATCH_DURATION_TOLERANCE_SEC = 2.0;
	private static final int DEFAULT_RETRY_SECONDS = 60;
	private static final Pattern WHITESPACE = Pattern.compile("\\s+");

	private static final DateTimeFormatter RFC_1123 = DateTimeFormatter.RFC_1123_DATE_TIME;

	/**
	 * Looks up the lyrics of {@code track}. Blocking; call it on a worker thread only.
	 */
	public static LyricsResult fetch(Track track) {
		long deadline = System.nanoTime() + DEADLINE_NANOS;
		String plainFallback = null;

		Response response = request(getUrl(track), deadline);

		if (response instanceof Ok ok) {
			JsonObject body = parseObject(ok.body());

			if (body != null && bool(body, "instrumental")) {
				return LyricsResult.instrumental();
			}

			String synced = string(body, "syncedLyrics");
			if (synced != null && !synced.isBlank()) {
				TimedLyrics timed = LrcParser.parse(synced);
				if (!timed.isEmpty()) {
					return LyricsResult.synced(timed);
				}
			}

			String plain = string(body, "plainLyrics");
			if (plain != null && !plain.isBlank()) {
				String first = LrcParser.firstPlainLine(plain);
				plainFallback = first.isEmpty() ? null : first;
			}
		} else if (response instanceof RateLimited limited) {
			return LyricsResult.rateLimited(limited.retryAfterSeconds());
		} else if (response instanceof Busy) {
			return LyricsResult.error(SpotifyStrings.PROVIDER_BUSY, 2);
		} else if (response instanceof Failed failed && failed.code() != 404) {
			return LyricsResult.error(SpotifyStrings.providerUnavailable(failed.code()), 30);
		}

		sleep(SEARCH_DELAY_MILLIS);

		LyricsResult searched = search(track, deadline);
		if (searched != null) {
			return searched;
		}

		return plainFallback != null ? LyricsResult.plain(plainFallback) : LyricsResult.notFound();
	}

	private static LyricsResult search(Track track, long deadline) {
		Response response = request(searchUrl(track), deadline);
		if (!(response instanceof Ok ok)) {
			return null;
		}

		JsonArray entries;
		try {
			JsonElement root = JsonParser.parseString(ok.body());
			if (!root.isJsonArray()) {
				return null;
			}
			entries = root.getAsJsonArray();
		} catch (RuntimeException error) {
			return null;
		}

		if (entries.size() > MAX_SEARCH_RESULTS) {
			return null;
		}

		JsonObject best = null;
		double bestScore = Double.MAX_VALUE;

		for (JsonElement element : entries) {
			if (!element.isJsonObject()) {
				continue;
			}

			JsonObject candidate = element.getAsJsonObject();
			String candidateTitle = string(candidate, "trackName");
			String candidateArtist = string(candidate, "artistName");

			if (candidateTitle == null || candidateArtist == null) {
				continue;
			}

			if (!normalise(candidateTitle).equals(normalise(track.title()))
					|| !normalise(candidateArtist).equals(normalise(track.artist()))) {
				continue;
			}

			Double duration = number(candidate, "duration");
			if (duration == null || Math.abs(duration - track.durationSec()) > MATCH_DURATION_TOLERANCE_SEC) {
				continue;
			}

			boolean albumDiffers = !normalise(stringOrEmpty(candidate, "albumName")).equals(normalise(track.album()));
			String synced = string(candidate, "syncedLyrics");

			double score = Math.abs(duration - track.durationSec()) + (albumDiffers ? 10.0 : 0.0)
					+ ((synced == null || synced.isBlank()) ? 100.0 : 0.0);

			if (score < bestScore) {
				bestScore = score;
				best = candidate;
			}
		}

		if (best == null) {
			return null;
		}

		String synced = string(best, "syncedLyrics");
		if (synced == null) {
			return null;
		}

		TimedLyrics timed = LrcParser.parse(synced);
		return timed.isEmpty() ? null : LyricsResult.synced(timed);
	}

	private static String getUrl(Track track) {
		StringBuilder builder = new StringBuilder(BASE).append("/get?track_name=").append(encode(track.title()))
				.append("&artist_name=").append(encode(track.artist()));

		if (!track.album().isBlank()) {
			builder.append("&album_name=").append(encode(track.album()));
		}
		if (track.durationSec() > 0) {
			builder.append("&duration=").append(Math.round(track.durationSec()));
		}

		return builder.toString();
	}

	private static String searchUrl(Track track) {
		return BASE + "/search?track_name=" + encode(track.title()) + "&artist_name=" + encode(track.artist());
	}

	private static String encode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
	}

	/**
	 * NFKC, lower case, curly quotes to ', dashes to -, whitespace collapsed.
	 */
	public static String normalise(String value) {
		if (value == null) {
			return "";
		}

		String folded = Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
				.replace('\u2018', '\'')
				.replace('\u2019', '\'')
				.replace('\u201C', '"')
				.replace('\u201D', '"')
				.replace('\u2013', '-')
				.replace('\u2014', '-');

		return WHITESPACE.matcher(folded).replaceAll(" ").trim();
	}

	private static Response request(String url, long deadline) {
		HttpURLConnection connection = null;

		try {
			connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
			connection.setRequestMethod("GET");
			connection.setConnectTimeout(CONNECT_TIMEOUT_MILLIS);
			connection.setReadTimeout(READ_TIMEOUT_MILLIS);
			connection.setRequestProperty("User-Agent", USER_AGENT);
			connection.setRequestProperty("Accept", "application/json");

			int code = connection.getResponseCode();

			return switch (code) {
				case 200 -> {
					byte[] body = readBody(connection, deadline);
					yield body == null ? new Failed(code) : new Ok(new String(body, StandardCharsets.UTF_8));
				}
				case 404 -> new NotFound();
				case 429 -> new RateLimited(retryAfterSeconds(connection));
				case 503 -> new Busy();
				default -> new Failed(code);
			};
		} catch (IOException | IllegalArgumentException error) {
			return new Failed(0);
		} finally {
			if (connection != null) {
				connection.disconnect();
			}
		}
	}

	private static byte[] readBody(HttpURLConnection connection, long deadline) {
		try (InputStream stream = connection.getInputStream()) {
			byte[] buffer = new byte[8 * 1024];
			ByteArrayOutputStream output = new ByteArrayOutputStream(8 * 1024);

			while (true) {
				if (System.nanoTime() > deadline) {
					return null;
				}

				int read = stream.read(buffer);
				if (read < 0) {
					break;
				}

				output.write(buffer, 0, read);
				if (output.size() > MAX_BODY_BYTES) {
					return null;
				}
			}

			return output.toByteArray();
		} catch (IOException error) {
			return null;
		}
	}

	private static int retryAfterSeconds(HttpURLConnection connection) {
		String header = connection.getHeaderField("Retry-After");
		if (header == null) {
			return DEFAULT_RETRY_SECONDS;
		}

		try {
			return Math.max(1, Integer.parseInt(header.trim()));
		} catch (NumberFormatException ignored) {
			// Not a number of seconds, try the HTTP date form.
		}

		try {
			long seconds = ZonedDateTime.parse(header, RFC_1123).toEpochSecond() - ZonedDateTime.now().toEpochSecond();
			return (int) Math.max(1, seconds);
		} catch (RuntimeException error) {
			return DEFAULT_RETRY_SECONDS;
		}
	}

	private static JsonObject parseObject(String body) {
		try {
			JsonElement root = JsonParser.parseString(body);
			return root.isJsonObject() ? root.getAsJsonObject() : null;
		} catch (RuntimeException error) {
			return null;
		}
	}

	private static String string(JsonObject object, String name) {
		if (object == null) {
			return null;
		}

		JsonElement element = object.get(name);
		return (element != null && !element.isJsonNull() && element.isJsonPrimitive()) ? element.getAsString() : null;
	}

	private static String stringOrEmpty(JsonObject object, String name) {
		String value = string(object, name);
		return value == null ? "" : value;
	}

	private static boolean bool(JsonObject object, String name) {
		JsonElement element = object.get(name);
		return element != null && element.isJsonPrimitive() && element.getAsBoolean();
	}

	private static Double number(JsonObject object, String name) {
		JsonElement element = object.get(name);
		if (element == null || !element.isJsonPrimitive()) {
			return null;
		}

		try {
			return element.getAsDouble();
		} catch (RuntimeException error) {
			return null;
		}
	}

	private static void sleep(long millis) {
		try {
			Thread.sleep(millis);
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
	}

	private sealed interface Response permits Ok, RateLimited, Failed, NotFound, Busy {
	}

	private record Ok(String body) implements Response {
	}

	private record RateLimited(int retryAfterSeconds) implements Response {
	}

	private record Failed(int code) implements Response {
	}

	private record NotFound() implements Response {
	}

	private record Busy() implements Response {
	}

	private LrclibClient() {
	}
}
