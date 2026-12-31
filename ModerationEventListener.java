package com.frantiqo.donutsmp.client.streaming.twitch;

@FunctionalInterface
public interface ModerationEventListener {
	void onModerationEvent(ModerationEvent event);
}
