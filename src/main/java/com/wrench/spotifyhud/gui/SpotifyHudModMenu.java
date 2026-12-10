package com.wrench.spotifyhud.gui;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/** The Mod Menu entry point. */
public final class SpotifyHudModMenu implements ModMenuApi {

	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return SpotifyHudConfigScreen::new;
	}
}
