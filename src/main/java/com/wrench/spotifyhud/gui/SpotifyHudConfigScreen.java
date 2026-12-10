package com.wrench.spotifyhud.gui;

import com.wrench.spotifyhud.SpotifyHudConfig;
import com.wrench.spotifyhud.SpotifyHudMod;
import com.wrench.spotifyhud.hud.LyricsHud;
import com.wrench.spotifyhud.hud.NowPlayingHud;
import com.wrench.spotifyhud.spotify.LyricsService;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * The Mod Menu config screen. Every setting of both HUD widgets is here: sliders for the numbers,
 * checkboxes for the toggles and a hex field for every colour.
 */
public final class SpotifyHudConfigScreen extends Screen {

	private enum Page {
		NOW_PLAYING("Now Playing"),
		LYRICS("Lyrics"),
		GENERAL("General");

		private final String label;

		Page(String label) {
			this.label = label;
		}
	}

	private record ColorRow(EditBox box, String label, int x, int y) {
	}

	private final Screen parent;
	private final SpotifyHudConfig config = SpotifyHudConfig.get();
	private final List<ColorRow> colorRows = new ArrayList<>();

	private Page page = Page.NOW_PLAYING;
	private String status = "";
	private int shownRevision = SpotifyHudConfig.revision;
	private int columnLeft;
	private int columnRight;
	private int columnWidth;

