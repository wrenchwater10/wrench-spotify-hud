package com.wrench.spotifyhud.hud;

import com.wrench.spotifyhud.SpotifyHudConfig;
import com.wrench.spotifyhud.render.HudDraw;
import com.wrench.spotifyhud.render.TextRenderer;
import com.wrench.spotifyhud.spotify.LyricsResult;
import com.wrench.spotifyhud.spotify.LyricsService;
import com.wrench.spotifyhud.spotify.SpotifyStrings;
import com.wrench.spotifyhud.spotify.TimedLyrics;
import com.wrench.spotifyhud.spotify.Track;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.List;

/**
 * The HUD element of the Spotify lyrics.
 *
 * <p>Layout: the first and the last line are shown alone, in between the previous line is dimmed above
 * and the next line dimmed below. Lines longer than Max width wrap over several rows, and every row
 * counts as a line of the box. Size changes are eased, and the box is always exactly as high as the
 * rows it draws.
 *
 * <p>It only reads an immutable snapshot - no IO, no HTTP and no sleeping happens here.
 */
public final class LyricsHud {

	private static final float MIN_WIDTH = 60f;
	private static final float MIN_WRAP_WIDTH = 40f;
	private static final float LINE_SPACING = 1f;
	private static final float DIM_FACTOR = 0.45f;
	private static final float PAUSED_FACTOR = 0.6f;
	private static final double ANIMATION_SECONDS = 0.2;
	private static final double EASE_SECONDS = 0.18;
	private static final float SLIDE_PX = 2f;
	private static final double SEEK_THRESHOLD_SEC = 1.25;
	private static final double MIN_LINE_SECONDS = 0.2;
	private static final double MAX_LINE_SECONDS = 18.0;
	private static final long MAX_FRAME_NANOS = 100_000_000L;
	private static final int MAX_ROWS_PER_LINE = 3;
	private static final float SETTLE = 0.01f;
	private static final float SETTLE_WIDTH = 0.25f;
	private static final float WIDTH_SLACK = 2f;
	private static final float CARD_GAP = 4f;

	private enum Role {
		PREVIOUS,
		CURRENT,
		NEXT
	}

	private record Line(String text, Role role) {
	}

	private record Row(String text, Role role, float width) {
	}

	private record View(List<Line> lines, double progress, double lineDuration, boolean paused) {
	}

	private static float animatedSlots = 1f;
	private static float animatedWidth;
	private static long lastEaseNanos;
	private static long animationStartNanos;
	private static String lastLine = "";
	private static int lastLineIndex = -1;
	private static double lastPosition;
	private static String lastSongKey;
	private static Object lastLyrics;

	/** Width and height of the box, in GUI pixels. */
	public static float[] size(SpotifyHudConfig.Lyrics cfg, LyricsService.Snapshot snapshot, long nowNanos) {
		List<Row> rows = buildRows(cfg, viewAt(cfg, snapshot, nowNanos, false));
		float needed = widestRow(rows) + cfg.padding * 2f + WIDTH_SLACK;

		float width = Math.max(Math.max(animatedWidth, MIN_WIDTH), needed);
		float height = lineHeight(cfg) * animatedSlots + cfg.padding * 2f;

		return new float[] { width, height };
	}

	/**
	 * {x, y, width, height} of the box on a screen of the given size. With Follow card on, the box
	 * sits right of the card and shares its bottom edge.
	 */
	public static float[] bounds(SpotifyHudConfig.Lyrics cfg, SpotifyHudConfig.Position position,
			SpotifyHudConfig.NowPlaying cardCfg, LyricsService.Snapshot snapshot, long nowNanos, int screenWidth,
			int screenHeight) {
		float[] size = size(cfg, snapshot, nowNanos);

		if (cfg.attachToCard && cardCfg != null && cardCfg.enabled) {
			float[] card = NowPlayingHud.bounds(cardCfg, screenWidth, screenHeight);
			return new float[] { card[0] + card[2] + CARD_GAP, card[1] + card[3] - size[1], size[0], size[1] };
		}

		return new float[] { position.x(size[0], screenWidth), position.y(size[1], screenHeight), size[0], size[1] };
	}

