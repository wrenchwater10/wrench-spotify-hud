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

/**
 * Album cover lookup for songs Windows has no thumbnail for.
 *
 * <p>No account and no token: the public iTunes Search API answers with a cover URL, and that image is
 * downloaded once. Blocking, so it belongs on a worker thread only.
 */
public final class AlbumArtClient {

	public sealed interface Result permits Found, Missing, Busy {
	}

	public record Found(byte[] bytes) implements Result {
	}

	public record Missing() implements Result {
	}

	public record Busy() implements Result {
	}

	private static final String SEARCH_URL = "https://itunes.apple.com/search";
	private static final String USER_AGENT = "SpotifyHUD-Fabric/1.0.0 (NowPlaying)";
	private static final int CONNECT_TIMEOUT_MILLIS = 4_000;
	private static final int READ_TIMEOUT_MILLIS = 8_000;
	private static final long DEADLINE_NANOS = 10_000_000_000L;
	private static final int MAX_SEARCH_BYTES = 256 * 1024;
	private static final int MAX_IMAGE_BYTES = 3 * 1024 * 1024;
	private static final int MAX_RESULTS = 10;
	private static final String SMALL_ART = "100x100bb";
	private static final String LARGE_ART = "600x600bb";

	/**
	 * Looks the cover of {@code track} up and downloads it, or returns {@link Missing} when there is
	 * none.
	 */
	public static Result fetch(Track track) {
		String artUrl = null;
		HttpResult search = request(searchUrl(track), MAX_SEARCH_BYTES, "application/json");

		if (search instanceof HttpOk ok) {
			artUrl = pickArtwork(ok.body(), track);
		} else if (search instanceof HttpBusy) {
			return new Busy();
		}

		if (artUrl == null) {
			return new Missing();
		}

		HttpResult image = request(artUrl, MAX_IMAGE_BYTES, "image/*");
		if (image instanceof HttpBusy) {
			return new Busy();
		}
		if (!(image instanceof HttpOk ok)) {
			return new Missing();
		}

		return looksLikeImage(ok.body()) ? new Found(ok.body()) : new Missing();
	}

	private static String searchUrl(Track track) {
		return SEARCH_URL + "?term=" + encode(track.title() + " " + track.artist()) + "&media=music&entity=song&limit="
				+ MAX_RESULTS;
	}

	/**
	 * Picks the cover of the entry with the same title, preferring the one by the same artist.
	 */
	private static String pickArtwork(byte[] body, Track track) {
		JsonArray results;

		try {
			JsonElement root = JsonParser.parseString(new String(body, StandardCharsets.UTF_8));
			if (!root.isJsonObject()) {
				return null;
			}
			results = root.getAsJsonObject().getAsJsonArray("results");
		} catch (RuntimeException error) {
			return null;
		}

		if (results == null) {
			return null;
		}

		String wantedTitle = LrclibClient.normalise(track.title());
		String wantedArtist = LrclibClient.normalise(track.artist());
		String fallback = null;

		for (JsonElement element : results) {
			if (!element.isJsonObject()) {
				continue;
			}

			JsonObject entry = element.getAsJsonObject();
			String title = string(entry, "trackName");
			String art = string(entry, "artworkUrl100");

			if (title == null || art == null || !LrclibClient.normalise(title).equals(wantedTitle)) {
				continue;
			}

			if (fallback == null) {
				fallback = art;
			}

			String artist = LrclibClient.normalise(stringOrEmpty(entry, "artistName"));
			if (artist.equals(wantedArtist)) {
				return large(art);
			}
		}

		return fallback == null ? null : large(fallback);
	}

	private static String large(String url) {
		return url.replace(SMALL_ART, LARGE_ART);
	}

	private static String encode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
	}

	private static boolean looksLikeImage(byte[] bytes) {
		if (bytes.length < 4) {
			return false;
		}

		boolean jpeg = (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8;
		boolean png = (bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G';

		return jpeg || png;
	}

	private static HttpResult request(String url, int maxBytes, String accept) {
		HttpURLConnection connection = null;

		try {
			connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
			connection.setRequestMethod("GET");
			connection.setConnectTimeout(CONNECT_TIMEOUT_MILLIS);
			connection.setReadTimeout(READ_TIMEOUT_MILLIS);
			connection.setRequestProperty("User-Agent", USER_AGENT);
			connection.setRequestProperty("Accept", accept);

			int code = connection.getResponseCode();

			if (code == 200) {
				byte[] body = readBody(connection, maxBytes);
				return body == null ? new HttpFailed() : new HttpOk(body);
			}
			if (code == 429 || code == 503) {
				return new HttpBusy();
			}

			return new HttpFailed();
		} catch (IOException | IllegalArgumentException error) {
			return new HttpFailed();
		} finally {
			if (connection != null) {
				connection.disconnect();
			}
		}
	}

	private static byte[] readBody(HttpURLConnection connection, int maxBytes) {
		long deadline = System.nanoTime() + DEADLINE_NANOS;

		try (InputStream stream = connection.getInputStream()) {
			byte[] buffer = new byte[16 * 1024];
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
				if (output.size() > maxBytes) {
					return null;
				}
			}

			return output.toByteArray();
		} catch (IOException error) {
			return null;
		}
	}

	private static String string(JsonObject object, String name) {
		JsonElement element = object.get(name);
		return (element != null && !element.isJsonNull() && element.isJsonPrimitive()) ? element.getAsString() : null;
	}

	private static String stringOrEmpty(JsonObject object, String name) {
		String value = string(object, name);
		return value == null ? "" : value;
	}

	private sealed interface HttpResult permits HttpOk, HttpFailed, HttpBusy {
	}

	private record HttpOk(byte[] body) implements HttpResult {
	}

	private record HttpFailed() implements HttpResult {
	}

	private record HttpBusy() implements HttpResult {
	}

	private AlbumArtClient() {
	}
}
