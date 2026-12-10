package com.wrench.spotifyhud.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A TTF font renderer for the bundled Inter font, with a fallback for scripts Inter does not have.
 *
 * <p>Glyphs are rasterised with {@link java.awt.Font} into one fully painted image. That image is
 * copied into a {@link NativeImage} and uploaded as one {@link DynamicTexture} that is read with
 * smooth sampling, so the text does not look jagged. Code points that Inter cannot display, for
 * example Japanese, are rasterised with the system sans-serif font, so any script works.
 *
 * <p>The font is fitted to the vanilla chat line, so {@code textScale = 1} draws text as tall as
 * chat text.
 */
public final class CustomFont {

	private static final String FONT_PATH = "/assets/spotifyhud/fonts/Inter-Medium.ttf";
	/** The size the glyphs are rasterised at. */
	private static final int FONT_SIZE = 43;
	private static final int ATLAS_SIZE = 2048;
	private static final int CELL_WIDTH = 56;
	private static final int CELL_HEIGHT = 60;
	private static final int CELL_PADDING = 4;
	private static final float VANILLA_LINE_HEIGHT = 9f;
	private static final Identifier TEXTURE_ID = Identifier.fromNamespaceAndPath("spotifyhud", "font/inter_medium");

	private static final CustomFont INSTANCE = new CustomFont();

	private final Map<Integer, Glyph> glyphs = new HashMap<>();
	private final Map<Integer, Integer> advances = new HashMap<>();
	private final Set<Integer> baseCodePoints = new HashSet<>();
	private final Set<Integer> unsupported = new HashSet<>();

	private boolean ready;
	private boolean failed;
	private boolean stale;
	private boolean loggedFallback;

	private BufferedImage atlasImage;
	private Graphics2D atlasGraphics;
	private NativeImage pixels;
	private DynamicTexture texture;
	private Font primary;
	private Font fallback;
	private int ascent;
	private float scaleToVanilla = 0.5f;
	private int columns;
	private int nextCell;
	private int baseCellCount;

	private CustomFont() {
	}

	public static CustomFont get() {
		return INSTANCE;
	}

	/**
	 * True when glyphs can be drawn. The atlas is registered again when the game dropped it, and when
	 * that fails the caller uses the vanilla font instead of a missing texture.
	 */
	public boolean isReady() {
		ensureReady();
		return ready && ensureRegistered();
	}

	/** Builds the atlas before the first frame, so the first frame does not hitch. */
	public void warmUp() {
		ensureReady();
	}

	public float width(String text, float scale) {
		return baseWidth(text) * scale;
	}

	/** True when this code point has a glyph in the atlas. */
	public boolean supports(int codePoint) {
		ensureReady();
		return ready && glyphs.containsKey(codePoint);
	}

	/** Width of one code point in vanilla font units, or 0 when it has no glyph. */
	public float advance(int codePoint) {
		Integer advance = advances.get(codePoint);
		return advance == null ? 0f : advance * scaleToVanilla;
	}

	/** Adds the glyphs that this text needs to the atlas, if they are not there yet. */
	public void prepare(String text) {
		ensureReady();
		if (!ready || text == null || text.isEmpty()) {
			return;
		}

		List<Integer> missing = new ArrayList<>();
		for (int index = 0; index < text.length(); ) {
			int codePoint = text.codePointAt(index);
			index += Character.charCount(codePoint);

			if (glyphs.containsKey(codePoint) || unsupported.contains(codePoint)
					|| Character.isWhitespace(codePoint) || Character.isISOControl(codePoint)) {
				continue;
			}

			missing.add(codePoint);
		}

		if (missing.isEmpty()) {
			return;
		}

		if (missing.size() > capacity() - nextCell) {
			dropNonBaseGlyphs();
		}

		for (int codePoint : missing) {
			addGlyph(codePoint);
		}
	}

	/** Width in vanilla font units, using only glyphs that are in the atlas. */
	private float baseWidth(String text) {
		ensureReady();
		if (text == null || text.isEmpty()) {
			return 0f;
		}

		float total = 0f;
		for (int index = 0; index < text.length(); ) {
			int codePoint = text.codePointAt(index);
			total += advance(codePoint);
			index += Character.charCount(codePoint);
		}

		return total;
	}

