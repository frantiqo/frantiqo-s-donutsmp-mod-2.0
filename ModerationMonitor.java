package com.frantiqo.donutsmp.client.streaming.twitch;

import com.frantiqo.donutsmp.DonutSmpMod;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * In-memory feed of recent Twitch chat moderation events for the Streaming UI.
 * Independent of the financial engine.
 */
public final class ModerationMonitor implements ModerationEventListener {
	private static final int MAX_EVENTS = 100;

	private final List<ModerationEvent> recent = new CopyOnWriteArrayList<>();
	private final List<ModerationEventListener> listeners = new CopyOnWriteArrayList<>();
	private volatile boolean enabled = true;
	private volatile long messageDeleteCount;
	private volatile long chatClearCount;
	private volatile long banCount;
	private volatile long timeoutCount;

	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

	public boolean isEnabled() {
		return enabled;
	}

	public void addListener(ModerationEventListener listener) {
		if (listener != null) {
			listeners.add(listener);
		}
	}

	public void removeListener(ModerationEventListener listener) {
		listeners.remove(listener);
	}

	@Override
	public void onModerationEvent(ModerationEvent event) {
		if (!enabled || event == null) {
			return;
		}
		recent.add(0, event);
		while (recent.size() > MAX_EVENTS) {
			recent.remove(recent.size() - 1);
		}
		switch (event.type) {
			case MESSAGE_DELETE -> messageDeleteCount++;
			case CHAT_CLEAR, USER_MESSAGES_CLEAR -> chatClearCount++;
			case BAN -> banCount++;
			case TIMEOUT -> timeoutCount++;
			default -> {
			}
		}
		DonutSmpMod.LOGGER.info("Mod: {}", event.summaryLine());
		for (ModerationEventListener l : listeners) {
			try {
				l.onModerationEvent(event);
			} catch (Exception e) {
				DonutSmpMod.LOGGER.debug("Moderation listener error: {}", e.toString());
			}
		}
	}

	public List<ModerationEvent> getRecent() {
		return Collections.unmodifiableList(new ArrayList<>(recent));
	}

	public void clear() {
		recent.clear();
		messageDeleteCount = 0;
		chatClearCount = 0;
		banCount = 0;
		timeoutCount = 0;
	}

	public String statusLine() {
		if (!enabled) {
			return "Moderation monitor off";
		}
		return "Mod monitor · del " + messageDeleteCount
			+ " · clears " + chatClearCount
			+ " · bans " + banCount
			+ " · timeouts " + timeoutCount
			+ " · feed " + recent.size();
	}

	public long getMessageDeleteCount() {
		return messageDeleteCount;
	}

	public long getBanCount() {
		return banCount;
	}

	public long getTimeoutCount() {
		return timeoutCount;
	}
}
