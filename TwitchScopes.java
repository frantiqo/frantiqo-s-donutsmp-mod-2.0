package com.frantiqo.donutsmp.client.streaming.twitch;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * OAuth scopes for DonutSMP streaming (EventSub chat + moderation monitor).
 */
public final class TwitchScopes {
	/** EventSub channel.chat.* over WebSocket. */
	public static final String USER_READ_CHAT = "user:read:chat";

	/**
	 * channel.ban / channel.unban (broadcaster token).
	 * Documented on those subscription types; request only when moderation monitor is enabled.
	 */
	public static final String CHANNEL_MODERATE = "channel:moderate";

	/**
	 * channel.moderate v2 (subset — request read scopes used by common actions).
	 * Full v2 needs many moderator:read:* scopes; we request the banned-users read scope
	 * as a practical default for ban/timeout visibility via moderate events when available.
	 */
	public static final String MODERATOR_READ_BANNED_USERS = "moderator:read:banned_users";
	public static final String MODERATOR_READ_CHAT_MESSAGES = "moderator:read:chat_messages";

	/** Chat + message delete / clear (always). */
	public static final List<String> DEFAULT = List.of(USER_READ_CHAT);

	/** Chat + moderation monitor (streamer on own channel). */
	public static final List<String> WITH_MODERATION = List.of(
		USER_READ_CHAT,
		CHANNEL_MODERATE,
		MODERATOR_READ_BANNED_USERS,
		MODERATOR_READ_CHAT_MESSAGES
	);

	private TwitchScopes() {}

	public static List<String> forLogin(boolean moderationMonitor) {
		return moderationMonitor ? new ArrayList<>(WITH_MODERATION) : new ArrayList<>(DEFAULT);
	}

	public static String spaceDelimited(List<String> scopes) {
		return scopes.stream().filter(s -> s != null && !s.isBlank()).collect(Collectors.joining(" "));
	}

	public static Set<String> normalize(List<String> scopes) {
		if (scopes == null || scopes.isEmpty()) {
			return new LinkedHashSet<>(DEFAULT);
		}
		return scopes.stream()
			.filter(s -> s != null && !s.isBlank())
			.collect(Collectors.toCollection(LinkedHashSet::new));
	}

	public static List<String> fromSpaceDelimited(String raw) {
		if (raw == null || raw.isBlank()) {
			return Collections.emptyList();
		}
		return Arrays.stream(raw.trim().split("\\s+"))
			.filter(s -> !s.isBlank())
			.collect(Collectors.toList());
	}

	public static boolean hasScope(List<String> granted, String needed) {
		if (granted == null || needed == null) {
			return false;
		}
		for (String s : granted) {
			if (needed.equalsIgnoreCase(s)) {
				return true;
			}
		}
		return false;
	}
}