	public SpotifyHudConfigScreen(Screen parent) {
		super(Component.literal("Wrench's Spotify HUD"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		colorRows.clear();

		columnWidth = Math.min(170, (this.width - 40) / 2);
		columnLeft = this.width / 2 - columnWidth - 4;
		columnRight = this.width / 2 + 4;

		int tabWidth = Math.min(120, (this.width - 20) / 3);
		int tabX = this.width / 2 - (tabWidth * 3 + 8) / 2;

		for (Page value : Page.values()) {
			Page target = value;
			addRenderableWidget(Button.builder(Component.literal(value.label), button -> {
				page = target;
				rebuildWidgets();
			}).bounds(tabX, 8, tabWidth, 20).build());
			tabX += tabWidth + 4;
		}

		switch (page) {
			case NOW_PLAYING -> initNowPlaying();
			case LYRICS -> initLyrics();
			case GENERAL -> initGeneral();
		}

		addRenderableWidget(
				Button.builder(Component.literal("Done"), button -> onClose()).bounds(this.width / 2 - 50, this.height - 28, 100, 20)
						.build());
	}

	private void initNowPlaying() {
		int left = columnLeft;
		int right = columnRight;
		int y = 38;
		int row = 22;

		SpotifyHudConfig.NowPlaying np = config.nowPlaying;

		addRenderableWidget(Checkbox.builder(Component.literal("Enabled"), this.font).pos(left, y)
				.selected(np.enabled).maxWidth(columnWidth)
				.onValueChange((checkbox, value) -> {
					np.enabled = value;
					save();
				}).build());
		y += row;

		addSlider(left, y, "Card width", 60, 400, np.cardWidth, 1, value -> np.cardWidth = (int) Math.round(value));
		y += row;
		addSlider(left, y, "Padding", 0, 24, np.padding, 0.5, value -> np.padding = (float) value);
		y += row;
		addSlider(left, y, "Corner radius", 0, 24, np.cornerRadius, 0.5, value -> np.cornerRadius = (float) value);
		y += row;
		addSlider(left, y, "Text scale", 0.5, 2, np.textScale, 0.05, value -> np.textScale = (float) value);

		int rightY = 38;
		addToggle(right, rightY, "Show album art", np.showAlbumArt, value -> np.showAlbumArt = value);
		rightY += row;
		addToggle(right, rightY, "Show progress", np.showProgress, value -> np.showProgress = value);
		rightY += row;
		addToggle(right, rightY, "Show when paused", np.showWhenPaused, value -> np.showWhenPaused = value);
		rightY += row;
		addToggle(right, rightY, "Show status", np.showStatus, value -> np.showStatus = value);
		rightY += row;

		addColorRow(right, rightY, "Text", np.textColor, value -> np.textColor = value);
		rightY += row;
		addColorRow(right, rightY, "Secondary", np.secondaryColor, value -> np.secondaryColor = value);
		rightY += row;
		addColorRow(right, rightY, "Accent", np.accentColor, value -> np.accentColor = value);
		rightY += row;
		addColorRow(right, rightY, "Background", np.backgroundColor, value -> np.backgroundColor = value);
	}

	private void initLyrics() {
		int left = columnLeft;
		int right = columnRight;
		int y = 38;
		int row = 22;

		SpotifyHudConfig.Lyrics lyrics = config.lyrics;

		addRenderableWidget(Checkbox.builder(Component.literal("Enabled"), this.font).pos(left, y)
				.selected(lyrics.enabled).maxWidth(columnWidth)
				.onValueChange((checkbox, value) -> {
					lyrics.enabled = value;
					save();
				}).build());
		y += row;

		addRenderableWidget(Button.builder(Component.literal("Lines: " + lyrics.lines), button -> {
			lyrics.lines = lyrics.lines == 3 ? 1 : 3;
			button.setMessage(Component.literal("Lines: " + lyrics.lines));
			SpotifyHudConfig.save();
		}).bounds(left, y, columnWidth, 18).build());
		y += row;

		addSlider(left, y, "Padding", 0, 16, lyrics.padding, 0.5, value -> lyrics.padding = (float) value);
		y += row;
		addSlider(left, y, "Corner radius", 0, 16, lyrics.cornerRadius, 0.5, value -> lyrics.cornerRadius = (float) value);
		y += row;
		addSlider(left, y, "Text scale", 0.5, 2, lyrics.textScale, 0.05, value -> lyrics.textScale = (float) value);
		y += row;
		addSlider(left, y, "Max width", 80, 800, lyrics.maxWidth, 1, value -> lyrics.maxWidth = (int) Math.round(value));

		int rightY = 38;
		addToggle(right, rightY, "Karaoke", lyrics.karaoke, value -> lyrics.karaoke = value);
		rightY += row;
		addToggle(right, rightY, "Show when paused", lyrics.showWhenPaused, value -> lyrics.showWhenPaused = value);
		rightY += row;
		addToggle(right, rightY, "Show status", lyrics.showStatus, value -> lyrics.showStatus = value);
		rightY += row;

		addColorRow(right, rightY, "Text", lyrics.textColor, value -> lyrics.textColor = value);
		rightY += row;
		addColorRow(right, rightY, "Accent", lyrics.accentColor, value -> lyrics.accentColor = value);
		rightY += row;
		addColorRow(right, rightY, "Background", lyrics.backgroundColor, value -> lyrics.backgroundColor = value);
	}

	private void initGeneral() {
		SpotifyHudConfig.General general = config.general;
		int y = 38;

		addRenderableWidget(Checkbox.builder(Component.literal("Inter Medium font"), this.font).pos(columnLeft, y)
				.selected(general.customFont).maxWidth(columnWidth)
				.onValueChange((checkbox, value) -> {
					general.customFont = value;
					save();
				}).build());
		y += 26;

		addRenderableWidget(Button.builder(Component.literal("Edit HUD position"), button -> {
			SpotifyHudConfig.flush();
			this.minecraft.setScreenAndShow(new HudEditorScreen(this));
		}).bounds(columnLeft, y, columnWidth, 20).build());
		y += 26;

		addRenderableWidget(Checkbox.builder(Component.literal("Show editor hint"), this.font).pos(columnLeft, y)
				.selected(general.showEditorHint).maxWidth(columnWidth)
				.onValueChange((checkbox, value) -> {
					general.showEditorHint = value;
					save();
				}).build());
		y += 26;

		addSlider(columnLeft, y, "Grid snap", 0, 32, general.gridSize, 1,
				value -> general.gridSize = (int) Math.round(value));
		y += 26;

		addRenderableWidget(Button.builder(Component.literal("Reset all settings"), button -> {
			SpotifyHudConfig.resetAll();
			rebuildWidgets();
			SpotifyHudMod.syncWorkers();
		}).bounds(columnLeft, y, columnWidth, 20).build());
		y += 26;

		addRenderableWidget(Button.builder(Component.literal("Export settings..."),
				button -> this.minecraft.setScreenAndShow(new SpotifyHudPathScreen(this, true)))
				.bounds(columnLeft, y, columnWidth, 20).build());
		y += 26;

		addRenderableWidget(Button.builder(Component.literal("Import settings..."),
				button -> this.minecraft.setScreenAndShow(new SpotifyHudPathScreen(this, false)))
				.bounds(columnLeft, y, columnWidth, 20).build());
	}

	private void addSlider(int x, int y, String label, double min, double max, double value, double step,
			java.util.function.DoubleConsumer setter) {
		addRenderableWidget(new OptionSlider(x, y, columnWidth, 18, label, min, max, value, step, updated -> {
			setter.accept(updated);
			SpotifyHudConfig.save();
		}));
	}

	private void addToggle(int x, int y, String label, boolean value, Consumer<Boolean> setter) {
		addRenderableWidget(Checkbox.builder(Component.literal(label), this.font).pos(x, y).selected(value)
				.maxWidth(columnWidth).onValueChange((checkbox, updated) -> {
					setter.accept(updated);
					save();
				}).build());
	}

	private void addColorRow(int x, int y, String label, int current, IntConsumer setter) {
		EditBox box = new EditBox(this.font, x + 74, y, columnWidth - 74, 18, Component.literal(label));
		box.setMaxLength(9);
		box.setValue(formatColor(current));
		box.setResponder(text -> {
			Integer parsed = parseColor(text);
			if (parsed != null) {
				setter.accept(parsed);
				SpotifyHudConfig.save();
			}
		});

		addRenderableWidget(box);
		colorRows.add(new ColorRow(box, label, x, y));
	}

	private void save() {
		SpotifyHudConfig.save();
		SpotifyHudMod.syncWorkers();
	}

	private static String formatColor(int color) {
		return String.format("#%08X", color);
	}

	private static Integer parseColor(String text) {
		String clean = text == null ? "" : text.trim().replace("#", "");

		try {
			if (clean.length() == 6) {
				return 0xFF000000 | (int) Long.parseLong(clean, 16);
			}
			if (clean.length() == 8) {
				return (int) Long.parseLong(clean, 16);
			}
		} catch (NumberFormatException ignored) {
			// Not a colour yet.
		}

		return null;
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		// No blur and no world copy: one plain dim layer keeps the HUD preview sharp behind the menu.
		graphics.fill(0, 0, this.width, this.height, 0x80000000);

		LyricsService.Snapshot snapshot = LyricsService.get().snapshot();
		long now = System.nanoTime();

		if (config.nowPlaying.enabled) {
			NowPlayingHud.render(graphics, config.nowPlaying, config.nowPlaying.position, snapshot.track(),
					snapshot.art(), snapshot.media(), now);
		}

		if (config.lyrics.enabled) {
			LyricsHud.render(graphics, config.lyrics, config.lyrics.position, config.nowPlaying, snapshot, now);
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);

		String fresh = SpotifyHudConfig.takeMessage();
		if (!fresh.isEmpty()) {
			status = fresh;
		}

		if (!status.isEmpty()) {
			graphics.text(this.font, status, 8, 38, 0xFFFFFFFF, false);
		}

		for (ColorRow row : colorRows) {
			graphics.text(this.font, row.label(), row.x(), row.y() + 5, 0xFFDDDDDD, false);
		}

		graphics.text(this.font, "Wrench's Spotify HUD", this.width / 2 - this.font.width("Wrench's Spotify HUD") / 2,
				this.height - 42, 0xFFAAAAAA, false);

		if (page == Page.GENERAL) {
			String hint = "Config: " + SpotifyHudConfig.path();
			graphics.text(this.font, hint, 8, this.height - 54, 0xFF808080, false);
		}
	}

	@Override
	public void tick() {
		super.tick();

		// An imported file changes every value, so the fields and sliders are made again.
		if (shownRevision != SpotifyHudConfig.revision) {
			shownRevision = SpotifyHudConfig.revision;
			SpotifyHudMod.syncWorkers();
			rebuildWidgets();
		}
	}

	@Override
	public void onClose() {
		SpotifyHudConfig.flush();
		SpotifyHudMod.syncWorkers();
		this.minecraft.setScreenAndShow(this.parent);
	}

	@Override
	public void removed() {
		SpotifyHudConfig.flush();
		super.removed();
	}
}
