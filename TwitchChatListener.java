package com.frantiqo.donutsmp.client.streaming.twitch;

@FunctionalInterface
public interface TwitchChatListener {
	void onChatMessage(TwitchChatMessage message);
}
