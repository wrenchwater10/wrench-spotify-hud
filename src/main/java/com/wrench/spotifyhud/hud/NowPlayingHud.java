package com.wrench.spotifyhud.hud;

import com.wrench.spotifyhud.SpotifyHudConfig;
import com.wrench.spotifyhud.render.ArtTextureCache;
import com.wrench.spotifyhud.render.HudDraw;
import com.wrench.spotifyhud.render.TextRenderer;
import com.wrench.spotifyhud.spotify.NowPlayingStrings;
import com.wrench.spotifyhud.spotify.Track;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;

/**
 * The Now Playing card: album cover, title, artist, live time and a scrubber bar, in a vertical card.
 *
 * <p>All layout numbers come from the original design.
 */
public final class NowPlayingHud {

	private static final float GAP = 4f;
	private static final float LINE_SPACING = 1f;
	private static final float BAR_GAP = 4f;
	private static final float BAR_HEIGHT = 2.5f;
	private static final float KNOB_DIAMETER = 5f;
	private static final float COVER_RADIUS = 3f;
	private static final float TITLE_FACTOR = 1.1f;
	private static final float ARTIST_FACTOR = 0.95f;
	private static final float TIME_FACTOR = 1.05f;
	private static final float TRACK_ALPHA = 0.35f;
	private static final float PLACEHOLDER_ALPHA = 0.25f;
	private static final float MIN_INNER = 24f;

	/** Width and height of the card, in GUI pixels. */
	public static float[] size(SpotifyHudConfig.NowPlaying cfg) {
		return new float[] { cfg.cardWidth, height(cfg) };
	}

	/** {x, y, width, height} of the card on a screen of the given size, in GUI pixels. */
	public static float[] bounds(SpotifyHudConfig.NowPlaying cfg, int screenWidth, int screenHeight) {
		float[] size = size(cfg);
		return new float[] { cfg.position.x(size[0], screenWidth), cfg.position.y(size[1], screenHeight), size[0],
				size[1] };
	}

	public static float height(SpotifyHudConfig.NowPlaying cfg) {
		float inner = innerWidth(cfg);
		float height = cfg.padding * 2f;

		if (cfg.showAlbumArt) {
			height += inner + GAP;
		}

		height += lineHeight(titleScale(cfg)) + lineHeight(artistScale(cfg)) + lineHeight(timeScale(cfg));

		if (cfg.showProgress) {
			height += BAR_GAP + Math.max(BAR_HEIGHT, KNOB_DIAMETER);
		}

		return height;
	}

	/** Draws the card with the live Spotify data of the snapshot. */
	public static void render(GuiGraphicsExtractor graphics, SpotifyHudConfig.NowPlaying cfg,
			SpotifyHudConfig.Position position, Track track, byte[] art, String mediaStatus, long nowNanos) {
		if (track == null) {
			if (!cfg.showStatus) {
				return;
			}

			String status = (mediaStatus == null || mediaStatus.isBlank()) ? NowPlayingStrings.NO_TRACK : mediaStatus;
			drawCard(graphics, cfg, position, null, NowPlayingStrings.PLACEHOLDER_TITLE, status, art, 0.0, 0.0, false,
					nowNanos);
			return;
		}

		if (!track.playing() && !cfg.showWhenPaused) {
			return;
		}

		drawCard(graphics, cfg, position, track, track.title(), track.artist(), art, track.positionAt(nowNanos),
				track.durationSec(), true, nowNanos);
	}

	private static void drawCard(GuiGraphicsExtractor graphics, SpotifyHudConfig.NowPlaying cfg,
			SpotifyHudConfig.Position position, Track track, String title, String artist, byte[] art, double elapsed,
			double total, boolean showTime, long nowNanos) {
		Minecraft minecraft = Minecraft.getInstance();
		int screenWidth = minecraft.getWindow().getGuiScaledWidth();
		int screenHeight = minecraft.getWindow().getGuiScaledHeight();

		float cardWidth = cfg.cardWidth;
		float cardHeight = height(cfg);
		float x = position.x(cardWidth, screenWidth);
		float y = position.y(cardHeight, screenHeight);
		float left = x + cfg.padding;
		float right = x + cardWidth - cfg.padding;
		float inner = innerWidth(cfg);

		HudDraw.roundedRect(graphics, x, y, x + cardWidth, y + cardHeight, cfg.cornerRadius, cfg.backgroundColor);

		// Keep the clip inside the screen: a clip outside it can break the frame while the card moves.
		int scissorLeft = Math.max(0, Math.round(x));
		int scissorTop = Math.max(0, Math.round(y));
		int scissorRight = Math.min(screenWidth, Math.round(x + cardWidth));
		int scissorBottom = Math.min(screenHeight, Math.round(y + cardHeight));

		if (scissorRight <= scissorLeft || scissorBottom <= scissorTop) {
			return;
		}

		graphics.enableScissor(scissorLeft, scissorTop, scissorRight, scissorBottom);

		try {
		float cursorY = y + cfg.padding;

		if (cfg.showAlbumArt) {
			drawCover(graphics, cfg, track, left, cursorY, inner, art);
			cursorY += inner + GAP;
		}

		float titleScale = titleScale(cfg);
		float artistScale = artistScale(cfg);
		float timeScale = timeScale(cfg);

		drawCentered(graphics, TextRenderer.ellipsize(title, inner, titleScale), left, right, cursorY, titleScale,
				cfg.textColor);
		cursorY += lineHeight(titleScale);

		drawCentered(graphics, TextRenderer.ellipsize(artist, inner, artistScale), left, right, cursorY, artistScale,
				cfg.secondaryColor);
		cursorY += lineHeight(artistScale);

		if (showTime) {
			drawTimestamp(graphics, cfg, left, right, cursorY, timeScale, elapsed, total);
		}
		cursorY += lineHeight(timeScale);

		if (cfg.showProgress) {
			// Drawn while idle too, an empty bar, so the card never shows a gap where it belongs.
			drawProgress(graphics, cfg, left, right, cursorY + BAR_GAP + KNOB_DIAMETER / 2f, elapsed, total);
		}
		} finally {
			graphics.disableScissor();
		}
	}

