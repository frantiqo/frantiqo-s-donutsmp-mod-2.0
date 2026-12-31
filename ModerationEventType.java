package com.frantiqo.donutsmp.client.streaming.twitch;

/**
 * Normalized moderation / chat-control events the mod can monitor.
 */
public enum ModerationEventType {
	MESSAGE_DELETE,
	CHAT_CLEAR,
	USER_MESSAGES_CLEAR,
	BAN,
	TIMEOUT,
	UNBAN,
	MOD_ACTION,
	UNKNOWN;

	public String displayName() {
		return switch (this) {
			case MESSAGE_DELETE -> "Message deleted";
			case CHAT_CLEAR -> "Chat cleared";
			case USER_MESSAGES_CLEAR -> "User messages cleared";
			case BAN -> "Ban";
			case TIMEOUT -> "Timeout";
			case UNBAN -> "Unban";
			case MOD_ACTION -> "Mod action";
			case UNKNOWN -> "Moderation event";
		};
	}
}
