package com.frantiqo.donutsmp.client.streaming.twitch;

import com.frantiqo.donutsmp.DonutSmpMod;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.Util;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Twitch OAuth for a Minecraft client mod using the Device Code Grant Flow (public client).
 *
 * <p>Flow:
 * <ol>
 *   <li>User enters Client ID (from https://dev.twitch.tv/console — register as Public).</li>
 *   <li>{@link #startDeviceLogin} POSTs to /oauth2/device and shows user_code + verification_uri.</li>
 *   <li>Background poll of /oauth2/token with grant_type device_code until authorized or expired.</li>
 *   <li>Tokens validated via /oauth2/validate; identity stored; refresh on 401 / near expiry.</li>
 * </ol>
 *
 * <p>Streaming tools stay separate from the financial engine — this service only manages auth.
 */
public final class TwitchAuthService {
	private static final String DEVICE_URL = TwitchHttp.ID_BASE + "/oauth2/device";
	private static final String TOKEN_URL = TwitchHttp.ID_BASE + "/oauth2/token";
	private static final String VALIDATE_URL = TwitchHttp.ID_BASE + "/oauth2/validate";
	private static final String REVOKE_URL = TwitchHttp.ID_BASE + "/oauth2/revoke";

	private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "donutsmp-twitch-auth");
		t.setDaemon(true);
		return t;
	});

	private final AtomicReference<TwitchAuthState> state = new AtomicReference<>(TwitchAuthState.DISCONNECTED);
	private final AtomicReference<DeviceCodeSession> deviceSession = new AtomicReference<>();
	private final AtomicReference<String> lastError = new AtomicReference<>("");
	private final AtomicReference<TwitchToken> token = new AtomicReference<>(new TwitchToken());

	private volatile Future<?> pollFuture;
	private volatile Consumer<TwitchAuthState> stateListener = s -> {};
	private volatile Runnable persistCallback = () -> {};

	public void setStateListener(Consumer<TwitchAuthState> listener) {
		this.stateListener = listener != null ? listener : s -> {};
	}

	public void setPersistCallback(Runnable callback) {
		this.persistCallback = callback != null ? callback : () -> {};
	}

	public TwitchAuthState getState() {
		return state.get();
	}

	public String getLastError() {
		return lastError.get();
	}

	public DeviceCodeSession getDeviceSession() {
		return deviceSession.get();
	}

	public TwitchToken getTokenSnapshot() {
		return token.get().copy();
	}

	public boolean isConnected() {
		return state.get() == TwitchAuthState.CONNECTED && token.get().hasAccessToken();
	}

	public String getAccessTokenOrEmpty() {
		return token.get().accessToken == null ? "" : token.get().accessToken;
	}

	public String getLoginOrEmpty() {
		return token.get().login == null ? "" : token.get().login;
	}

	/** Restore tokens loaded from disk; validates on a background thread. */
	public void restore(TwitchToken stored) {
		if (stored == null || !stored.hasAccessToken()) {
			setState(TwitchAuthState.DISCONNECTED);
			return;
		}
		token.set(stored.copy());
		setState(TwitchAuthState.AUTHENTICATING);
		worker.execute(() -> {
			try {
				ensureValidAccessToken(stored.clientId);
				setState(TwitchAuthState.CONNECTED);
				lastError.set("");
			} catch (Exception e) {
				DonutSmpMod.LOGGER.warn("Twitch token restore failed: {}", e.toString());
				lastError.set(e.getMessage() == null ? "Token restore failed" : e.getMessage());
				token.get().clear();
				setState(TwitchAuthState.DISCONNECTED);
				persistCallback.run();
			}
		});
	}

	/**
	 * Start Device Code Flow. Client ID must be a Public Twitch application.
	 */
	public void startDeviceLogin(String clientId, List<String> scopes) {
		Objects.requireNonNull(clientId, "clientId");
		cancelPolling();
		String cid = clientId.trim();
		if (cid.isEmpty()) {
			fail("Enter your Twitch Client ID first (dev.twitch.tv/console, Public app).");
			return;
		}
		List<String> scopeList = new ArrayList<>(TwitchScopes.normalize(scopes));
		setState(TwitchAuthState.AUTHENTICATING);
		lastError.set("");
		deviceSession.set(null);

		worker.execute(() -> {
			try {
				Map<String, String> form = new LinkedHashMap<>();
				form.put("client_id", cid);
				form.put("scopes", TwitchScopes.spaceDelimited(scopeList));

				TwitchHttp.HttpResult res = TwitchHttp.postForm(DEVICE_URL, form);
				JsonObject json = res.jsonObject();
				if (!res.ok()) {
					fail(messageFromError(json, "Device authorization failed (" + res.status() + ")"));
					return;
				}

				String deviceCode = text(json, "device_code");
				String userCode = text(json, "user_code");
				String verificationUri = text(json, "verification_uri");
				int interval = json.has("interval") ? json.get("interval").getAsInt() : 5;
				int expiresIn = json.has("expires_in") ? json.get("expires_in").getAsInt() : 1800;

				if (deviceCode.isEmpty() || userCode.isEmpty() || verificationUri.isEmpty()) {
					fail("Twitch returned an incomplete device response.");
					return;
				}

				DeviceCodeSession session = new DeviceCodeSession(deviceCode, userCode, verificationUri, interval, expiresIn);
				deviceSession.set(session);
				setState(TwitchAuthState.PENDING_DEVICE);

				// Open browser to the activation page when possible
				try {
					Util.getPlatform().openUri(verificationUri);
				} catch (Exception openEx) {
					DonutSmpMod.LOGGER.info("Could not open browser automatically: {}", openEx.toString());
				}

				pollFuture = worker.submit(() -> pollForToken(cid, session, scopeList));
			} catch (Exception e) {
				DonutSmpMod.LOGGER.error("Twitch device login failed", e);
				fail(e.getMessage() == null ? "Network error starting Twitch login" : e.getMessage());
			}
		});
	}

	public void cancelLogin() {
		cancelPolling();
		deviceSession.set(null);
		if (state.get() == TwitchAuthState.PENDING_DEVICE || state.get() == TwitchAuthState.AUTHENTICATING) {
			if (!token.get().hasAccessToken()) {
				setState(TwitchAuthState.DISCONNECTED);
			} else {
				setState(TwitchAuthState.CONNECTED);
			}
		}
		lastError.set("");
	}

	public void logout(String clientId) {
		cancelPolling();
		TwitchToken current = token.get().copy();
		token.get().clear();
		deviceSession.set(null);
		setState(TwitchAuthState.DISCONNECTED);
		lastError.set("");
		persistCallback.run();

		if (current.hasAccessToken() && clientId != null && !clientId.isBlank()) {
			worker.execute(() -> {
				try {
					Map<String, String> form = new LinkedHashMap<>();
					form.put("client_id", clientId.trim());
					form.put("token", current.accessToken);
					TwitchHttp.postForm(REVOKE_URL, form);
				} catch (Exception e) {
					DonutSmpMod.LOGGER.debug("Twitch revoke failed (ignored): {}", e.toString());
				}
			});
		}
	}

	/**
	 * Returns a usable access token, refreshing if needed. Call from worker threads only.
	 */
	public synchronized String ensureValidAccessToken(String clientId) throws IOException {
		TwitchToken t = token.get();
		if (!t.hasAccessToken()) {
			throw new IOException("Not connected to Twitch");
		}
		long now = System.currentTimeMillis();
		if (!t.isAccessLikelyExpired(now)) {
			// Still validate hourly-ish when already thought valid
			return t.accessToken;
		}
		if (!t.hasRefreshToken()) {
			throw new IOException("Access token expired and no refresh token is stored. Log in again.");
		}
		refreshAccessToken(clientId.trim());
		return token.get().accessToken;
	}

	/** Force validate; updates login/userId. */
	public void validateNow(String clientId) {
		worker.execute(() -> {
			try {
				ensureValidAccessToken(clientId);
				validateAndFillIdentity();
				setState(TwitchAuthState.CONNECTED);
				lastError.set("");
				persistCallback.run();
			} catch (Exception e) {
				fail(e.getMessage() == null ? "Validation failed" : e.getMessage());
				token.get().clear();
				setState(TwitchAuthState.DISCONNECTED);
				persistCallback.run();
			}
		});
	}

	private void pollForToken(String clientId, DeviceCodeSession session, List<String> scopes) {
		long nextAttempt = System.currentTimeMillis();
		while (!Thread.currentThread().isInterrupted()) {
			long now = System.currentTimeMillis();
			if (session.isExpired(now)) {
				fail("Device code expired. Start login again.");
				deviceSession.set(null);
				return;
			}
			if (now < nextAttempt) {
				try {
					Thread.sleep(Math.min(500L, nextAttempt - now));
				} catch (InterruptedException ie) {
					Thread.currentThread().interrupt();
					return;
				}
				continue;
			}

			try {
				Map<String, String> form = new LinkedHashMap<>();
				form.put("client_id", clientId);
				form.put("device_code", session.deviceCode);
				form.put("grant_type", "urn:ietf:params:oauth:grant-type:device_code");

				TwitchHttp.HttpResult res = TwitchHttp.postForm(TOKEN_URL, form);
				JsonObject json = res.jsonObject();

				if (res.ok() && json.has("access_token")) {
					applyTokenJson(json, clientId, scopes);
					validateAndFillIdentity();
					deviceSession.set(null);
					setState(TwitchAuthState.CONNECTED);
					lastError.set("");
					persistCallback.run();
					DonutSmpMod.LOGGER.info("Twitch connected as {}", token.get().login);
					return;
				}

				String message = text(json, "message");
				if (message.isEmpty() && json.has("error")) {
					message = text(json, "error");
				}
				String lower = message.toLowerCase();

				if (lower.contains("authorization_pending") || lower.contains("pending")) {
					nextAttempt = System.currentTimeMillis() + session.intervalSeconds * 1000L;
					continue;
				}
				if (lower.contains("slow_down")) {
					nextAttempt = System.currentTimeMillis() + (session.intervalSeconds + 5) * 1000L;
					continue;
				}
				if (lower.contains("expired") || lower.contains("invalid device")) {
					fail("Device code expired or invalid. Start login again.");
					deviceSession.set(null);
					return;
				}
				if (lower.contains("access_denied") || lower.contains("denied")) {
					fail("Authorization denied on Twitch.");
					deviceSession.set(null);
					return;
				}

				// Unknown error — keep polling a few times unless hard failure
				if (res.status() == 400 || res.status() == 401 || res.status() == 403) {
					fail(message.isEmpty() ? "Twitch authorization failed (" + res.status() + ")" : message);
					deviceSession.set(null);
					return;
				}
				nextAttempt = System.currentTimeMillis() + session.intervalSeconds * 1000L;
			} catch (Exception e) {
				DonutSmpMod.LOGGER.warn("Twitch poll error: {}", e.toString());
				nextAttempt = System.currentTimeMillis() + Math.max(5, session.intervalSeconds) * 1000L;
			}
		}
	}

	private void refreshAccessToken(String clientId) throws IOException {
		TwitchToken t = token.get();
		Map<String, String> form = new LinkedHashMap<>();
		form.put("client_id", clientId);
		form.put("grant_type", "refresh_token");
		form.put("refresh_token", t.refreshToken);
		// Public clients must NOT send client_secret

		TwitchHttp.HttpResult res = TwitchHttp.postForm(TOKEN_URL, form);
		JsonObject json = res.jsonObject();
		if (!res.ok() || !json.has("access_token")) {
			throw new IOException(messageFromError(json, "Refresh failed (" + res.status() + ")"));
		}
		applyTokenJson(json, clientId, t.scopes);
		persistCallback.run();
	}

	private void validateAndFillIdentity() throws IOException {
		TwitchToken t = token.get();
		Map<String, String> headers = Map.of(
			"Authorization", "OAuth " + t.accessToken
		);
		TwitchHttp.HttpResult res = TwitchHttp.get(VALIDATE_URL, headers);
		JsonObject json = res.jsonObject();
		if (!res.ok()) {
			throw new IOException(messageFromError(json, "Validate failed (" + res.status() + ")"));
		}
		t.clientId = text(json, "client_id");
		t.login = text(json, "login");
		t.userId = text(json, "user_id");
		if (json.has("expires_in") && json.get("expires_in").isJsonPrimitive()) {
			int expiresIn = json.get("expires_in").getAsInt();
			if (expiresIn > 0) {
				t.accessExpiresAtEpochMs = System.currentTimeMillis() + expiresIn * 1000L;
			}
		}
		if (json.has("scopes") && json.get("scopes").isJsonArray()) {
			List<String> scopes = new ArrayList<>();
			JsonArray arr = json.getAsJsonArray("scopes");
			for (JsonElement el : arr) {
				if (el.isJsonPrimitive()) {
					scopes.add(el.getAsString());
				}
			}
			t.scopes = scopes;
		}
		token.set(t);
	}

	private void applyTokenJson(JsonObject json, String clientId, List<String> fallbackScopes) {
		TwitchToken t = token.get().copy();
		String access = text(json, "access_token");
		String refresh = text(json, "refresh_token");
		int expiresIn = json.has("expires_in") ? json.get("expires_in").getAsInt() : 14_000;
		List<String> scopes = fallbackScopes;
		if (json.has("scope")) {
			if (json.get("scope").isJsonArray()) {
				List<String> parsed = new ArrayList<>();
				for (JsonElement el : json.getAsJsonArray("scope")) {
					if (el.isJsonPrimitive()) {
						parsed.add(el.getAsString());
					}
				}
				if (!parsed.isEmpty()) {
					scopes = parsed;
				}
			} else if (json.get("scope").isJsonPrimitive()) {
				scopes = TwitchScopes.fromSpaceDelimited(json.get("scope").getAsString());
			}
		}
		t.applyTokenResponse(access, refresh, expiresIn, scopes);
		t.clientId = clientId;
		t.tokenType = text(json, "token_type");
		if (t.tokenType.isEmpty()) {
			t.tokenType = "bearer";
		}
		token.set(t);
	}

	private void cancelPolling() {
		Future<?> f = pollFuture;
		if (f != null) {
			f.cancel(true);
			pollFuture = null;
		}
	}

	private void fail(String message) {
		lastError.set(message == null ? "Unknown error" : message);
		deviceSession.set(null);
		setState(token.get().hasAccessToken() ? TwitchAuthState.CONNECTED : TwitchAuthState.ERROR);
		if (!token.get().hasAccessToken()) {
			setState(TwitchAuthState.ERROR);
		}
		DonutSmpMod.LOGGER.warn("Twitch auth: {}", lastError.get());
	}

	private void setState(TwitchAuthState next) {
		state.set(next);
		try {
			stateListener.accept(next);
		} catch (Exception e) {
			DonutSmpMod.LOGGER.debug("Twitch state listener error: {}", e.toString());
		}
	}

	private static String text(JsonObject json, String key) {
		if (json == null || !json.has(key) || json.get(key).isJsonNull()) {
			return "";
		}
		try {
			return json.get(key).getAsString();
		} catch (Exception e) {
			return "";
		}
	}

	private static String messageFromError(JsonObject json, String fallback) {
		String m = text(json, "message");
		if (!m.isEmpty()) {
			return m;
		}
		m = text(json, "error");
		if (!m.isEmpty()) {
			String desc = text(json, "error_description");
			return desc.isEmpty() ? m : m + ": " + desc;
		}
		return fallback;
	}

	public void shutdown() {
		cancelPolling();
		worker.shutdownNow();
	}
}
