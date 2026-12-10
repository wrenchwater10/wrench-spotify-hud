package com.wrench.spotifyhud.gui;

import com.wrench.spotifyhud.SpotifyHudConfig;
import com.wrench.spotifyhud.hud.LyricsHud;
import com.wrench.spotifyhud.hud.NowPlayingHud;
import com.wrench.spotifyhud.spotify.LyricsService;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;


/**
 * The interactive position and padding editor.
 *
 * <p>It draws both widgets with live Spotify data, or with realistic fallback data while nothing
 * plays, lets you drag each widget to its position, and changes padding, scale and width from sliders
 * with the preview updating at once. The normal HUD does not draw while this screen is open, and the
 * config is saved when it closes.
 */
public final class HudEditorScreen extends Screen {

	private static final int PANEL_WIDTH = 144;
	private static final int OUTLINE_COLOR = 0x66FFFFFF;
	private static final int OUTLINE_ACTIVE = 0xCC5AC8FF;

	private static volatile boolean open;

	private final Screen parent;
	private final SpotifyHudConfig config = SpotifyHudConfig.get();

	/** Bounds from the last frame, so a drag never has to measure text or touch the framebuffer. */
	private float[] cachedCard;
	private float[] cachedLyrics;

	private boolean draggingNowPlaying;
	private boolean draggingLyrics;
	private float grabX;
	private float grabY;

	public HudEditorScreen(Screen parent) {
		super(Component.literal("Wrench's Spotify HUD Editor"));
		this.parent = parent;
	}

	/** True while the editor is on screen, so the normal HUD stays hidden. */
	public static boolean isOpen() {
		return open;
	}

	@Override
	protected void init() {
		open = true;
		int panelX = this.width - PANEL_WIDTH - 8;
		int y = 34;
		int row = 21;

		addSlider(panelX, y, "Card width", 60, 400, config.nowPlaying.cardWidth, 1,
				value -> config.nowPlaying.cardWidth = (int) Math.round(value));
		y += row;
		addSlider(panelX, y, "Card padding", 0, 24, config.nowPlaying.padding, 0.5,
				value -> config.nowPlaying.padding = (float) value);
		y += row;
		addSlider(panelX, y, "Card scale", 0.5, 2, config.nowPlaying.textScale, 0.05,
				value -> config.nowPlaying.textScale = (float) value);
		y += row + 4;
		addSlider(panelX, y, "Lyrics padding", 0, 16, config.lyrics.padding, 0.5,
				value -> config.lyrics.padding = (float) value);
		y += row;
		addSlider(panelX, y, "Lyrics scale", 0.5, 2, config.lyrics.textScale, 0.05,
				value -> config.lyrics.textScale = (float) value);
		y += row;
		addSlider(panelX, y, "Lyrics max width", 80, 800, config.lyrics.maxWidth, 1,
				value -> config.lyrics.maxWidth = (int) Math.round(value));
		y += row + 6;

		addRenderableWidget(Button
				.builder(Component.literal(followLabel()),
						button -> toggleFollowCard(button))
				.bounds(panelX, y, PANEL_WIDTH, 18).build());
		y += row;

		addRenderableWidget(Button
				.builder(Component.literal("Center lyrics"),
						button -> centerLyrics())
				.bounds(panelX, y, PANEL_WIDTH, 18).build());
		y += row + 4;

		addSlider(panelX, y, "Grid snap", 0, 32, config.general.gridSize, 1,
				value -> config.general.gridSize = (int) Math.round(value));
		y += row;

		addRenderableWidget(Button
				.builder(Component.literal("Reset position"),
						button -> resetPositions())
				.bounds(panelX, y, PANEL_WIDTH, 18).build());
		y += row;

		addRenderableWidget(Button
				.builder(Component.literal("Settings"),
						button -> {
							SpotifyHudConfig.flush();
							this.minecraft.setScreenAndShow(new SpotifyHudConfigScreen(this));
						})
				.bounds(panelX, y, PANEL_WIDTH, 18).build());

		addRenderableWidget(Button
				.builder(Component.literal("Done"),
						button -> onClose())
				.bounds(this.width / 2 - 50, this.height - 28, 100, 20).build());
	}

