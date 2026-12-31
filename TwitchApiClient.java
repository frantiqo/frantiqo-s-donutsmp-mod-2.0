package com.frantiqo.donutsmp.client.streaming.twitch;

import com.frantiqo.donutsmp.DonutSmpMod;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;

/**
 * Thin Helix client that always uses a validated user access token from {@link TwitchAuthService}.
 * Kept separate from money tracking.
 */
public final class TwitchApiClient {
	private final TwitchAuthService auth;
	private final String clientId;

	public TwitchApiClient(TwitchAuthService auth, String clientId) {
		this.auth = auth;
		this.clientId = clientId;
	}

	public Optional<JsonObject> getUsersSelf() {
		try {
			String token = auth.ensureValidAccessToken(clientId);
			TwitchHttp.HttpResult res = TwitchHttp.get(
				TwitchHttp.HELIX_BASE + "/users",
				Map.of(
					"Authorization", "Bearer " + token,
					"Client-Id", clientId
				)
			);
			if (!res.ok()) {
				DonutSmpMod.LOGGER.warn("Helix get users failed: {} {}", res.status(), res.body());
				return Optional.empty();
			}
			JsonObject root = res.jsonObject();
			if (!root.has("data") || !root.get("data").isJsonArray()) {
				return Optional.empty();
			}
			JsonArray data = root.getAsJsonArray("data");
			if (data.isEmpty() || !data.get(0).isJsonObject()) {
				return Optional.empty();
			}
			return Optional.of(data.get(0).getAsJsonObject());
		} catch (IOException e) {
			DonutSmpMod.LOGGER.warn("Helix get users error: {}", e.toString());
			return Optional.empty();
		}
	}

	public Optional<String> resolveUserId(String login) {
		if (login == null || login.isBlank()) {
			return Optional.empty();
		}
		try {
			String token = auth.ensureValidAccessToken(clientId);
			String url = TwitchHttp.HELIX_BASE + "/users?login=" + login.trim().toLowerCase();
			TwitchHttp.HttpResult res = TwitchHttp.get(
				url,
				Map.of(
					"Authorization", "Bearer " + token,
					"Client-Id", clientId
				)
			);
			if (!res.ok()) {
				return Optional.empty();
			}
			JsonArray data = res.jsonObject().getAsJsonArray("data");
			if (data == null || data.isEmpty()) {
				return Optional.empty();
			}
			JsonElement first = data.get(0);
			if (!first.isJsonObject()) {
				return Optional.empty();
			}
			JsonObject user = first.getAsJsonObject();
			return user.has("id") ? Optional.of(user.get("id").getAsString()) : Optional.empty();
		} catch (Exception e) {
			return Optional.empty();
		}
	}
}