	/**
	 * Draws the cover, or a plain square of the same size while there is no cover, so the card never
	 * changes its layout.
	 */
	private static void drawCover(GuiGraphicsExtractor graphics, SpotifyHudConfig.NowPlaying cfg, Track track,
			float left, float top, float size, byte[] art) {
		ArtTextureCache.Entry entry = ArtTextureCache.get(track, art);

		if (entry == null) {
			HudDraw.roundedRect(graphics, left, top, left + size, top + size, COVER_RADIUS,
					HudDraw.fade(cfg.secondaryColor, PLACEHOLDER_ALPHA));
			return;
		}

		float scaleX = size / entry.width();
		float scaleY = size / entry.height();

		graphics.pose().pushMatrix();
		graphics.pose().translate(left, top);
		graphics.pose().scale(scaleX, scaleY);
		graphics.blit(RenderPipelines.GUI_TEXTURED, entry.id(), 0, 0, 0f, 0f, entry.width(), entry.height(),
				entry.width(), entry.height(), 0xFFFFFFFF);
		graphics.pose().popMatrix();
	}

	private static void drawCentered(GuiGraphicsExtractor graphics, String text, float left, float right, float y,
			float scale, int color) {
		if (text == null || text.isEmpty() || HudDraw.alpha(color) <= 0) {
			return;
		}

		float width = TextRenderer.width(text, scale);
		TextRenderer.draw(graphics, text, (left + right) / 2f - width / 2f, y, color, scale);
	}

	/**
	 * "2:11 /" in the bright colour, then the total in the muted one, both centred as one group.
	 */
	private static void drawTimestamp(GuiGraphicsExtractor graphics, SpotifyHudConfig.NowPlaying cfg, float left,
			float right, float y, float scale, double elapsed, double total) {
		boolean known = Double.isFinite(total) && total > 0.0;
		String primary = known ? NowPlayingStrings.time(elapsed) + " /" : NowPlayingStrings.time(elapsed);
		String secondary = known ? " " + NowPlayingStrings.time(total) : "";

		float primaryWidth = TextRenderer.width(primary, scale);
		float totalWidth = primaryWidth + TextRenderer.width(secondary, scale);
		float startX = (left + right) / 2f - totalWidth / 2f;

		TextRenderer.draw(graphics, primary, startX, y, cfg.textColor, scale);

		if (!secondary.isEmpty()) {
			TextRenderer.draw(graphics, secondary, startX + primaryWidth, y, cfg.secondaryColor, scale);
		}
	}

	private static void drawProgress(GuiGraphicsExtractor graphics, SpotifyHudConfig.NowPlaying cfg, float left,
			float right, float centerY, double elapsed, double total) {
		float top = centerY - BAR_HEIGHT / 2f;
		float bottom = centerY + BAR_HEIGHT / 2f;
		float radius = BAR_HEIGHT / 2f;
		float ratio = progressOf(elapsed, total);

		HudDraw.roundedRect(graphics, left, top, right, bottom, radius, HudDraw.fade(cfg.secondaryColor, TRACK_ALPHA));

		float filledRight = left + (right - left) * ratio;
		if (ratio > 0f) {
			HudDraw.roundedRect(graphics, left, top, filledRight, bottom, radius, cfg.accentColor);
		}

		float knobX = Math.max(left, Math.min(filledRight, right));
		HudDraw.roundedRect(graphics, knobX - KNOB_DIAMETER / 2f, centerY - KNOB_DIAMETER / 2f,
				knobX + KNOB_DIAMETER / 2f, centerY + KNOB_DIAMETER / 2f, KNOB_DIAMETER / 2f, cfg.accentColor);
	}

	/** 0..1, and 0 when the duration is unknown, so a bad reading never draws a broken bar. */
	private static float progressOf(double elapsed, double total) {
		if (!Double.isFinite(total) || total <= 0.0) {
			return 0f;
		}

		double ratio = elapsed / total;
		return Double.isFinite(ratio) ? (float) Math.max(0.0, Math.min(1.0, ratio)) : 0f;
	}

	private static float innerWidth(SpotifyHudConfig.NowPlaying cfg) {
		return Math.max(MIN_INNER, cfg.cardWidth - cfg.padding * 2f);
	}

	private static float titleScale(SpotifyHudConfig.NowPlaying cfg) {
		return cfg.textScale * TITLE_FACTOR;
	}

	private static float artistScale(SpotifyHudConfig.NowPlaying cfg) {
		return cfg.textScale * ARTIST_FACTOR;
	}

	private static float timeScale(SpotifyHudConfig.NowPlaying cfg) {
		return cfg.textScale * TIME_FACTOR;
	}

	private static float lineHeight(float scale) {
		return TextRenderer.lineHeight(scale) + LINE_SPACING;
	}

	private NowPlayingHud() {
	}
}