	public static void render(GuiGraphicsExtractor graphics, SpotifyHudConfig.Lyrics cfg,
			SpotifyHudConfig.Position position, SpotifyHudConfig.NowPlaying cardCfg, LyricsService.Snapshot snapshot,
			long nowNanos) {
		View view = viewAt(cfg, snapshot, nowNanos, true);
		List<Row> rows = buildRows(cfg, view);
		updateEasing(cfg, rows, nowNanos);

		Minecraft minecraft = Minecraft.getInstance();
		int screenWidth = minecraft.getWindow().getGuiScaledWidth();
		int screenHeight = minecraft.getWindow().getGuiScaledHeight();
		float[] bounds = bounds(cfg, position, cardCfg, snapshot, nowNanos, screenWidth, screenHeight);

		float boxWidth = bounds[2];
		float boxHeight = bounds[3];
		float x = bounds[0];
		float y = bounds[1];

		HudDraw.roundedRect(graphics, x, y, x + boxWidth, y + boxHeight, cfg.cornerRadius, cfg.backgroundColor);

		float step = lineHeight(cfg);
		float startX = x + cfg.padding;
		float animation = animationProgress(nowNanos);
		float contentBottom = y + boxHeight - cfg.padding;

		// Karaoke progress runs over all rows of the current line, measured by width.
		float[] prefixes = new float[rows.size()];
		float currentWidth = 0f;
		java.util.Arrays.fill(prefixes, -1f);

		for (int index = 0; index < rows.size(); index++) {
			Row row = rows.get(index);
			if (row.role() == Role.CURRENT) {
				prefixes[index] = currentWidth;
				currentWidth += row.width();
			}
		}

		// Keep the clip inside the screen: a clip outside it can break the frame while the box moves.
		int scissorLeft = Math.max(0, Math.round(x));
		int scissorTop = Math.max(0, Math.round(y));
		int scissorRight = Math.min(screenWidth, Math.round(x + boxWidth));
		int scissorBottom = Math.min(screenHeight, Math.round(y + boxHeight));

		if (scissorRight <= scissorLeft || scissorBottom <= scissorTop) {
			return;
		}

		graphics.enableScissor(scissorLeft, scissorTop, scissorRight, scissorBottom);

		try {
		int fromBottom = rows.size() - 1;

		for (int index = 0; index < rows.size(); index++) {
			Row row = rows.get(index);
			float roleAlpha = row.role() == Role.CURRENT ? animation : DIM_FACTOR;
			float pausedAlpha = view.paused() ? PAUSED_FACTOR : 1f;
			int color = HudDraw.fade(cfg.textColor, roleAlpha * pausedAlpha);
			float slide = row.role() == Role.CURRENT ? (1f - animation) * SLIDE_PX : 0f;
			float rowY = contentBottom - (fromBottom + 1) * step + slide;

			drawLine(graphics, row.text(), startX, rowY, color, cfg.textScale);

			if (row.role() == Role.CURRENT && cfg.karaoke && view.progress() > 0.0 && view.lineDuration() > 0.0) {
				drawKaraoke(graphics, cfg, row.text(), startX, rowY, step, view, prefixes[index], currentWidth);
			}

			fromBottom--;
		}
		} finally {
			graphics.disableScissor();
		}
	}

	private static void drawKaraoke(GuiGraphicsExtractor graphics, SpotifyHudConfig.Lyrics cfg, String text, float x,
			float y, float step, View view, float prefixWidth, float totalWidth) {
		if (totalWidth <= 0f) {
			return;
		}

		float fraction = (float) Math.max(0.0, Math.min(1.0, view.progress() / view.lineDuration()));
		float filled = fraction * totalWidth - prefixWidth;
		float rowWidth = TextRenderer.width(text, cfg.textScale);
		float clipRight = x + Math.max(0f, Math.min(filled, rowWidth));

		if (clipRight <= x) {
			return;
		}

		graphics.enableScissor(Math.round(x), Math.round(y), Math.round(clipRight), Math.round(y + step));

		try {
			TextRenderer.draw(graphics, text, x, y, cfg.accentColor, cfg.textScale);
		} finally {
			graphics.disableScissor();
		}
	}

	private static void drawLine(GuiGraphicsExtractor graphics, String text, float x, float y, int color,
			float scale) {
		if (text == null || text.isEmpty() || HudDraw.alpha(color) <= 0) {
			return;
		}

		TextRenderer.draw(graphics, text, x, y, color, scale);
	}

