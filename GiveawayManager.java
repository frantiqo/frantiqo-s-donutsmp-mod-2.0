package com.frantiqo.donutsmp.client.streaming;

import com.frantiqo.donutsmp.DonutSmpMod;
import com.frantiqo.donutsmp.client.config.ModConfig;
import com.frantiqo.donutsmp.client.streaming.twitch.TwitchChatMessage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Streamer giveaway tool: keyword entries from Twitch EventSub chat.
 * Isolated from the financial tracking engine.
 */
public final class GiveawayManager {
	private final ModConfig config;
	private final Set<String> participants = Collections.synchronizedSet(new LinkedHashSet<>());
	private final Set<String> ignoredLogins = Collections.synchronizedSet(new LinkedHashSet<>());
	private volatile boolean active;
	private volatile String lastWinner = "";

	public GiveawayManager(ModConfig config) {
		this.config = config;
		if (config.giveaway != null && config.giveaway.ignoredUsers != null) {
			for (String u : config.giveaway.ignoredUsers) {
				if (u != null && !u.isBlank()) {
					ignoredLogins.add(u.toLowerCase(Locale.ROOT));
				}
			}
		}
	}

	public synchronized void start() {
		participants.clear();
		lastWinner = "";
		active = true;
		DonutSmpMod.LOGGER.info("Giveaway started (keyword={})", keyword());
	}

	public synchronized void stop() {
		active = false;
	}

	public boolean isActive() {
		return active;
	}

	public String keyword() {
		if (config.giveaway == null || config.giveaway.keyword == null || config.giveaway.keyword.isBlank()) {
			return "!giveaway";
		}
		return config.giveaway.keyword.trim();
	}

	public void setKeyword(String keyword) {
		if (config.giveaway == null) {
			return;
		}
		config.giveaway.keyword = keyword == null ? "!giveaway" : keyword.trim();
		config.save();
	}

	public List<String> getParticipants() {
		synchronized (participants) {
			return new ArrayList<>(participants);
		}
	}

	public int participantCount() {
		return participants.size();
	}

	public void addIgnored(String login) {
		if (login == null || login.isBlank()) {
			return;
		}
		ignoredLogins.add(login.toLowerCase(Locale.ROOT));
		persistIgnored();
	}

	public void removeIgnored(String login) {
		if (login == null) {
			return;
		}
		ignoredLogins.remove(login.toLowerCase(Locale.ROOT));
		persistIgnored();
	}

	public Set<String> getIgnored() {
		return Set.copyOf(ignoredLogins);
	}

	/**
	 * Called from EventSub chat listener. Thread-safe.
	 */
	public void onChatMessage(TwitchChatMessage message) {
		if (!active || message == null) {
			return;
		}
		String login = message.chatterLogin == null ? "" : message.chatterLogin.toLowerCase(Locale.ROOT);
		if (login.isEmpty() || ignoredLogins.contains(login)) {
			return;
		}
		if (!message.containsKeyword(keyword())) {
			return;
		}
		boolean added = participants.add(login);
		if (added) {
			DonutSmpMod.LOGGER.info("Giveaway entry: {}", login);
		}
	}

	public synchronized String pickWinner() {
		List<String> list = getParticipants();
		if (list.isEmpty()) {
			lastWinner = "";
			return "";
		}
		String winner = list.get(ThreadLocalRandom.current().nextInt(list.size()));
		lastWinner = winner;
		return winner;
	}

	public String getLastWinner() {
		return lastWinner;
	}

	public String statusLine() {
		if (!active) {
			return "Giveaway inactive · keyword " + keyword();
		}
		return "Giveaway LIVE · " + participantCount() + " entries · keyword " + keyword();
	}

	private void persistIgnored() {
		if (config.giveaway == null) {
			return;
		}
		config.giveaway.ignoredUsers = new ArrayList<>(ignoredLogins);
		config.save();
	}
}
