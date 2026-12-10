package com.wrench.spotifyhud.render;

import com.mojang.blaze3d.platform.NativeImage;
import com.wrench.spotifyhud.spotify.Track;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Covers decoded once per song into a texture, kept in a small cache that releases the texture it
 * drops.
 */
public final class ArtTextureCache {

	private static final int MAX_ENTRIES = 8;
	private static final int MAX_FAILED = 32;

	private static final Map<String, Entry> CACHE = new LinkedHashMap<>(MAX_ENTRIES, 0.75f, true);
	private static final Map<String, Boolean> FAILED = new LinkedHashMap<>();
	private static int counter;

	public record Entry(Identifier id, int width, int height) {
	}

	/** The texture of this song's cover, or null when there is none or it cannot be decoded. */
	public static Entry get(Track track, byte[] bytes) {
		if (track == null || bytes == null || bytes.length == 0) {
			return null;
		}

		String key = track.canonicalKey();
		Entry existing = CACHE.get(key);
		if (existing != null) {
			return existing;
		}
		if (FAILED.containsKey(key)) {
			return null;
		}

		try {
			NativeImage image = NativeImage.read(bytes);
			Identifier id = Identifier.fromNamespaceAndPath("spotifyhud",
					"art/" + (counter++ & 0xFFFF) + "_" + track.shortKey());
			// Smooth sampling, so a scaled cover is not blocky.
			DynamicTexture texture = new SmoothTexture("spotifyhud-art", image);
			Minecraft.getInstance().getTextureManager().register(id, texture);

			Entry entry = new Entry(id, image.getWidth(), image.getHeight());
			CACHE.put(key, entry);
			trim();
			return entry;
		} catch (Throwable error) {
			if (FAILED.size() >= MAX_FAILED) {
				FAILED.clear();
			}
			FAILED.put(key, Boolean.TRUE);
			return null;
		}
	}

	private static void trim() {
		if (CACHE.size() <= MAX_ENTRIES) {
			return;
		}

		Iterator<Map.Entry<String, Entry>> iterator = CACHE.entrySet().iterator();
		while (CACHE.size() > MAX_ENTRIES && iterator.hasNext()) {
			Entry entry = iterator.next().getValue();
			iterator.remove();
			Minecraft.getInstance().getTextureManager().release(entry.id());
		}
	}

	public static void clear() {
		for (Entry entry : CACHE.values()) {
			Minecraft.getInstance().getTextureManager().release(entry.id());
		}
		CACHE.clear();
		FAILED.clear();
	}

	private ArtTextureCache() {
	}
}
