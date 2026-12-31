package com.frantiqo.donutsmp.client.streaming.twitch;

import java.util.ArrayList;
import java.util.List;

/**
 * Persisted Twitch OAuth credentials for a public client (Device Code Flow).
 * Access tokens expire ~4 hours; refresh tokens for public clients expire after 30 days of inactivity
 * and are single-use on each refresh response (store the new refresh token every time).
 */
public final class TwitchToken {
	public String accessToken = "";
	public String refreshToken = "";
	/** Epoch millis when the access token is expected to expire (best-effort). */
	public long accessExpiresAtEpochMs;
	public List<String> scopes = new ArrayList<>();
	public String tokenType = "bearer";
	/** Helix user id of the authorized account (from /validate). */
	public String userId = "";
	/** Twitch login (lowercase) of the authorized account. */
	public String login = "";
	public String clientId = "";

	public boolean hasAccessToken() {
		return accessToken != null && !accessToken.isBlank();
	}

	public boolean hasRefreshToken() {
		return refreshToken != null && !refreshToken.isBlank();
	}

	public boolean isAccessLikelyExpired(long nowMs) {
		if (accessExpiresAtEpochMs <= 0L) {
			return false;
		}
		// Refresh a minute early
		return nowMs >= accessExpiresAtEpochMs - 60_000L;
	}

	public void applyTokenResponse(String access, String refresh, int expiresInSeconds, List<String> newScopes) {
		if (access != null && !access.isBlank()) {
			this.accessToken = access;
		}
		if (refresh != null && !refresh.isBlank()) {
			this.refreshToken = refresh;
		}
		if (expiresInSeconds > 0) {
			this.accessExpiresAtEpochMs = System.currentTimeMillis() + expiresInSeconds * 1000L;
		}
		if (newScopes != null && !newScopes.isEmpty()) {
			this.scopes = new ArrayList<>(newScopes);
		}
	}

	public void clear() {
		accessToken = "";
		refreshToken = "";
		accessExpiresAtEpochMs = 0L;
		scopes.clear();
		tokenType = "bearer";
		userId = "";
		login = "";
	}

	public TwitchToken copy() {
		TwitchToken t = new TwitchToken();
		t.accessToken = this.accessToken;
		t.refreshToken = this.refreshToken;
		t.accessExpiresAtEpochMs = this.accessExpiresAtEpochMs;
		t.scopes = new ArrayList<>(this.scopes);
		t.tokenType = this.tokenType;
		t.userId = this.userId;
		t.login = this.login;
		t.clientId = this.clientId;
		return t;
	}
}
