package com.wrench.spotifyhud.render;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import net.minecraft.client.renderer.texture.DynamicTexture;

/**
 * A dynamic texture that is read with smooth (linear) sampling.
 *
 * <p>Minecraft reads most textures with hard sampling, which makes small or scaled images look
 * pixelated. Masks and font atlases use this class instead, so their edges stay smooth.
 */
public class SmoothTexture extends DynamicTexture {

	public SmoothTexture(String name, NativeImage image) {
		super(() -> name, image);

		GpuSampler sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR, false);
		if (sampler != null) {
			this.sampler = sampler;
		}
	}
}
