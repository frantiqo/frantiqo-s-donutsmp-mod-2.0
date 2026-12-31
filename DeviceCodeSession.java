package com.frantiqo.donutsmp.client.streaming.twitch;

/**
 * Active Device Code Grant session shown in the mod UI.
 */
public final class DeviceCodeSession {
	public final String deviceCode;
	public final String userCode;
	public final String verificationUri;
	public final int intervalSeconds;
	public final long expiresAtEpochMs;

	public DeviceCodeSession(
		String deviceCode,
		String userCode,
		String verificationUri,
		int intervalSeconds,
		int expiresInSeconds
	) {
		this.deviceCode = deviceCode;
		this.userCode = userCode;
		this.verificationUri = verificationUri;
		this.intervalSeconds = Math.max(1, intervalSeconds);
		this.expiresAtEpochMs = System.currentTimeMillis() + Math.max(1, expiresInSeconds) * 1000L;
	}

	public boolean isExpired(long nowMs) {
		return nowMs >= expiresAtEpochMs;
	}

	public int secondsRemaining(long nowMs) {
		return (int) Math.max(0, (expiresAtEpochMs - nowMs) / 1000L);
	}
}
