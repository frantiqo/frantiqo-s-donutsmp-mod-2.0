package com.frantiqo.donutsmp.client;

import com.frantiqo.donutsmp.DonutSmpMod;
import com.frantiqo.donutsmp.client.config.ModConfig;
import com.frantiqo.donutsmp.client.streaming.GiveawayManager;
import com.frantiqo.donutsmp.client.streaming.twitch.TwitchBridge;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;

/**
 * Client entrypoint. Twitch auth + EventSub chat + moderation monitor restore on start.
 */
public class DonutSmpClient implements ClientModInitializer {
	public static ModConfig CONFIG;
	public static TwitchBridge TWITCH;
	public static GiveawayManager GIVEAWAY;

	@Override
	public void onInitializeClient() {
		CONFIG = ModConfig.load();
		GIVEAWAY = new GiveawayManager(CONFIG);
		TWITCH = new TwitchBridge(CONFIG);
		TWITCH.setGiveawayManager(GIVEAWAY);

		ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
			if (CONFIG.twitch != null && CONFIG.twitch.autoConnectOnStart) {
				TWITCH.onClientStart();
			}
		});

		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> TWITCH.onClientStop());

		DonutSmpMod.LOGGER.info("DonutSMP client ready (Twitch auth + EventSub chat + moderation monitor)");
	}
}