	private void addSlider(int x, int y, String label, double min, double max, double value, double step,
			java.util.function.DoubleConsumer setter) {
		addRenderableWidget(new OptionSlider(x, y, PANEL_WIDTH, 18, label, min, max, value, step, updated -> {
			setter.accept(updated);
			SpotifyHudConfig.save();
		}));
	}

	private String followLabel() {
		return "Follow card: " + (config.lyrics.attachToCard ? "on" : "off");
	}

	private void toggleFollowCard(Button button) {
		config.lyrics.attachToCard = !config.lyrics.attachToCard;
		button.setMessage(Component.literal(followLabel()));
		cachedLyrics = null;
		SpotifyHudConfig.save();
	}

	private void resetPositions() {
		config.resetPositions();
		cachedCard = null;
		cachedLyrics = null;
		rebuildWidgets();
	}

	/** Rounds a value to the grid step; a step of 0 leaves the value alone. */
	private float snap(float value) {
		int grid = Math.max(0, config.general.gridSize);

		if (grid <= 0) {
			return value;
		}

		return Math.round(value / grid) * (float) grid;
	}

	private void centerLyrics() {
		config.lyrics.attachToCard = false;
		float[] size = lyricsBounds();
		config.lyrics.position.placeAt((this.width - size[2]) / 2f, this.height - size[3] - 60f, size[2], size[3],
				this.width, this.height);
		cachedLyrics = null;
		rebuildWidgets();
		SpotifyHudConfig.save();
	}

	/**
	 * The real data, exactly as the HUD shows it. The editor never makes up a song, so the text and
	 * the lyrics stay the same while you move and resize the widgets.
	 */
	@SuppressWarnings("unused")
	private LyricsService.Snapshot sample() {
		return LyricsService.get().snapshot();
	}

	/** {x, y, width, height} of the card, from the last frame. */
	private float[] nowPlayingBounds() {
		if (cachedCard != null) {
			return cachedCard;
		}

		float[] size = NowPlayingHud.size(config.nowPlaying);
		float x = config.nowPlaying.position.x(size[0], this.width);
		float y = config.nowPlaying.position.y(size[1], this.height);
		return new float[] { x, y, size[0], size[1] };
	}

	/** {x, y, width, height} of the lyrics box, from the last frame. */
	private float[] lyricsBounds() {
		if (cachedLyrics != null) {
			return cachedLyrics;
		}

		return LyricsHud.bounds(config.lyrics, config.lyrics.position, config.nowPlaying, sample(), System.nanoTime(),
				this.width, this.height);
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractBackground(graphics, mouseX, mouseY, partialTick);

		long now = System.nanoTime();
		LyricsService.Snapshot snapshot = sample();

		NowPlayingHud.render(graphics, config.nowPlaying, config.nowPlaying.position, snapshot.track(), snapshot.art(),
				snapshot.media(), now);
		LyricsHud.render(graphics, config.lyrics, config.lyrics.position, config.nowPlaying, snapshot, now);

		cachedCard = NowPlayingHud.bounds(config.nowPlaying, this.width, this.height);
		cachedLyrics = LyricsHud.bounds(config.lyrics, config.lyrics.position, config.nowPlaying, snapshot, now,
				this.width, this.height);

		float[] card = cachedCard;
		float[] lyrics = cachedLyrics;

		graphics.outline(Math.round(card[0]) - 1, Math.round(card[1]) - 1, Math.round(card[2]) + 2,
				Math.round(card[3]) + 2, draggingNowPlaying ? OUTLINE_ACTIVE : OUTLINE_COLOR);
		graphics.outline(Math.round(lyrics[0]) - 1, Math.round(lyrics[1]) - 1, Math.round(lyrics[2]) + 2,
				Math.round(lyrics[3]) + 2, draggingLyrics ? OUTLINE_ACTIVE : OUTLINE_COLOR);

		if (config.general.showEditorHint) {
			graphics.text(this.font, "Drag either widget to move it", 8, 8, 0xFFFFFFFF, true);
			graphics.text(this.font, "Now Playing: " + Math.round(card[0]) + ", " + Math.round(card[1]), 8, 20,
					0xFFAAAAAA, false);
			graphics.text(this.font, "Lyrics: " + Math.round(lyrics[0]) + ", " + Math.round(lyrics[1]), 8, 31, 0xFFAAAAAA,
					false);
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);

		String hint = "Changes are saved to config/spotify-hud.json when you close";
		graphics.text(this.font, hint, 8, this.height - 40, 0xFF808080, false);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		// Minecraft 26.3 uses SDL, where the left button is 1. Accept 0 too, for safety.
		boolean leftButton = event.button() == 1 || event.button() == 0;

		if (leftButton) {
			float[] card = nowPlayingBounds();
			if (inside(card, event.x(), event.y())) {
				startDrag(true, card[0], card[1], event.x(), event.y());
				return true;
			}

			float[] lyrics = lyricsBounds();
			if (inside(lyrics, event.x(), event.y())) {
				startDrag(false, lyrics[0], lyrics[1], event.x(), event.y());
				return true;
			}
		}

		return super.mouseClicked(event, doubleClick);
	}

