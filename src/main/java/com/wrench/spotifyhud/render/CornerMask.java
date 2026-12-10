package com.wrench.spotifyhud.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/**
 * The four rounded corners of a box, as one smooth mask.
 *
 * <p>Each corner is a quarter of a circle, drawn into a 64 pixel square. Every pixel stores how much
 * of it lies inside the circle, so the edge of the curve is soft and not a stair of whole pixels.
 * A corner is drawn by blitting one quarter of the mask and scaling it to the wanted radius.
 *
 * <p>The mask is made with plain Java, not with the {@code java.awt} font stack, so it cannot fail
 * because of a missing font.
 */
public final class CornerMask {

	/** Side of one corner square inside the texture, in pixels. */
	public static final int CELL = 64;

	private static final Identifier TEXTURE_ID = Identifier.fromNamespaceAndPath("spotifyhud", "gui/corner_mask");
	private static final int SAMPLES = 4;
	private static final CornerMask INSTANCE = new CornerMask();

	private boolean ready;
	private boolean loggedFailure;

	private SmoothTexture texture;

	private CornerMask() {
	}

	/** True when the mask is on the GPU and can be drawn. */
	public static boolean isReady() {
		INSTANCE.buildIfNeeded();
		return INSTANCE.ready;
	}

	/** Draws the card body: three plain strips plus four smooth corners. */
	public static void draw(GuiGraphicsExtractor graphics, int left, int top, int right, int bottom, int corner,
			int color) {
		buildIfNeeded();
		if (!INSTANCE.ready) {
			return;
		}

		// Three strips that meet but never overlap: a see-through colour would get darker where two
		// fills overlap, and that looked like a light frame around a dark middle.
		graphics.fill(left, top + corner, right, bottom - corner, color);
		graphics.fill(left + corner, top, right - corner, top + corner, color);
		graphics.fill(left + corner, bottom - corner, right - corner, bottom, color);

		ensureRegistered();

		drawCell(graphics, left, top, corner, 0, 0, color);
		drawCell(graphics, right - corner, top, corner, CELL, 0, color);
		drawCell(graphics, left, bottom - corner, corner, 0, CELL, color);
		drawCell(graphics, right - corner, bottom - corner, corner, CELL, CELL, color);
	}

	/** Registers the mask again if the game dropped it, so a corner never shows a missing texture. */
	private static void ensureRegistered() {
		if (INSTANCE.texture == null) {
			return;
		}

		try {
			if (Minecraft.getInstance().getTextureManager().getTexture(TEXTURE_ID) != INSTANCE.texture) {
				Minecraft.getInstance().getTextureManager().register(TEXTURE_ID, INSTANCE.texture);
			}
		} catch (Throwable ignored) {
			// A corner is only decoration; a failure here must never break the frame.
		}
	}

	private static void drawCell(GuiGraphicsExtractor graphics, int x, int y, int size, int u, int v, int color) {
		float scale = size / (float) CELL;

		graphics.pose().pushMatrix();
		graphics.pose().translate(x, y);
		graphics.pose().scale(scale, scale);
		graphics.blit(RenderPipelines.GUI_TEXTURED, TEXTURE_ID, 0, 0, u, v, CELL, CELL, CELL * 2, CELL * 2, color);
		graphics.pose().popMatrix();
	}

	private static void buildIfNeeded() {
		INSTANCE.build();
	}

	private void build() {
		if (ready) {
			return;
		}

		try {
			NativeImage pixels = new NativeImage(NativeImage.Format.RGBA, CELL * 2, CELL * 2, false);

			// The circle sits on the inner corner of each square, so the part near the outer corner is
			// the soft edge of the curve.
			fillCorner(pixels, 0, 0, CELL, CELL);
			fillCorner(pixels, CELL, 0, 0, CELL);
			fillCorner(pixels, 0, CELL, CELL, 0);
			fillCorner(pixels, CELL, CELL, 0, 0);

			texture = new SmoothTexture("spotifyhud-corner-mask", pixels);
			Minecraft.getInstance().getTextureManager().register(TEXTURE_ID, texture);
			ready = true;
		} catch (Throwable error) {
			if (!loggedFailure) {
				loggedFailure = true;
				System.err.println("[SpotifyHUD] Could not build the corner mask: " + error);
			}
		}
	}

	private static void fillCorner(NativeImage pixels, int cellX, int cellY, float centreX, float centreY) {
		float radius = CELL;
		int samples = SAMPLES * SAMPLES;

		for (int y = 0; y < CELL; y++) {
			for (int x = 0; x < CELL; x++) {
				int inside = 0;

				for (int sy = 0; sy < SAMPLES; sy++) {
					for (int sx = 0; sx < SAMPLES; sx++) {
						float px = x + (sx + 0.5f) / SAMPLES;
						float py = y + (sy + 0.5f) / SAMPLES;
						float dx = px - centreX;
						float dy = py - centreY;

						if (dx * dx + dy * dy <= radius * radius) {
							inside++;
						}
					}
				}

				int alpha = Math.round(255f * inside / samples);
				pixels.setPixel(cellX + x, cellY + y, (alpha << 24) | 0xFFFFFF);
			}
		}
	}
}
