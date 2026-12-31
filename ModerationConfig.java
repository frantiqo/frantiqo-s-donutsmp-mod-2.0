package com.frantiqo.donutsmp.client.config;

/**
 * Twitch chat moderation monitor settings (Streaming tools).
 */
public final class ModerationConfig {
	/** Subscribe to message delete / chat clear (user:read:chat). */
	public boolean monitorChatControls = true;
	/** Subscribe to channel.ban / unban when channel:moderate is granted. */
	public boolean monitorBans = true;
	/** Subscribe to channel.moderate v2 when moderator scopes are granted. */
	public boolean monitorModActions = true;
	/** Request moderation scopes at login (device flow). */
	public boolean requestModerationScopes = true;
	/** Keep monitor feed enabled. */
	public boolean feedEnabled = true;
}
