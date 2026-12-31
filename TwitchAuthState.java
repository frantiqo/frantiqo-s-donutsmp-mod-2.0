package com.frantiqo.donutsmp.client.streaming.twitch;

/**
 * UI-facing connection state for Twitch authentication.
 */
public enum TwitchAuthState {
	DISCONNECTED,
	/** Device code requested; waiting for the user to authorize in a browser. */
	PENDING_DEVICE,
	/** Background token exchange / refresh in progress. */
	AUTHENTICATING,
	CONNECTED,
	ERROR;

	public boolean isConnected() {
		return this == CONNECTED;
	}

	public boolean isBusy() {
		return this == PENDING_DEVICE || this == AUTHENTICATING;
	}
}