	/** Wraps the lines of {@code view} into rows that fit Max width. */
	private static List<Row> buildRows(SpotifyHudConfig.Lyrics cfg, View view) {
		float wrapWidth = Math.max(MIN_WRAP_WIDTH, cfg.maxWidth);
		List<Row> rows = new ArrayList<>(view.lines().size());

		for (Line line : view.lines()) {
			for (String part : wrap(cfg, line.text(), wrapWidth)) {
				rows.add(new Row(part, line.role(), TextRenderer.width(part, cfg.textScale)));
			}
		}

		if (rows.isEmpty()) {
			rows.add(new Row(SpotifyStrings.PLACEHOLDER, Role.CURRENT, 0f));
		}

		return rows;
	}

	/**
	 * Splits {@code text} into rows no wider than {@code width}. Very long words are split by
	 * character, and at most three rows are used; the rest of a longer line is cut with "…".
	 */
	private static List<String> wrap(SpotifyHudConfig.Lyrics cfg, String text, float width) {
		float scale = cfg.textScale;

		if (text == null || text.isEmpty()) {
			return List.of();
		}
		if (TextRenderer.width(text, scale) <= width) {
			return List.of(text);
		}

		String[] words = text.trim().split(" ");
		List<String> rows = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		int consumed = 0;
		boolean capped = false;

		for (String word : words) {
			if (word.isEmpty()) {
				continue;
			}

			String candidate = line.isEmpty() ? word : line + " " + word;

			if (TextRenderer.width(candidate, scale) <= width) {
				line = new StringBuilder(candidate);
				consumed++;
				continue;
			}

			if (!line.isEmpty()) {
				rows.add(line.toString());
				line = new StringBuilder();

				if (rows.size() >= MAX_ROWS_PER_LINE) {
					capped = true;
					break;
				}
			}

			String rest = word;
			while (TextRenderer.width(rest, scale) > width && rest.length() > 1) {
				int take = rest.length();
				while (take > 1 && TextRenderer.width(rest.substring(0, take), scale) > width) {
					take--;
				}

				rows.add(rest.substring(0, take));
				rest = rest.substring(take);

				if (rows.size() >= MAX_ROWS_PER_LINE) {
					capped = true;
					break;
				}
			}

			if (capped) {
				break;
			}

			line = new StringBuilder(rest);
			consumed++;
		}

		if (!capped && !line.isEmpty()) {
			rows.add(line.toString());
		}

		if (rows.isEmpty()) {
			return List.of(TextRenderer.ellipsize(text, width, scale));
		}

		if (consumed < words.length && !capped) {
			capped = true;
		}

		if (capped) {
			String last = rows.get(rows.size() - 1) + "…";
			rows.set(rows.size() - 1, TextRenderer.ellipsize(last, width, scale));
		}

		return rows;
	}