	public void draw(GuiGraphicsExtractor graphics, String text, float x, float y, int color, float scale) {
		ensureReady();
		if (!ready || text == null || text.isEmpty()) {
			return;
		}

		if (!ensureRegistered()) {
			return;
		}

		// New glyph pictures go to the GPU here, on the render thread, never while a size is measured.
		flush();

		float glyphScale = scale * scaleToVanilla;
		if (glyphScale <= 0f) {
			return;
		}

		graphics.pose().pushMatrix();
		graphics.pose().translate(x, y);
		graphics.pose().scale(glyphScale, glyphScale);

		float pen = 0f;
		// The cell has padding above the glyph, so the cell is drawn that many pixels higher.
		int baseY = -CELL_PADDING;

		for (int index = 0; index < text.length(); ) {
			int codePoint = text.codePointAt(index);
			index += Character.charCount(codePoint);

			Glyph glyph = glyphs.get(codePoint);
			if (glyph == null) {
				// Not in the atlas: the caller draws this run with the vanilla font instead.
				continue;
			}

			graphics.blit(RenderPipelines.GUI_TEXTURED, TEXTURE_ID, Math.round(pen) - CELL_PADDING, baseY,
					glyph.cellX(), glyph.cellY(), CELL_WIDTH, CELL_HEIGHT, ATLAS_SIZE, ATLAS_SIZE, color);

			pen += glyph.advance();
		}

		graphics.pose().popMatrix();
	}

	/**
	 * Registers the atlas again if the game dropped it, for example after a resource reload, so the
	 * text never falls back to a missing texture.
	 */
	private boolean ensureRegistered() {
		if (texture == null) {
			return false;
		}

		try {
			TextureManager manager = Minecraft.getInstance().getTextureManager();
			if (manager.getTexture(TEXTURE_ID) == texture) {
				return true;
			}

			manager.register(TEXTURE_ID, texture);
			boolean ok = manager.getTexture(TEXTURE_ID) == texture;
			if (!ok && !loggedFallback) {
				loggedFallback = true;
				System.err.println("[SpotifyHUD] The font atlas is not registered; using the vanilla font.");
			}
			return ok;
		} catch (Throwable error) {
			// The atlas is only a picture; a failure here must never break the frame.
			if (!loggedFallback) {
				loggedFallback = true;
				System.err.println("[SpotifyHUD] The font atlas failed: " + error);
			}
			return false;
		}
	}

	private synchronized void ensureReady() {
		if (ready || failed) {
			return;
		}

		try {
			build();
			ready = true;
		} catch (Throwable error) {
			failed = true;
			System.err.println("[SpotifyHUD] Could not build the custom font: " + error);
		}
	}

	private void build() throws Exception {
		primary = primaryFont();
		if (primary == null) {
			throw new IllegalStateException("no usable font");
		}

		fallback = cjkFont();

		BufferedImage metricsImage = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
		Graphics2D metricsGraphics = metricsImage.createGraphics();
		metricsGraphics.setFont(primary);
		FontMetrics metrics = metricsGraphics.getFontMetrics();
		metricsGraphics.dispose();

		ascent = metrics.getAscent();
		// The vanilla line height is divided by FontMetrics.height, which includes the leading, so
		// the text is the same size as chat text.
		float lineHeight = metrics.getHeight();
		scaleToVanilla = VANILLA_LINE_HEIGHT / lineHeight;

		columns = ATLAS_SIZE / CELL_WIDTH;

		// One image, fully painted with a transparent background, so no pixel is left undefined.
		atlasImage = new BufferedImage(ATLAS_SIZE, ATLAS_SIZE, BufferedImage.TYPE_INT_ARGB);
		atlasGraphics = atlasImage.createGraphics();
		atlasGraphics.setComposite(AlphaComposite.Src);
		atlasGraphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		atlasGraphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_OFF);
		atlasGraphics.setColor(Color.WHITE);
		atlasGraphics.clearRect(0, 0, ATLAS_SIZE, ATLAS_SIZE);

		for (int codePoint = 0x20; codePoint <= 0x7E; codePoint++) {
			baseCodePoints.add(codePoint);
		}
		for (int codePoint = 0xA0; codePoint <= 0xFF; codePoint++) {
			baseCodePoints.add(codePoint);
		}
		int[] extras = { 0x2013, 0x2014, 0x2018, 0x2019, 0x201A, 0x201C, 0x201D, 0x201E, 0x2022, 0x2026,
				0x2039, 0x203A, 0x2122 };
		for (int extra : extras) {
			baseCodePoints.add(extra);
		}

		for (int codePoint : baseCodePoints) {
			addGlyph(codePoint);
		}

		baseCellCount = nextCell;

