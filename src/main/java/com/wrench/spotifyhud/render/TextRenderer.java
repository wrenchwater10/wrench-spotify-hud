package com.wrench.spotifyhud.render;

import com.wrench.spotifyhud.SpotifyHudConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Text measuring and drawing for both HUD widgets, with the vanilla font or the bundled Inter font.
 *
 * <p>{@code scale = 1} draws text as tall as chat text for both fonts. Code points that Inter does
 * not have, for example Japanese, are drawn with the vanilla font so no line turns into question
 * marks.
 */
public final class TextRenderer {

	/** Height of one line of vanilla text, in GUI pixels. */
	public static final float VANILLA_LINE_HEIGHT = 9f;

	public static float width(String text, float scale) {
		if (text == null || text.isEmpty() || scale <= 0f) {
			return 0f;
		}

		CustomFont custom = CustomFont.get();
		if (!usesCustomFont() || !custom.isReady()) {
			return vanillaFont().width(text) * scale;
		}

		float total = 0f;
		int index = 0;

		custom.prepare(text);

		while (index < text.length()) {
			int codePoint = text.codePointAt(index);
			int size = Character.charCount(codePoint);

			if (custom.supports(codePoint)) {
				total += custom.advance(codePoint);
			} else {
				total += vanillaFont().width(text.substring(index, index + size));
			}

			index += size;
		}

		return total * scale;
	}

	public static float lineHeight(float scale) {
		return VANILLA_LINE_HEIGHT * scale;
	}

	public static void draw(GuiGraphicsExtractor graphics, String text, float x, float y, int color, float scale) {
		if (text == null || text.isEmpty() || scale <= 0f) {
			return;
		}

		CustomFont custom = CustomFont.get();
		if (!usesCustomFont() || !custom.isReady()) {
			drawVanilla(graphics, text, x, y, color, scale);
			return;
		}

		float pen = x;
		int index = 0;
		custom.prepare(text);

		while (index < text.length()) {
			boolean supported = custom.supports(text.codePointAt(index));
			int start = index;

			while (index < text.length() && custom.supports(text.codePointAt(index)) == supported) {
				index += Character.charCount(text.codePointAt(index));
			}

			String run = text.substring(start, index);

			if (supported) {
				custom.draw(graphics, run, pen, y, color, scale);
				pen += custom.width(run, scale);
			} else {
				drawVanilla(graphics, run, pen, y, color, scale);
				pen += vanillaFont().width(run) * scale;
			}
		}
	}

	private static void drawVanilla(GuiGraphicsExtractor graphics, String text, float x, float y, int color,
			float scale) {
		graphics.pose().pushMatrix();
		graphics.pose().translate(x, y);
		graphics.pose().scale(scale, scale);
		graphics.text(vanillaFont(), text, 0, 0, color, false);
		graphics.pose().popMatrix();
	}

	/** Drawing without the config, for the editor preview. */
	public static void drawCentered(GuiGraphicsExtractor graphics, String text, float left, float right, float y,
			int color, float scale) {
		if (text == null || text.isEmpty()) {
			return;
		}

		float width = width(text, scale);
		draw(graphics, text, (left + right) / 2f - width / 2f, y, color, scale);
	}

	public static String ellipsize(String text, float limitWidth, float scale) {
		if (text == null || text.isEmpty() || width(text, scale) <= limitWidth) {
			return text == null ? "" : text;
		}

		String ellipsis = "…";
		int end = text.length();

		while (end > 0 && width(text.substring(0, end) + ellipsis, scale) > limitWidth) {
			end--;
		}

		if (end <= 0) {
			return ellipsis;
		}

		return text.substring(0, end).stripTrailing() + ellipsis;
	}

	private static Font vanillaFont() {
		return Minecraft.getInstance().font;
	}

	private static boolean usesCustomFont() {
		return SpotifyHudConfig.get().general.customFont;
	}

	private TextRenderer() {
	}
}