	/**
	 * Works out the lines to draw and restarts the line animation when the song or the line changes,
	 * or the player seeked.
	 */
	private static View viewAt(SpotifyHudConfig.Lyrics cfg, LyricsService.Snapshot snapshot, long nowNanos,
			boolean mutate) {
		Track track = snapshot.track();

		if (track == null || (!track.playing() && !cfg.showWhenPaused)) {
			return idleView(cfg, snapshot.status());
		}

		LyricsResult lyrics = snapshot.lyrics();

		if (lyrics == null || lyrics.timed() == null || lyrics.kind() != LyricsResult.Kind.SYNCED) {
			String plain = lyrics == null ? null : lyrics.plainLine();

			if (plain == null || plain.isBlank()) {
				return idleView(cfg, cfg.showStatus ? snapshot.status() : "");
			}

			return new View(List.of(new Line(plain, Role.CURRENT)), 0.0, 0.0, !track.playing());
		}

		TimedLyrics timed = lyrics.timed();
		double position = track.positionAt(nowNanos);
		int index = timed.lineAt(position);
		int lastIndex = timed.size() - 1;
		boolean paused = !track.playing();

		// Before the first line: show it dimmed instead of a placeholder.
		if (index < 0) {
			if (timed.isEmpty()) {
				return idleView(cfg, "");
			}

			return new View(List.of(new Line(timed.get(0).text(), Role.NEXT)), 0.0, 0.0, paused);
		}

		String current = timed.textAt(index, position);

		// Inside a long instrumental break the current line is blank: show the next one dimmed.
		if (current.isEmpty()) {
			String upcoming = null;
			if (index + 1 < timed.size()) {
				upcoming = timed.get(index + 1).text();
			} else if (index < timed.size()) {
				upcoming = timed.get(index).text();
			}

			if (upcoming == null) {
				return idleView(cfg, SpotifyStrings.LOOKING_UP_LYRICS);
			}

			return new View(List.of(new Line(upcoming, Role.NEXT)), 0.0, 0.0, paused);
		}

		boolean seeked = Math.abs(position - lastPosition) > SEEK_THRESHOLD_SEC;
		boolean jumped = lastLineIndex >= 0 && Math.abs(index - lastLineIndex) > 1;
		boolean songChanged = !track.canonicalKey().equals(lastSongKey) || lastLyrics != timed;

		if (mutate) {
			if (songChanged || jumped || seeked || !current.equals(lastLine)) {
				animationStartNanos = nowNanos;
			}

			lastLine = current;
			lastLineIndex = index;
			lastPosition = position;
			lastSongKey = track.canonicalKey();
			lastLyrics = timed;
		}

		double cueTime = timed.get(index).time();
		double progress = position - cueTime;
		double end = timed.nextTime(index, track.durationSec());
		double lineDuration = Math.max(MIN_LINE_SECONDS, Math.min(MAX_LINE_SECONDS, end - cueTime));

		List<Line> layout;

		if (cfg.lines != 3 || index == 0 || index == lastIndex) {
			layout = List.of(new Line(current, Role.CURRENT));
		} else {
			List<Line> lines = new ArrayList<>(3);

			if (index - 1 >= 0 && index - 1 < timed.size()) {
				lines.add(new Line(timed.get(index - 1).text(), Role.PREVIOUS));
			}
			lines.add(new Line(current, Role.CURRENT));
			if (index + 1 < timed.size()) {
				lines.add(new Line(timed.get(index + 1).text(), Role.NEXT));
			}

			layout = lines;
		}

		return new View(layout, progress, lineDuration, paused);
	}

	private static View idleView(SpotifyHudConfig.Lyrics cfg, String status) {
		Line placeholder = new Line(SpotifyStrings.PLACEHOLDER, Role.CURRENT);

		if (cfg.showStatus && status != null && !status.isEmpty()) {
			return new View(List.of(placeholder, new Line(status, Role.NEXT)), 0.0, 0.0, false);
		}

		return new View(List.of(placeholder), 0.0, 0.0, false);
	}

	private static void updateEasing(SpotifyHudConfig.Lyrics cfg, List<Row> rows, long nowNanos) {
		float targetSlots = rows.size();
		float targetWidth = Math.max(MIN_WIDTH,
				Math.min(widestRow(rows) + cfg.padding * 2f + WIDTH_SLACK, cfg.maxWidth + cfg.padding * 2f + WIDTH_SLACK));

		double elapsed = lastEaseNanos == 0L ? 0.0
				: Math.max(0L, Math.min(nowNanos - lastEaseNanos, MAX_FRAME_NANOS)) / 1e9;
		lastEaseNanos = nowNanos;

		if (animatedWidth <= 0f) {
			animatedWidth = targetWidth;
		}

		float step = (float) Math.max(0.0, Math.min(1.0, elapsed / EASE_SECONDS));

		animatedSlots += (targetSlots - animatedSlots) * step;
		if (Math.abs(targetSlots - animatedSlots) < SETTLE) {
			animatedSlots = targetSlots;
		}

		// Grow at once, so a wrapped line is never cut, but shrink smoothly.
		animatedWidth = targetWidth >= animatedWidth ? targetWidth
				: animatedWidth + (targetWidth - animatedWidth) * step;

		if (Math.abs(targetWidth - animatedWidth) < SETTLE_WIDTH) {
			animatedWidth = targetWidth;
		}
	}

	private static float widestRow(List<Row> rows) {
		float widest = 0f;
		for (Row row : rows) {
			widest = Math.max(widest, row.width());
		}
		return widest;
	}

	private static float animationProgress(long nowNanos) {
		if (animationStartNanos == 0L) {
			return 1f;
		}

		double elapsed = (nowNanos - animationStartNanos) / 1e9;
		return (float) Math.max(0.0, Math.min(1.0, elapsed / ANIMATION_SECONDS));
	}

	private static float lineHeight(SpotifyHudConfig.Lyrics cfg) {
		return TextRenderer.lineHeight(cfg.textScale) + LINE_SPACING;
	}

	private LyricsHud() {
	}
}
