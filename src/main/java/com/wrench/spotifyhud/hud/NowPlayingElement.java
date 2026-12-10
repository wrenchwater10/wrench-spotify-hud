package com.wrench.spotifyhud.hud;

import com.wrench.spotifyhud.SpotifyHudConfig;
import com.wrench.spotifyhud.SpotifyHudMod;
import com.wrench.spotifyhud.spotify.LyricsService;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** The Fabric HUD element of the Now Playing card. */
public final class NowPlayingElement implements HudElement {

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker tickCounter) {
		if (SpotifyHudMod.isHudEditorOpen()) {
			return;
		}

		SpotifyHudConfig config = SpotifyHudConfig.get();
		if (!config.nowPlaying.enabled) {
			return;
		}

		LyricsService.Snapshot snapshot = LyricsService.get().snapshot();
		NowPlayingHud.render(graphics, config.nowPlaying, config.nowPlaying.position, snapshot.track(), snapshot.art(),
				snapshot.media(), System.nanoTime());
	}
}
