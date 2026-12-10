package com.wrench.spotifyhud;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Every setting of both HUD widgets, saved to {@code config/spotify-hud.json} with Gson.
 *
 * <p>Defaults are the shipped defaults of the mod.
 */
public final class SpotifyHudConfig {

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve("spotify-hud.json");
	/** The file for Export and Import. It holds the same JSON text as the config file. */
	private static final Path EXPORT_PATH = FabricLoader.getInstance().getConfigDir()
			.resolve("spotify-hud-settings.txt");
	private static SpotifyHudConfig instance;

		public static final int CURRENT_VERSION = 5;

	public int version = CURRENT_VERSION;
	public General general = new General();
	public NowPlaying nowPlaying = new NowPlaying();
	public Lyrics lyrics = new Lyrics();

	private SpotifyHudConfig() {
	}

	public static SpotifyHudConfig get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	public static String path() {
		return PATH.toString();
	}

	public static String exportPath() {
		return EXPORT_PATH.toString();
	}

	private static volatile SpotifyHudConfig pendingImport;
	private static volatile String message = "";
	/** Goes up each time the whole config is replaced, so open screens can rebuild their widgets. */
	public static volatile int revision;

	/** The last export or import result, read once by the config screen. */
	public static String takeMessage() {
		String text = message;
		message = "";
		return text;
	}

	/** The folder of the config file. It is the text that the export and import screens start with. */
	public static String defaultFolder() {
		return PATH.getParent().toFile().getAbsolutePath();
	}

	/** The file name that Export writes when the player types a folder. */
	public static String settingsFileName() {
		return EXPORT_PATH.getFileName().toString();
	}

	/** Writes every setting to the typed folder or file, and returns the text for the screen. */
	public static String exportTo(String typed) {
		java.io.File target = new java.io.File(typed.trim());
		java.io.File file = target;

		if (target.isDirectory()) {
			file = new java.io.File(target, settingsFileName());
		} else if (!target.getName().contains(".")) {
			file = new java.io.File(target.getPath() + ".txt");
		}

		try {
			String json = GSON.toJson(get());
			Path parent = file.toPath().toAbsolutePath().getParent();

			if (parent != null) {
				Files.createDirectories(parent);
			}

			Files.writeString(file.toPath(), json, StandardCharsets.UTF_8);
			message = "Saved to " + file.getAbsolutePath();
		} catch (IOException | RuntimeException error) {
			message = "Could not save there: " + error.getMessage();
		}

		return message;
	}

	/** Reads the typed folder or file, then applies it on the next game tick. Returns the text for the screen. */
	public static String importFrom(String typed) {
		java.io.File target = new java.io.File(typed.trim());
		java.io.File file = target.isDirectory() ? new java.io.File(target, settingsFileName()) : target;

		if (!file.isFile() && target.isDirectory()) {
			java.io.File other = new java.io.File(target, PATH.getFileName().toString());

			if (other.isFile()) {
				file = other;
			}
		}

		if (!file.isFile()) {
			message = "No settings file at " + file.getAbsolutePath();
			return message;
		}

		try {
			SpotifyHudConfig loaded = GSON.fromJson(Files.readString(file.toPath(), StandardCharsets.UTF_8),
					SpotifyHudConfig.class);

			if (loaded == null) {
				message = "That file has no settings";
				return message;
			}

			pendingImport = loaded;
			message = "Loading " + file.getName();
		} catch (IOException | RuntimeException error) {
			message = "Could not read that file: " + error.getMessage();
		}

		return message;
	}

	/** Applies a file the player picked, on the game thread, so no setting changes mid frame. */
	public static void applyPendingImport() {
		SpotifyHudConfig loaded = pendingImport;
		if (loaded == null) {
			return;
		}

		pendingImport = null;
		loaded.sanitise();

		SpotifyHudConfig live = get();
		live.general = loaded.general;
		live.nowPlaying = loaded.nowPlaying;
		live.lyrics = loaded.lyrics;
		live.version = CURRENT_VERSION;
		save();
		flush();
		revision++;
		message = "Settings imported";
	}