	private void startDrag(boolean card, float originX, float originY, double mouseX, double mouseY) {
		draggingNowPlaying = card;
		draggingLyrics = !card;
		grabX = (float) mouseX - originX;
		grabY = (float) mouseY - originY;
		setDragging(true);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
		if (draggingNowPlaying) {
			float[] size = NowPlayingHud.size(config.nowPlaying);
			float x = clamp(snap((float) event.x() - grabX), size[0], this.width);
			float y = clamp(snap((float) event.y() - grabY), size[1], this.height);
			config.nowPlaying.position.placeAt(x, y, size[0], size[1], this.width, this.height);
			cachedCard = boundsOf(config.nowPlaying.position, size);
			SpotifyHudConfig.save();
			return true;
		}

		if (draggingLyrics) {
			// Moving the box by hand turns Follow card off, so it keeps the place you drop it.
			config.lyrics.attachToCard = false;

			// The size comes from the last frame, so dragging never measures text or uploads a texture.
			float[] size = lyricsSize();
			float width = size[0];
			float height = size[1];

			float x = clamp(snap((float) event.x() - grabX), width, this.width);
			float y = clamp(snap((float) event.y() - grabY), height, this.height);
			config.lyrics.position.placeAt(x, y, width, height, this.width, this.height);
			cachedLyrics = boundsOf(config.lyrics.position, size);
			SpotifyHudConfig.save();
			return true;
		}

		return super.mouseDragged(event, dragX, dragY);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		draggingNowPlaying = false;
		draggingLyrics = false;
		setDragging(false);
		return super.mouseReleased(event);
	}

	/** {width, height} of the lyrics box, taken from the last frame when it is known. */
	private float[] lyricsSize() {
		if (cachedLyrics != null) {
			return new float[] { cachedLyrics[2], cachedLyrics[3] };
		}

		return LyricsHud.size(config.lyrics, sample(), System.nanoTime());
	}

	private float[] boundsOf(SpotifyHudConfig.Position position, float[] size) {
		return new float[] { position.x(size[0], this.width), position.y(size[1], this.height), size[0], size[1] };
	}

	private static boolean inside(float[] bounds, double x, double y) {
		return x >= bounds[0] && x <= bounds[0] + bounds[2] && y >= bounds[1] && y <= bounds[1] + bounds[3];
	}

	private static float clamp(float value, float size, int screenSize) {
		float max = Math.max(0f, screenSize - size);
		return Math.max(0f, Math.min(max, value));
	}

	@Override
	public void onClose() {
		SpotifyHudConfig.flush();
		this.minecraft.setScreenAndShow(this.parent);
	}

	@Override
	public void removed() {
		open = false;
		SpotifyHudConfig.flush();
		super.removed();
	}
}
