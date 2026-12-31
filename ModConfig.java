package com.frantiqo.donutsmp.client.config;

import com.frantiqo.donutsmp.DonutSmpMod;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Root configuration + session data. All settings persist between Minecraft sessions.
 */
public final class ModConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	public TwitchConfig twitch = new TwitchConfig();
	public GiveawayConfig giveaway = new GiveawayConfig();
	public ModerationConfig moderation = new ModerationConfig();
	public String apiKey = "";
	public String ordersKey = "";
	public float menuOpacity = 0.92f;

	private transient Path path;

	public static ModConfig load() {
		Path dir = FabricLoader.getInstance().getConfigDir().resolve("donutsmp");
		Path file = dir.resolve("config.json");
		ModConfig cfg = new ModConfig();
		cfg.path = file;
		try {
			Files.createDirectories(dir);
			if (Files.isRegularFile(file)) {
				try (Reader reader = Files.newBufferedReader(file)) {
					ModConfig loaded = GSON.fromJson(reader, ModConfig.class);
					if (loaded != null) {
						loaded.path = file;
						if (loaded.twitch == null) {
							loaded.twitch = new TwitchConfig();
						}
						if (loaded.giveaway == null) {
							loaded.giveaway = new GiveawayConfig();
						}
						if (loaded.moderation == null) {
							loaded.moderation = new ModerationConfig();
						}
						return loaded;
					}
				}
			}
		} catch (Exception e) {
			DonutSmpMod.LOGGER.error("Failed to load config, using defaults", e);
		}
		cfg.save();
		return cfg;
	}

	public synchronized void save() {
		if (path == null) {
			path = FabricLoader.getInstance().getConfigDir().resolve("donutsmp").resolve("config.json");
		}
		try {
			Files.createDirectories(path.getParent());
			Path tmp = path.resolveSibling(path.getFileName().toString() + ".tmp");
			try (Writer writer = Files.newBufferedWriter(tmp)) {
				GSON.toJson(this, writer);
			}
			Files.move(tmp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			try {
				Files.createDirectories(path.getParent());
				try (Writer writer = Files.newBufferedWriter(path)) {
					GSON.toJson(this, writer);
				}
			} catch (IOException e2) {
				DonutSmpMod.LOGGER.error("Failed to save config", e2);
			}
		}
	}
}
