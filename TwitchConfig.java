package com.frantiqo.donutsmp.client.config;

import com.frantiqo.donutsmp.client.streaming.twitch.TwitchToken;

import java.util.ArrayList;
import java.util.List;

/**
 * Persisted Twitch settings. Tokens are stored under the mod config directory
 * (client-side only). Prefer registering a Public Twitch application so no client secret is required.
 */
public final class TwitchConfig {
	/** From https://dev.twitch.tv/console — Public client type recommended for this mod. */
	public String clientId = "";
	/** Optional channel login to monitor for giveaways (defaults to authorized user). */
	public String channelLogin = "";
	public boolean autoConnectOnStart = true;

	public String accessToken = "";
	public String refreshToken = "";
	public long accessExpiresAtEpochMs;
	public List<String> scopes = new ArrayList<>();
	public String userId = "";
	public String login = "";

	public TwitchToken toToken() {
		TwitchToken t = new TwitchToken();
		t.clientId = clientId == null ? "" : clientId;
		t.accessToken = accessToken == null ? "" : accessToken;
		t.refreshToken = refreshToken == null ? "" : refreshToken;
		t.accessExpiresAtEpochMs = accessExpiresAtEpochMs;
		t.scopes = scopes == null ? new ArrayList<>() : new ArrayList<>(scopes);
		t.userId = userId == null ? "" : userId;
		t.login = login == null ? "" : login;
		return t;
	}

	public void applyToken(TwitchToken t) {
		if (t == null) {
			clearTokens();
			return;
		}
		accessToken = t.accessToken == null ? "" : t.accessToken;
		refreshToken = t.refreshToken == null ? "" : t.refreshToken;
		accessExpiresAtEpochMs = t.accessExpiresAtEpochMs;
		scopes = t.scopes == null ? new ArrayList<>() : new ArrayList<>(t.scopes);
		userId = t.userId == null ? "" : t.userId;
		login = t.login == null ? "" : t.login;
		if (t.clientId != null && !t.clientId.isBlank()) {
			clientId = t.clientId;
		}
	}

	public void clearTokens() {
		accessToken = "";
		refreshToken = "";
		accessExpiresAtEpochMs = 0L;
		scopes = new ArrayList<>();
		userId = "";
		login = "";
	}
}
