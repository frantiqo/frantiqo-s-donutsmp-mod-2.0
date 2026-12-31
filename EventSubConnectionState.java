package com.frantiqo.donutsmp.client.streaming.twitch;

public enum EventSubConnectionState {
	DISCONNECTED,
	CONNECTING,
	/** WebSocket open; waiting for session_welcome. */
	HANDSHAKING,
	/** session_id known; creating channel.chat.message subscription. */
	SUBSCRIBING,
	CONNECTED,
	RECONNECTING,
	ERROR;

	public boolean isLive() {
		return this == CONNECTED;
	}

	public boolean isBusy() {
		return this == CONNECTING || this == HANDSHAKING || this == SUBSCRIBING || this == RECONNECTING;
	}
}
