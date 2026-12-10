package com.wrench.spotifyhud.hud;

import com.wrench.spotifyhud.SpotifyHudConfig;
import com.wrench.spotifyhud.SpotifyHudMod;
import com.wrench.spotifyhud.spotify.LyricsService;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** The Fabric HUD element of the synced Spotify lyrics. */
public final class LyricsElement implements HudElement {

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker tickCounter) {
		if (SpotifyHudMod.isHudEditorOpen()) {
			return;
		}

		SpotifyHudConfig config = SpotifyHudConfig.get();
		if (!config.lyrics.enabled) {
			return;
		}

		LyricsHud.render(graphics, config.lyrics, config.lyrics.position, config.nowPlaying,
				LyricsService.get().snapshot(), System.nanoTime());
	}
}