	private static SpotifyHudConfig load() {
		try {
			if (Files.exists(PATH)) {
				String json = Files.readString(PATH, StandardCharsets.UTF_8);
				SpotifyHudConfig loaded = GSON.fromJson(json, SpotifyHudConfig.class);
				if (loaded != null) {
					// An older file may hold settings that no longer match the mod.
					// Starting from the defaults gives exactly the default look, padding and positions.
					if (loaded.version < CURRENT_VERSION) {
						SpotifyHudConfig fresh = new SpotifyHudConfig();
						instance = fresh;
						save();
						return fresh;
					}

					loaded.sanitise();
					return loaded;
				}
			}
		} catch (IOException | RuntimeException error) {
			System.err.println("[SpotifyHUD] Could not read " + PATH + ": " + error.getMessage());
		}

		SpotifyHudConfig fresh = new SpotifyHudConfig();
		instance = fresh;
		save();
		return fresh;
	}

	private static long lastSaveNanos;
	private static boolean dirty;

	/** Writes the config, at most once every 250 ms while a slider is dragged. */
	public static void save() {
		if (instance == null) {
			return;
		}

		long now = System.nanoTime();
		if (now - lastSaveNanos < 250_000_000L) {
			dirty = true;
			return;
		}

		write();
	}

	/** Writes a pending change at once, for screen close and shutdown. */
	public static void flush() {
		if (instance == null || (!dirty && lastSaveNanos != 0L)) {
			return;
		}

		write();
	}

	private static void write() {
		lastSaveNanos = System.nanoTime();
		dirty = false;

		try {
			Files.createDirectories(PATH.getParent());
			Files.writeString(PATH, GSON.toJson(instance), StandardCharsets.UTF_8);
		} catch (IOException | RuntimeException error) {
			System.err.println("[SpotifyHUD] Could not write " + PATH + ": " + error.getMessage());
		}
	}

	private void sanitise() {
		if (general == null) {
			general = new General();
		}
		if (nowPlaying == null) {
			nowPlaying = new NowPlaying();
		}
		if (lyrics == null) {
			lyrics = new Lyrics();
		}

		nowPlaying.fix();
		lyrics.fix();
	}

	/** Placement of one widget, using screen anchors. */
	public static final class Position {
		public String anchorX = "LEFT";
		public String anchorY = "TOP";
		public int offsetX = 6;
		public int offsetY = 6;

		public Position() {
		}

		public Position(String anchorX, String anchorY, int offsetX, int offsetY) {
			this.anchorX = anchorX;
			this.anchorY = anchorY;
			this.offsetX = offsetX;
			this.offsetY = offsetY;
		}

		public Position copy() {
			return new Position(anchorX, anchorY, offsetX, offsetY);
		}

		/**
		 * X of a widget of width {@code width} on a screen of width {@code screenWidth}. A positive
		 * offset moves the widget away from its anchor, so it always stays on the screen.
		 */
		public float x(float width, int screenWidth) {
			return switch (anchorX == null ? "LEFT" : anchorX.toUpperCase()) {
				case "CENTER" -> (screenWidth - width) / 2f + offsetX;
				case "RIGHT" -> screenWidth - width - offsetX;
				default -> offsetX;
			};
		}

		/** Y of a widget of height {@code height} on a screen of height {@code screenHeight}. */
		public float y(float height, int screenHeight) {
			return switch (anchorY == null ? "TOP" : anchorY.toUpperCase()) {
				case "CENTER" -> (screenHeight - height) / 2f + offsetY;
				case "BOTTOM" -> screenHeight - height - offsetY;
				default -> offsetY;
			};
		}

