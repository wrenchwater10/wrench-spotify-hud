package com.wrench.spotifyhud.gui;

import com.wrench.spotifyhud.SpotifyHudConfig;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Export and Import without a system file window: the player types the folder, or the full path of
 * the settings file, and the mod reads or writes it there.
 */
public final class SpotifyHudPathScreen extends Screen {

	private final Screen parent;
	private final boolean save;
	private EditBox field;
	private String status = "";

	public SpotifyHudPathScreen(Screen parent, boolean save) {
		super(Component.literal(save ? "Export settings" : "Import settings"));
		this.parent = parent;
		this.save = save;
	}

	@Override
	protected void init() {
		int fieldWidth = Math.min(380, this.width - 40);
		int x = this.width / 2 - fieldWidth / 2;

		field = new EditBox(this.font, x, 68, fieldWidth, 20, Component.literal("Folder or file path"));
		field.setMaxLength(512);
		field.setValue(SpotifyHudConfig.defaultFolder());
		field.setResponder(text -> status = "");
		addRenderableWidget(field);

		int buttonWidth = (fieldWidth - 4) / 2;

		addRenderableWidget(Button.builder(Component.literal(save ? "Export" : "Import"), button -> submit())
				.bounds(x, 96, buttonWidth, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Back"), button -> onClose())
				.bounds(x + buttonWidth + 4, 96, buttonWidth, 20).build());
	}

	private void submit() {
		String typed = field == null ? "" : field.getValue().trim();

		if (typed.isEmpty()) {
			status = "Type a folder or file path first";
			return;
		}

		String result = save ? SpotifyHudConfig.exportTo(typed) : SpotifyHudConfig.importFrom(typed);
		boolean worked = result.startsWith("Saved") || result.startsWith("Loading");

		if (worked) {
			SpotifyHudConfig.flush();
			this.minecraft.setScreenAndShow(this.parent);
			return;
		}

		status = result;
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		// No blur behind this screen, so the HUD stays sharp.
		graphics.fill(0, 0, this.width, this.height, 0x80000000);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);

		String title = save ? "Export settings" : "Import settings";
		graphics.text(this.font, title, this.width / 2 - this.font.width(title) / 2, 30, 0xFFFFFFFF, false);

		String hint = save
				? "Type the folder, or the full path of a .txt file."
				: "Type the folder that holds " + SpotifyHudConfig.settingsFileName() + ", or the full path of the file.";
		graphics.text(this.font, hint, this.width / 2 - this.font.width(hint) / 2, 46, 0xFFAAAAAA, false);

		if (!status.isEmpty()) {
			graphics.text(this.font, status, 8, this.height - 40, 0xFFFF8080, false);
		}
	}

	@Override
	public void onClose() {
		this.minecraft.setScreenAndShow(this.parent);
	}
}
