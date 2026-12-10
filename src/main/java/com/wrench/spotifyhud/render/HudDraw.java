package com.wrench.spotifyhud.render;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Small drawing helpers: rounded rectangles and colour fading. */
public final class HudDraw {

	/**
	 * A filled rectangle with rounded corners.
	 *
	 * <p>The body is built from {@code fill} calls and the corners come from a smooth mask, so the
	 * corners look round and not like a stair of whole pixels. Small radii, like a progress bar, stay
	 * plain rectangles because a mask would not make them look better.
	 */
	public static void roundedRect(GuiGraphicsExtractor graphics, float x1, float y1, float x2, float y2, float radius,
			int color) {
		int left = Math.round(x1);
		int top = Math.round(y1);
		int right = Math.round(x2);
		int bottom = Math.round(y2);

		if (right <= left || bottom <= top) {
			return;
		}

		int width = right - left;
		int height = bottom - top;
		int corner = (int) Math.min(Math.min(radius, width / 2f), height / 2f);

		if (corner <= 1) {
			graphics.fill(left, top, right, bottom, color);
			return;
		}

		if (CornerMask.isReady()) {
			CornerMask.draw(graphics, left, top, right, bottom, corner, color);
			return;
		}

		fillCorners(graphics, left, top, right, bottom, corner, color);
	}

	/**
	 * Whole-pixel corners with a soft outer pixel, used only while the smooth mask is not ready.
	 */
	private static void fillCorners(GuiGraphicsExtractor graphics, int left, int top, int right, int bottom, int corner,
			int color) {
		for (int row = 0; row < corner; row++) {
			double dy = corner - row - 0.5;
			float inset = (float) (corner - Math.sqrt(Math.max(0.0, corner * (double) corner - dy * dy)));
			int whole = (int) Math.floor(inset);
			float fraction = inset - whole;

			graphics.fill(left + whole, top + row, right - whole, top + row + 1, color);
			graphics.fill(left + whole, bottom - row - 1, right - whole, bottom - row, color);

			// Blend the pixel just outside the edge, so the curve reads as a soft line.
			if (fraction > 0.03f && whole > 0) {
				int soft = fade(color, 1f - fraction);
				graphics.fill(left + whole - 1, top + row, left + whole, top + row + 1, soft);
				graphics.fill(right - whole, top + row, right - whole + 1, top + row + 1, soft);
				graphics.fill(left + whole - 1, bottom - row - 1, left + whole, bottom - row, soft);
				graphics.fill(right - whole, bottom - row - 1, right - whole + 1, bottom - row, soft);
			}
		}

		graphics.fill(left, top + corner, right, bottom - corner, color);
	}

	/** Multiplies the alpha channel by {@code factor}, keeping the colour. */
	public static int fade(int color, float factor) {
		int alpha = (color >>> 24) & 0xFF;
		int faded = Math.max(0, Math.min(255, Math.round(alpha * clamp(factor, 0f, 1f))));
		return (faded << 24) | (color & 0xFFFFFF);
	}

	public static int withAlpha(int color, int alpha) {
		return (clamp(alpha, 0, 255) << 24) | (color & 0xFFFFFF);
	}

	public static int alpha(int color) {
		return (color >>> 24) & 0xFF;
	}

	private static float clamp(float value, float min, float max) {
		return value < min ? min : Math.min(value, max);
	}

	private static int clamp(int value, int min, int max) {
		return value < min ? min : Math.min(value, max);
	}

	private HudDraw() {
	}
}
