package com.frantiqo.donutsmp.client.streaming.twitch;

/**
 * Single moderation / chat-control event for the in-mod monitor feed.
 */
public final class ModerationEvent {
	public final ModerationEventType type;
	public final String broadcasterLogin;
	public final String broadcasterUserId;
	/** Moderator / actor when known. */
	public final String actorLogin;
	public final String actorUserId;
	/** Target chatter when known. */
	public final String targetLogin;
	public final String targetUserId;
	public final String messageId;
	public final String detail;
	/** Timeout duration in seconds; 0 if permanent ban or N/A. */
	public final int durationSeconds;
	public final long receivedAtEpochMs;
	public final String rawSubscriptionType;

	public ModerationEvent(
		ModerationEventType type,
		String broadcasterLogin,
		String broadcasterUserId,
		String actorLogin,
		String actorUserId,
		String targetLogin,
		String targetUserId,
		String messageId,
		String detail,
		int durationSeconds,
		String rawSubscriptionType
	) {
		this.type = type == null ? ModerationEventType.UNKNOWN : type;
		this.broadcasterLogin = nz(broadcasterLogin);
		this.broadcasterUserId = nz(broadcasterUserId);
		this.actorLogin = nz(actorLogin);
		this.actorUserId = nz(actorUserId);
		this.targetLogin = nz(targetLogin);
		this.targetUserId = nz(targetUserId);
		this.messageId = nz(messageId);
		this.detail = nz(detail);
		this.durationSeconds = Math.max(0, durationSeconds);
		this.receivedAtEpochMs = System.currentTimeMillis();
		this.rawSubscriptionType = nz(rawSubscriptionType);
	}

	public String summaryLine() {
		StringBuilder sb = new StringBuilder(type.displayName());
		if (!targetLogin.isEmpty()) {
			sb.append(" · ").append(targetLogin);
		}
		if (durationSeconds > 0) {
			sb.append(" · ").append(durationSeconds).append('s');
		}
		if (!actorLogin.isEmpty()) {
			sb.append(" · by ").append(actorLogin);
		}
		if (!detail.isEmpty()) {
			sb.append(" · ").append(detail);
		}
		return sb.toString();
	}

	private static String nz(String s) {
		return s == null ? "" : s;
	}
}
