package com.wrench.spotifyhud;

import com.mojang.blaze3d.platform.InputConstants;
import com.wrench.spotifyhud.gui.HudEditorScreen;
import com.wrench.spotifyhud.hud.LyricsElement;
import com.wrench.spotifyhud.hud.NowPlayingElement;
import com.wrench.spotifyhud.render.CustomFont;
import com.wrench.spotifyhud.spotify.LyricsService;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

public final class SpotifyHudMod implements ClientModInitializer {

	public static final String MOD_ID = "spotifyhud";

	private static KeyMapping editorKey;
	private static boolean acquiredArt;
	private static boolean acquiredLyrics;

	@Override
	public void onInitializeClient() {
		SpotifyHudConfig.get();

		HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
				Identifier.fromNamespaceAndPath(MOD_ID, "now_playing"), new NowPlayingElement());
		HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
				Identifier.fromNamespaceAndPath(MOD_ID, "lyrics"), new LyricsElement());

		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "keys"));
		editorKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key.spotifyhud.editor", InputConstants.KEY_F8, category));

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			// Pressing the key again while the editor is open does nothing, so the editor never stacks.
			if (editorKey != null && editorKey.consumeClick() && !HudEditorScreen.isOpen()) {
				client.setScreenAndShow(new HudEditorScreen(null));
			}
			SpotifyHudConfig.applyPendingImport();
			SpotifyHudConfig.flush();
		});

		ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
			if (SpotifyHudConfig.get().general.customFont) {
				CustomFont.get().warmUp();
			}
			syncWorkers();
		});

		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			SpotifyHudConfig.flush();
			LyricsService.get().shutdown();
		});

		syncWorkers();
	}

	/** Starts or stops the shared worker to match the two enabled switches. */
	public static void syncWorkers() {
		SpotifyHudConfig config = SpotifyHudConfig.get();
		boolean wantArt = config.nowPlaying.enabled;
		boolean wantLyrics = config.lyrics.enabled;

		if (wantArt != acquiredArt) {
			if (wantArt) {
				LyricsService.get().acquire(true, false);
			} else {
				LyricsService.get().release(true, false);
			}
			acquiredArt = wantArt;
		}

		if (wantLyrics != acquiredLyrics) {
			if (wantLyrics) {
				LyricsService.get().acquire(false, true);
			} else {
				LyricsService.get().release(false, true);
			}
			acquiredLyrics = wantLyrics;
		}
	}

	/** True while the HUD editor is open, so the normal HUD does not draw twice. */
	public static boolean isHudEditorOpen() {
		return HudEditorScreen.isOpen();
	}

	/** The bound editor key, for hint text. */
	public static String editorKeyName() {
		return editorKey == null ? "unbound" : editorKey.getTranslatedKeyMessage().getString();
	}
}
