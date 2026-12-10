package com.wrench.spotifyhud.spotify;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parser for LRC formatted lyrics, as LRCLIB returns them in {@code syncedLyrics}.
 */
public final class LrcParser {

	public static final int MAX_CUES = 4096;
	public static final int MAX_LINE_CHARS = 240;
	public static final int MAX_INPUT_BYTES = 256 * 1024;
	private static final double MAX_OFFSET_SEC = 60.0;

	private static final Pattern TIMESTAMP = Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]");
	private static final Pattern WORD_TIMING = Pattern.compile("<\\d{1,3}:\\d{2}(?:\\.\\d+)?>");
	private static final Pattern OFFSET = Pattern.compile("\\[offset:\\s*([+-]?\\d+)\\s*]", Pattern.CASE_INSENSITIVE);

	/**
	 * Parses {@code syncedLyrics} into ordered cues. Returns an empty timeline when the text holds no
	 * usable timestamp, so the caller can fall back to the plain lyrics.
	 */
	public static TimedLyrics parse(String syncedLyrics) {
		if (syncedLyrics == null || syncedLyrics.isBlank() || syncedLyrics.length() > MAX_INPUT_BYTES) {
			return new TimedLyrics(List.of());
		}

		double offsetSec = parseOffset(syncedLyrics);
		List<Cue> cues = new ArrayList<>();

		for (String rawLine : syncedLyrics.split("\\R")) {
			Matcher stamped = TIMESTAMP.matcher(rawLine);
			List<int[]> ranges = new ArrayList<>();
			List<String[]> groups = new ArrayList<>();

			while (stamped.find()) {
				ranges.add(new int[] { stamped.end() });
				groups.add(new String[] { stamped.group(1), stamped.group(2), stamped.group(3) });
			}

			if (groups.isEmpty()) {
				continue;
			}

			String text = cleanLine(rawLine.substring(ranges.get(ranges.size() - 1)[0]));
			if (text.isEmpty()) {
				continue;
			}

			for (String[] group : groups) {
				int minutes;
				int seconds;
				try {
					minutes = Integer.parseInt(group[0]);
					seconds = Integer.parseInt(group[1]);
				} catch (NumberFormatException ignored) {
					continue;
				}

				if (seconds >= 60) {
					continue;
				}

				double fraction = fractionSeconds(group[2]);
				double time = Math.max(0.0, minutes * 60 + seconds + fraction - offsetSec);
				cues.add(new Cue(time, text));

				if (cues.size() >= MAX_CUES) {
					break;
				}
			}

			if (cues.size() >= MAX_CUES) {
				break;
			}
		}

		if (cues.isEmpty()) {
			return new TimedLyrics(List.of());
		}

		cues.sort((a, b) -> Double.compare(a.time(), b.time()));
		return new TimedLyrics(mergeSameTime(cues));
	}

	/** Turns untimed lyrics into one short static line. */
	public static String firstPlainLine(String plainLyrics) {
		if (plainLyrics == null || plainLyrics.isBlank() || plainLyrics.length() > MAX_INPUT_BYTES) {
			return "";
		}

		int count = 0;
		for (String rawLine : plainLyrics.split("\\R")) {
			if (count++ >= 512) {
				break;
			}

			String line = cleanLine(rawLine, 96);
			if (!line.isEmpty()) {
				return line;
			}
		}

		return "";
	}

	private static double parseOffset(String text) {
		double offset = 0.0;
		Matcher matcher = OFFSET.matcher(text);

		while (matcher.find()) {
			try {
				double millis = Double.parseDouble(matcher.group(1));
				offset = clamp(millis / 1000.0, -MAX_OFFSET_SEC, MAX_OFFSET_SEC);
			} catch (NumberFormatException ignored) {
				// Keep the previous offset.
			}
		}

		return offset;
	}

	private static double fractionSeconds(String digits) {
		if (digits == null || digits.isEmpty()) {
			return 0.0;
		}

		return switch (digits.length()) {
			case 1 -> safeDouble(digits) / 10.0;
			case 2 -> safeDouble(digits) / 100.0;
			case 3 -> safeDouble(digits) / 1000.0;
			default -> 0.0;
		};
	}

	private static double safeDouble(String value) {
		try {
			return Double.parseDouble(value);
		} catch (NumberFormatException ignored) {
			return 0.0;
		}
	}

	private static String cleanLine(String rawLine) {
		return cleanLine(rawLine, MAX_LINE_CHARS);
	}

	private static String cleanLine(String rawLine, int limit) {
		String withoutTimings = WORD_TIMING.matcher(rawLine).replaceAll("");
		StringBuilder builder = new StringBuilder(withoutTimings.length());

		for (int index = 0; index < withoutTimings.length(); index++) {
			char value = withoutTimings.charAt(index);
			if (value == '§' || value < 0x20 || value == 0x7F) {
				continue;
			}

			builder.append(value);
			if (builder.length() >= limit) {
				break;
			}
		}

		return builder.toString().trim();
	}

	private static List<Cue> mergeSameTime(List<Cue> cues) {
		List<Cue> merged = new ArrayList<>(cues.size());
		Cue pending = null;

		for (Cue cue : cues) {
			if (pending != null && pending.time() == cue.time()) {
				String text = pending.text() + " / " + cue.text();
				pending = new Cue(pending.time(), text.length() > MAX_LINE_CHARS ? text.substring(0, MAX_LINE_CHARS) : text);
			} else {
				if (pending != null) {
					merged.add(pending);
				}
				pending = cue;
			}
		}

		if (pending != null) {
			merged.add(pending);
		}

		return merged;
	}

	private static double clamp(double value, double min, double max) {
		return value < min ? min : Math.min(value, max);
	}

	private LrcParser() {
	}
}