		pixels = new NativeImage(NativeImage.Format.RGBA, ATLAS_SIZE, ATLAS_SIZE, false);
		copyAtlas();
		texture = new SmoothTexture("spotifyhud-font-atlas", pixels);
		Minecraft.getInstance().getTextureManager().register(TEXTURE_ID, texture);
		stale = false;
	}

	/** Copies the painted image into the texture image and uploads it, when it changed. */
	private void flush() {
		if (!stale || texture == null) {
			return;
		}

		copyAtlas();
		texture.upload();
		stale = false;
	}

	private void copyAtlas() {
		for (int y = 0; y < ATLAS_SIZE; y++) {
			for (int x = 0; x < ATLAS_SIZE; x++) {
				pixels.setPixel(x, y, atlasImage.getRGB(x, y));
			}
		}
	}

	/**
	 * Inter Medium. The bundled copy is used first; the system UI font is only a fallback.
	 */
	private static Font primaryFont() {
		Font bundled = bundledFont();
		if (bundled != null) {
			return bundled;
		}

		Font font = switch (Util.getPlatform()) {
			case WINDOWS -> systemFont("Segoe UI");
			case OSX -> systemFont("Helvetica");
			case LINUX -> systemFont("DejaVu Sans");
			default -> systemFont("Arial");
		};

		return font != null ? font : systemFont("Arial");
	}

	/**
	 * The font used for Japanese, Chinese and Korean text.
	 */
	private static Font cjkFont() {
		Font font = switch (Util.getPlatform()) {
			case WINDOWS -> systemFont("Microsoft YaHei");
			case OSX -> systemFont("PingFang SC");
			case LINUX -> systemFont("Noto Sans CJK SC");
			default -> null;
		};

		if (font != null && font.canDisplay('あ')) {
			return font;
		}

		return new Font(Font.SANS_SERIF, Font.PLAIN, FONT_SIZE);
	}

	/** A system font by name, or null when this system does not have it. */
	private static Font systemFont(String name) {
		Font font = new Font(name, Font.PLAIN, FONT_SIZE);
		String wanted = name.toLowerCase(Locale.ROOT);
		String family = font.getFamily().toLowerCase(Locale.ROOT);
		String full = font.getFontName().toLowerCase(Locale.ROOT);

		if (!family.contains(wanted) && !full.contains(wanted)) {
			return null;
		}

		return font.canDisplay('A') ? font : null;
	}

	/** The bundled Inter font, used only when the system has no UI font. */
	private static Font bundledFont() {
		try (InputStream stream = CustomFont.class.getResourceAsStream(FONT_PATH)) {
			if (stream == null) {
				return null;
			}

			return Font.createFont(Font.TRUETYPE_FONT, stream).deriveFont((float) FONT_SIZE);
		} catch (Throwable error) {
			System.err.println("[SpotifyHUD] The bundled font is not usable: " + error);
			return null;
		}
	}

	private int capacity() {
		return columns * (ATLAS_SIZE / CELL_HEIGHT);
	}

	/** Paints one glyph in the next free cell. */
	private boolean addGlyph(int codePoint) {
		if (glyphs.containsKey(codePoint)) {
			return false;
		}
		if (nextCell >= capacity()) {
			return false;
		}

		Font font = primary.canDisplay(codePoint) ? primary : fallback;
		if (!font.canDisplay(codePoint)) {
			unsupported.add(codePoint);
			return false;
		}

		BufferedImage cell = new BufferedImage(CELL_WIDTH, CELL_HEIGHT, BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = cell.createGraphics();
		graphics.setComposite(AlphaComposite.Src);
		graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_OFF);
		graphics.setFont(font);
		graphics.setColor(Color.WHITE);
		graphics.drawString(new String(Character.toChars(codePoint)), CELL_PADDING, CELL_PADDING + ascent);

		int advance = graphics.getFontMetrics(font).charWidth(codePoint);
		graphics.dispose();

		int cellX = (nextCell % columns) * CELL_WIDTH;
		int cellY = (nextCell / columns) * CELL_HEIGHT;
		atlasGraphics.drawImage(cell, cellX, cellY, null);

		glyphs.put(codePoint, new Glyph(cellX, cellY, advance));
		advances.put(codePoint, advance);
		nextCell++;
		stale = true;
		return true;
	}

	/** Throws away every glyph that is not part of the base set, to make room for a new song. */
	private void dropNonBaseGlyphs() {
		glyphs.keySet().removeIf(codePoint -> !baseCodePoints.contains(codePoint));
		advances.keySet().removeIf(codePoint -> !baseCodePoints.contains(codePoint));

		int firstFreeRow = baseCellCount / columns;
		atlasGraphics.setComposite(AlphaComposite.Clear);
		atlasGraphics.fillRect(0, firstFreeRow * CELL_HEIGHT, ATLAS_SIZE, ATLAS_SIZE - firstFreeRow * CELL_HEIGHT);
		atlasGraphics.setComposite(AlphaComposite.Src);

		nextCell = baseCellCount;
		stale = true;
	}

	private record Glyph(int cellX, int cellY, int advance) {
	}
}