		/** Sets the offsets so that a widget of this size lands at the given origin. */
		public void placeAt(float x, float y, float width, float height, int screenWidth, int screenHeight) {
			if ("CENTER".equalsIgnoreCase(anchorX)) {
				offsetX = Math.round(x - (screenWidth - width) / 2f);
			} else if ("RIGHT".equalsIgnoreCase(anchorX)) {
				offsetX = Math.round(screenWidth - width - x);
			} else {
				offsetX = Math.round(x);
			}

			if ("CENTER".equalsIgnoreCase(anchorY)) {
				offsetY = Math.round(y - (screenHeight - height) / 2f);
			} else if ("BOTTOM".equalsIgnoreCase(anchorY)) {
				offsetY = Math.round(screenHeight - height - y);
			} else {
				offsetY = Math.round(y);
			}
		}
	}

	public static final class General {
		/** Draw with the bundled Inter font instead of the vanilla Minecraft font. */
		public boolean customFont = true;
		public boolean showEditorHint = true;
		/** Grid step of the HUD editor, in GUI pixels. 0 turns snapping off. */
		public int gridSize = 4;
	}

	public static final class NowPlaying {
		public boolean enabled = true;
		public Position position = new Position("LEFT", "BOTTOM", 6, 6);
		public int cardWidth = 120;
		public int textColor = 0xFFFFFFFF;
		public int secondaryColor = 0xFFAAAAAA;
		public int accentColor = 0xFFFFFFFF;
		public int backgroundColor = 0xFF000000;
		public float cornerRadius = 6f;
		public float padding = 5f;
		public float textScale = 1f;
		public boolean showAlbumArt = true;
		public boolean showProgress = true;
		public boolean showWhenPaused = true;
		public boolean showStatus = true;

		public void fix() {
			if (position == null) {
				position = new Position("LEFT", "BOTTOM", 6, 6);
			}

			cardWidth = clamp(cardWidth, 60, 400);
			cornerRadius = clamp(cornerRadius, 0f, 24f);
			padding = clamp(padding, 0f, 24f);
			textScale = clamp(textScale, 0.5f, 2f);
		}
	}

	public static final class Lyrics {
		public boolean enabled = true;
		public Position position = new Position("CENTER", "BOTTOM", 0, 60);
		/**
		 * Draw the box right of the card, with its bottom edge on the card's bottom edge. Turn it off
		 * (drag the box, or press Follow card) to place it freely.
		 */
		public boolean attachToCard = true;
		/** 1 for a single line, 3 for the previous line above and the next line below. */
		public int lines = 3;
		public int textColor = 0xFFFFFFFF;
		public int accentColor = 0xFF5AC8FF;
		public int backgroundColor = 0xFF000000;
		public float cornerRadius = 2f;
		public float textScale = 1.55f;
		public float padding = 4f;
		public int maxWidth = 247;
		public boolean karaoke = true;
		public boolean showWhenPaused = true;
		public boolean showStatus = true;

		public void fix() {
			if (position == null) {
				position = new Position("CENTER", "BOTTOM", 0, 60);
			}

			lines = lines == 3 ? 3 : 1;
			cornerRadius = clamp(cornerRadius, 0f, 16f);
			padding = clamp(padding, 0f, 16f);
			textScale = clamp(textScale, 0.5f, 2f);
			maxWidth = clamp(maxWidth, 80, 800);
		}
	}

	/** Puts both widgets back at the default anchor and offsets. */
	public void resetPositions() {
		nowPlaying.position = new Position("LEFT", "BOTTOM", 6, 6);
		lyrics.position = new Position("CENTER", "BOTTOM", 0, 60);
		lyrics.attachToCard = true;
		save();
		flush();
	}

	/** Puts every setting back to its default value. */
	public static void resetAll() {
		if (instance == null) {
			return;
		}

		SpotifyHudConfig fresh = new SpotifyHudConfig();
		instance.general = fresh.general;
		instance.nowPlaying = fresh.nowPlaying;
		instance.lyrics = fresh.lyrics;
		save();
		flush();
	}

	private static int clamp(int value, int min, int max) {
		return value < min ? min : Math.min(value, max);
	}

	private static float clamp(float value, float min, float max) {
		return value < min ? min : Math.min(value, max);
	}
}
