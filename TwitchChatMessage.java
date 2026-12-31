package com.frantiqo.donutsmp.client.streaming.twitch;

/**
 * Normalized chat message from EventSub {@code channel.chat.message}.
 */
public final class TwitchChatMessage {
	public final String messageId;
	public final String broadcasterUserId;
	public final String broadcasterLogin;
	public final String chatterUserId;
	public final String chatterLogin;
	public final String chatterDisplayName;
	public final String text;
	public final long receivedAtEpochMs;

	public TwitchChatMessage(
		String messageId,
		String broadcasterUserId,
		String broadcasterLogin,
		String chatterUserId,
		String chatterLogin,
		String chatterDisplayName,
		String text
	) {
		this.messageId = messageId == null ? "" : messageId;
		this.broadcasterUserId = broadcasterUserId == null ? "" : broadcasterUserId;
		this.broadcasterLogin = broadcasterLogin == null ? "" : broadcasterLogin;
		this.chatterUserId = chatterUserId == null ? "" : chatterUserId;
		this.chatterLogin = chatterLogin == null ? "" : chatterLogin;
		this.chatterDisplayName = chatterDisplayName == null ? "" : chatterDisplayName;
		this.text = text == null ? "" : text;
		this.receivedAtEpochMs = System.currentTimeMillis();
	}

	/** Case-insensitive keyword match on the full message text. */
	public boolean containsKeyword(String keyword) {
		if (keyword == null || keyword.isBlank() || text.isBlank()) {
			return false;
		}
		return text.toLowerCase().contains(keyword.trim().toLowerCase());
	}
}
