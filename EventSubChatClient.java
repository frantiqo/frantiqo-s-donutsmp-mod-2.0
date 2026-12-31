package com.frantiqo.donutsmp.client.streaming.twitch;

import com.frantiqo.donutsmp.DonutSmpMod;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Twitch EventSub WebSocket client for {@code channel.chat.message}.
 *
 * <p>Flow (installed / local chatbot style):
 * <ol>
 *   <li>Connect to {@code wss://eventsub.wss.twitch.tv/ws}</li>
 *   <li>Receive {@code session_welcome} → session id</li>
 *   <li>POST Helix Create EventSub Subscription with user token,
 *       condition broadcaster_user_id + user_id, transport websocket+session_id</li>
 *   <li>Handle {@code notification} payloads; reconnect on {@code session_reconnect}</li>
 * </ol>
 *
 * <p>Requires scope {@link TwitchScopes#USER_READ_CHAT}. Runs entirely off the Minecraft
 * client thread. Does not interact with the financial tracking engine.
 */
public final class EventSubChatClient implements WebSocket.Listener {
	public static final String WS_URL = "wss://eventsub.wss.twitch.tv/ws";
	public static final String SUBSCRIPTIONS_URL = TwitchHttp.HELIX_BASE + "/eventsub/subscriptions";

	private final TwitchAuthService auth;
	private final String clientId;
	private final ExecutorService worker;
	private final ScheduledExecutorService scheduler;
	private final HttpClient httpClient;

	private final List<TwitchChatListener> listeners = new CopyOnWriteArrayList<>();
	private final List<ModerationEventListener> moderationListeners = new CopyOnWriteArrayList<>();
	private volatile boolean monitorChatControls = true;
	private volatile boolean monitorBans = true;
	private volatile boolean monitorModActions = true;
	private final AtomicReference<EventSubConnectionState> state =
		new AtomicReference<>(EventSubConnectionState.DISCONNECTED);
	private final AtomicReference<String> lastError = new AtomicReference<>("");
	private final AtomicReference<String> sessionId = new AtomicReference<>("");
	private final AtomicReference<String> subscriptionId = new AtomicReference<>("");
	private final AtomicReference<WebSocket> socket = new AtomicReference<>();
	private final AtomicBoolean intentionalClose = new AtomicBoolean(false);
	private final AtomicLong lastMessageAt = new AtomicLong(0L);
	private final StringBuilder textBuffer = new StringBuilder();

	private volatile String broadcasterUserId = "";
	private volatile String readerUserId = "";
	private volatile int keepaliveTimeoutSeconds = 10;
	private volatile Consumer<EventSubConnectionState> stateListener = s -> {};
	private ScheduledFuture<?> keepaliveWatch;
	private ScheduledFuture<?> reconnectTask;

	public EventSubChatClient(TwitchAuthService auth, String clientId) {
		this.auth = Objects.requireNonNull(auth);
		this.clientId = Objects.requireNonNull(clientId);
		this.worker = Executors.newSingleThreadExecutor(r -> {
			Thread t = new Thread(r, "donutsmp-eventsub-ws");
			t.setDaemon(true);
			return t;
		});
		this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "donutsmp-eventsub-sched");
			t.setDaemon(true);
			return t;
		});
		this.httpClient = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(12))
			.executor(worker)
			.build();
	}

	public void setStateListener(Consumer<EventSubConnectionState> listener) {
		this.stateListener = listener != null ? listener : s -> {};
	}

	public void addListener(TwitchChatListener listener) {
		if (listener != null) {
			listeners.add(listener);
		}
	}

	public void removeListener(TwitchChatListener listener) {
		listeners.remove(listener);
	}

	public void addModerationListener(ModerationEventListener listener) {
		if (listener != null) {
			moderationListeners.add(listener);
		}
	}

	public void removeModerationListener(ModerationEventListener listener) {
		moderationListeners.remove(listener);
	}

	public void setModerationSubscriptions(boolean chatControls, boolean bans, boolean modActions) {
		this.monitorChatControls = chatControls;
		this.monitorBans = bans;
		this.monitorModActions = modActions;
	}

	public EventSubConnectionState getState() {
		return state.get();
	}

	public String getLastError() {
		return lastError.get();
	}

	public String getSessionId() {
		return sessionId.get();
	}

	public boolean isLive() {
		return state.get().isLive();
	}

	/**
	 * Connect and subscribe to chat for {@code broadcasterUserId}, reading as {@code readerUserId}
	 * (usually the same authorized user for a streamer watching their own chat).
	 */
	public void connect(String broadcasterUserId, String readerUserId) {
		Objects.requireNonNull(broadcasterUserId, "broadcasterUserId");
		Objects.requireNonNull(readerUserId, "readerUserId");
		if (broadcasterUserId.isBlank() || readerUserId.isBlank()) {
			fail("Broadcaster and reader user ids are required");
			return;
		}
		this.broadcasterUserId = broadcasterUserId.trim();
		this.readerUserId = readerUserId.trim();
		intentionalClose.set(false);
		worker.execute(() -> openSocket(WS_URL, false));
	}

	public void disconnect() {
		intentionalClose.set(true);
		cancelKeepaliveWatch();
		cancelReconnect();
		WebSocket ws = socket.getAndSet(null);
		if (ws != null) {
			try {
				ws.sendClose(WebSocket.NORMAL_CLOSURE, "client disconnect").join();
			} catch (Exception ignored) {
			}
		}
		sessionId.set("");
		subscriptionId.set("");
		setState(EventSubConnectionState.DISCONNECTED);
		lastError.set("");
	}

	public void shutdown() {
		disconnect();
		scheduler.shutdownNow();
		worker.shutdownNow();
	}

	private void openSocket(String url, boolean isReconnect) {
		cancelKeepaliveWatch();
		setState(isReconnect ? EventSubConnectionState.RECONNECTING : EventSubConnectionState.CONNECTING);
		lastError.set("");
		try {
			WebSocket old = socket.getAndSet(null);
			if (old != null) {
				try {
					old.sendClose(WebSocket.NORMAL_CLOSURE, "reconnect").join();
				} catch (Exception ignored) {
				}
			}
			setState(EventSubConnectionState.HANDSHAKING);
			httpClient.newWebSocketBuilder()
				.connectTimeout(Duration.ofSeconds(15))
				.buildAsync(URI.create(url), this)
				.whenComplete((ws, err) -> {
					if (err != null) {
						DonutSmpMod.LOGGER.warn("EventSub WebSocket connect failed: {}", err.toString());
						fail(err.getMessage() == null ? "WebSocket connect failed" : err.getMessage());
						scheduleReconnect(5);
						return;
					}
					socket.set(ws);
					lastMessageAt.set(System.currentTimeMillis());
					DonutSmpMod.LOGGER.info("EventSub WebSocket connected");
				});
		} catch (Exception e) {
			fail(e.getMessage() == null ? "Failed to open EventSub socket" : e.getMessage());
			scheduleReconnect(5);
		}
	}

	// --- WebSocket.Listener ---

	@Override
	public void onOpen(WebSocket webSocket) {
		socket.set(webSocket);
		webSocket.request(1);
	}

	@Override
	public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
		textBuffer.append(data);
		if (last) {
			String payload = textBuffer.toString();
			textBuffer.setLength(0);
			lastMessageAt.set(System.currentTimeMillis());
			try {
				handleRawMessage(payload);
			} catch (Exception e) {
				DonutSmpMod.LOGGER.warn("EventSub message handling error: {}", e.toString());
			}
		}
		webSocket.request(1);
		return null;
	}

	@Override
	public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
		webSocket.request(1);
		return null;
	}

	@Override
	public CompletionStage<?> onPing(WebSocket webSocket, ByteBuffer message) {
		lastMessageAt.set(System.currentTimeMillis());
		webSocket.sendPong(message);
		webSocket.request(1);
		return null;
	}

	@Override
	public CompletionStage<?> onPong(WebSocket webSocket, ByteBuffer message) {
		lastMessageAt.set(System.currentTimeMillis());
		webSocket.request(1);
		return null;
	}

	@Override
	public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
		DonutSmpMod.LOGGER.info("EventSub WebSocket closed: {} {}", statusCode, reason);
		socket.compareAndSet(webSocket, null);
		cancelKeepaliveWatch();
		if (!intentionalClose.get()) {
			setState(EventSubConnectionState.DISCONNECTED);
			scheduleReconnect(3);
		} else {
			setState(EventSubConnectionState.DISCONNECTED);
		}
		return null;
	}

	@Override
	public void onError(WebSocket webSocket, Throwable error) {
		DonutSmpMod.LOGGER.warn("EventSub WebSocket error: {}", error.toString());
		if (!intentionalClose.get()) {
			fail(error.getMessage() == null ? "WebSocket error" : error.getMessage());
			scheduleReconnect(5);
		}
	}

	private void handleRawMessage(String raw) {
		if (raw == null || raw.isBlank()) {
			return;
		}
		JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
		JsonObject metadata = root.has("metadata") && root.get("metadata").isJsonObject()
			? root.getAsJsonObject("metadata") : new JsonObject();
		String messageType = text(metadata, "message_type");
		JsonObject payload = root.has("payload") && root.get("payload").isJsonObject()
			? root.getAsJsonObject("payload") : new JsonObject();

		switch (messageType) {
			case "session_welcome" -> onSessionWelcome(payload);
			case "session_keepalive" -> { /* timer reset via lastMessageAt */ }
			case "notification" -> onNotification(metadata, payload);
			case "session_reconnect" -> onSessionReconnect(payload);
			case "revocation" -> onRevocation(payload);
			default -> DonutSmpMod.LOGGER.debug("EventSub unhandled message_type={}", messageType);
		}
	}

	private void onSessionWelcome(JsonObject payload) {
		JsonObject session = payload.has("session") && payload.get("session").isJsonObject()
			? payload.getAsJsonObject("session") : new JsonObject();
		String id = text(session, "id");
		if (id.isEmpty()) {
			fail("session_welcome missing session id");
			return;
		}
		sessionId.set(id);
		if (session.has("keepalive_timeout_seconds")) {
			keepaliveTimeoutSeconds = Math.max(5, session.get("keepalive_timeout_seconds").getAsInt());
		}
		startKeepaliveWatch();
		setState(EventSubConnectionState.SUBSCRIBING);
		worker.execute(this::createChatSubscription);
	}

	private void createChatSubscription() {
		try {
			String access = auth.ensureValidAccessToken(clientId);
			String sid = sessionId.get();
			if (sid.isEmpty()) {
				fail("No EventSub session id");
				return;
			}

			TwitchToken token = auth.getTokenSnapshot();
			List<String> granted = token.scopes == null ? List.of() : token.scopes;

			List<SubSpec> specs = new ArrayList<>();
			// Always: live chat
			specs.add(SubSpec.chatPair("channel.chat.message", "1"));

			if (monitorChatControls) {
				specs.add(SubSpec.chatPair("channel.chat.message_delete", "1"));
				specs.add(SubSpec.chatPair("channel.chat.clear", "1"));
				specs.add(SubSpec.chatPair("channel.chat.clear_user_messages", "1"));
			}

			boolean isBroadcaster = broadcasterUserId != null && broadcasterUserId.equals(readerUserId);
			if (monitorBans && (TwitchScopes.hasScope(granted, TwitchScopes.CHANNEL_MODERATE) || isBroadcaster)) {
				// channel.ban / unban: condition is broadcaster only
				specs.add(SubSpec.broadcasterOnly("channel.ban", "1"));
				specs.add(SubSpec.broadcasterOnly("channel.unban", "1"));
			}

			if (monitorModActions && TwitchScopes.hasScope(granted, TwitchScopes.MODERATOR_READ_BANNED_USERS)) {
				// channel.moderate v2 uses broadcaster + moderator user ids
				specs.add(SubSpec.moderatorPair("channel.moderate", "2"));
			}

			int ok = 0;
			int failCount = 0;
			String lastFail = "";
			for (SubSpec spec : specs) {
				TwitchHttp.HttpResult res = createSubscription(access, sid, spec);
				if (res.status() == 202 || res.status() == 200 || res.ok()) {
					ok++;
					JsonObject json = res.jsonObject();
					if (json.has("data") && json.get("data").isJsonArray()) {
						JsonArray data = json.getAsJsonArray("data");
						if (!data.isEmpty() && data.get(0).isJsonObject()) {
							String subId = text(data.get(0).getAsJsonObject(), "id");
							if (!subId.isEmpty() && subscriptionId.get().isEmpty()) {
								subscriptionId.set(subId);
							}
						}
					}
					DonutSmpMod.LOGGER.info("EventSub subscribed: {} v{}", spec.type, spec.version);
				} else {
					failCount++;
					lastFail = messageFromError(res.jsonObject(), "Subscribe failed (" + res.status() + ") for " + spec.type);
					DonutSmpMod.LOGGER.warn("EventSub subscribe {}: {}", spec.type, lastFail);
					if (res.status() == 401) {
						fail(lastFail);
						intentionalClose.set(true);
						disconnect();
						return;
					}
				}
			}

			if (ok == 0) {
				fail(lastFail.isEmpty() ? "No EventSub subscriptions created" : lastFail);
				scheduleReconnect(8);
				return;
			}

			setState(EventSubConnectionState.CONNECTED);
			lastError.set(failCount > 0 ? (ok + " ok, " + failCount + " failed: " + lastFail) : "");
			DonutSmpMod.LOGGER.info(
				"EventSub ready ({} subscriptions, broadcaster={}, reader={})",
				ok, broadcasterUserId, readerUserId
			);
		} catch (IOException e) {
			fail(e.getMessage() == null ? "Subscribe IO error" : e.getMessage());
			scheduleReconnect(8);
		}
	}

	private TwitchHttp.HttpResult createSubscription(String access, String sessionId, SubSpec spec) throws IOException {
		JsonObject body = new JsonObject();
		body.addProperty("type", spec.type);
		body.addProperty("version", spec.version);
		JsonObject condition = new JsonObject();
		condition.addProperty("broadcaster_user_id", broadcasterUserId);
		if (spec.includeUserId) {
			condition.addProperty("user_id", readerUserId);
		}
		if (spec.includeModeratorId) {
			condition.addProperty("moderator_user_id", readerUserId);
		}
		body.add("condition", condition);
		JsonObject transport = new JsonObject();
		transport.addProperty("method", "websocket");
		transport.addProperty("session_id", sessionId);
		body.add("transport", transport);

		return TwitchHttp.postJson(
			SUBSCRIPTIONS_URL,
			body.toString(),
			java.util.Map.of(
				"Authorization", "Bearer " + access,
				"Client-Id", clientId,
				"Content-Type", "application/json"
			)
		);
	}

	private record SubSpec(String type, String version, boolean includeUserId, boolean includeModeratorId) {
		static SubSpec chatPair(String type, String version) {
			return new SubSpec(type, version, true, false);
		}
		static SubSpec broadcasterOnly(String type, String version) {
			return new SubSpec(type, version, false, false);
		}
		static SubSpec moderatorPair(String type, String version) {
			return new SubSpec(type, version, false, true);
		}
	}

	private void onNotification(JsonObject metadata, JsonObject payload) {
		String subType = text(metadata, "subscription_type");
		JsonObject event = payload.has("event") && payload.get("event").isJsonObject()
			? payload.getAsJsonObject("event") : new JsonObject();

		if ("channel.chat.message".equals(subType)) {
			TwitchChatMessage message = parseChatEvent(event);
			if (message == null) {
				return;
			}
			for (TwitchChatListener listener : listeners) {
				try {
					listener.onChatMessage(message);
				} catch (Exception e) {
					DonutSmpMod.LOGGER.warn("Chat listener error: {}", e.toString());
				}
			}
			return;
		}

		ModerationEvent mod = parseModerationEvent(subType, event);
		if (mod == null) {
			return;
		}
		for (ModerationEventListener listener : moderationListeners) {
			try {
				listener.onModerationEvent(mod);
			} catch (Exception e) {
				DonutSmpMod.LOGGER.warn("Moderation listener error: {}", e.toString());
			}
		}
	}

	private ModerationEvent parseModerationEvent(String subType, JsonObject event) {
		String bLogin = text(event, "broadcaster_user_login");
		String bId = text(event, "broadcaster_user_id");

		return switch (subType) {
			case "channel.chat.message_delete" -> new ModerationEvent(
				ModerationEventType.MESSAGE_DELETE,
				bLogin, bId,
				"", "",
				text(event, "target_user_login"), text(event, "target_user_id"),
				text(event, "message_id"),
				"", 0, subType
			);
			case "channel.chat.clear" -> new ModerationEvent(
				ModerationEventType.CHAT_CLEAR,
				bLogin, bId,
				"", "",
				"", "",
				"", "", 0, subType
			);
			case "channel.chat.clear_user_messages" -> new ModerationEvent(
				ModerationEventType.USER_MESSAGES_CLEAR,
				bLogin, bId,
				"", "",
				text(event, "target_user_login"), text(event, "target_user_id"),
				"", "", 0, subType
			);
			case "channel.ban" -> {
				boolean permanent = true;
				int duration = 0;
				if (event.has("is_permanent") && event.get("is_permanent").isJsonPrimitive()) {
					permanent = event.get("is_permanent").getAsBoolean();
				}
				if (event.has("ends_at") && !event.get("ends_at").isJsonNull() && !permanent) {
					// ends_at is ISO time; duration optional via reason only — try seconds if present
					duration = 0;
				}
				if (event.has("duration") && event.get("duration").isJsonPrimitive()) {
					try {
						duration = event.get("duration").getAsInt();
						permanent = duration <= 0;
					} catch (Exception ignored) {
					}
				}
				String reason = text(event, "reason");
				ModerationEventType t = permanent && duration <= 0 ? ModerationEventType.BAN : ModerationEventType.TIMEOUT;
				if (!permanent && duration > 0) {
					t = ModerationEventType.TIMEOUT;
				}
				yield new ModerationEvent(
					t, bLogin, bId,
					text(event, "moderator_user_login"), text(event, "moderator_user_id"),
					text(event, "user_login"), text(event, "user_id"),
					"", reason, duration, subType
				);
			}
			case "channel.unban" -> new ModerationEvent(
				ModerationEventType.UNBAN,
				bLogin, bId,
				text(event, "moderator_user_login"), text(event, "moderator_user_id"),
				text(event, "user_login"), text(event, "user_id"),
				"", "", 0, subType
			);
			case "channel.moderate" -> {
				String action = text(event, "action");
				ModerationEventType t = ModerationEventType.MOD_ACTION;
				int duration = 0;
				String targetLogin = "";
				String targetId = "";
				String msgId = "";
				String detail = action;
				if ("ban".equals(action) || "shared_chat_ban".equals(action)) {
					t = ModerationEventType.BAN;
				} else if ("timeout".equals(action) || "shared_chat_timeout".equals(action)) {
					t = ModerationEventType.TIMEOUT;
					if (event.has("timeout") && event.get("timeout").isJsonObject()) {
						JsonObject to = event.getAsJsonObject("timeout");
						targetLogin = text(to, "user_login");
						targetId = text(to, "user_id");
						if (to.has("expire_time")) {
							// leave duration 0; detail has action
						}
					}
				} else if ("unban".equals(action) || "untimeout".equals(action)) {
					t = ModerationEventType.UNBAN;
				} else if ("delete".equals(action) || "shared_chat_delete".equals(action)) {
					t = ModerationEventType.MESSAGE_DELETE;
					if (event.has("delete") && event.get("delete").isJsonObject()) {
						JsonObject del = event.getAsJsonObject("delete");
						targetLogin = text(del, "user_login");
						targetId = text(del, "user_id");
						msgId = text(del, "message_id");
					}
				} else if ("clear".equals(action)) {
					t = ModerationEventType.CHAT_CLEAR;
				}
				if (targetLogin.isEmpty() && event.has("ban") && event.get("ban").isJsonObject()) {
					JsonObject ban = event.getAsJsonObject("ban");
					targetLogin = text(ban, "user_login");
					targetId = text(ban, "user_id");
					detail = text(ban, "reason").isEmpty() ? detail : text(ban, "reason");
				}
				if (targetLogin.isEmpty() && event.has("timeout") && event.get("timeout").isJsonObject()) {
					JsonObject to = event.getAsJsonObject("timeout");
					targetLogin = text(to, "user_login");
					targetId = text(to, "user_id");
				}
				yield new ModerationEvent(
					t, bLogin, bId,
					text(event, "moderator_user_login"), text(event, "moderator_user_id"),
					targetLogin, targetId,
					msgId, detail, duration, subType
				);
			}
			default -> null;
		};
	}


	private void onSessionReconnect(JsonObject payload) {
		JsonObject session = payload.has("session") && payload.get("session").isJsonObject()
			? payload.getAsJsonObject("session") : new JsonObject();
		String reconnectUrl = text(session, "reconnect_url");
		if (reconnectUrl.isEmpty()) {
			scheduleReconnect(2);
			return;
		}
		DonutSmpMod.LOGGER.info("EventSub reconnect requested");
		setState(EventSubConnectionState.RECONNECTING);
		worker.execute(() -> openSocket(reconnectUrl, true));
	}

	private void onRevocation(JsonObject payload) {
		JsonObject subscription = payload.has("subscription") && payload.get("subscription").isJsonObject()
			? payload.getAsJsonObject("subscription") : new JsonObject();
		String status = text(subscription, "status");
		DonutSmpMod.LOGGER.warn("EventSub subscription revoked: {}", status);
		fail("Subscription revoked: " + (status.isEmpty() ? "unknown" : status));
		intentionalClose.set(true);
		disconnect();
	}

	private TwitchChatMessage parseChatEvent(JsonObject event) {
		String messageId = text(event, "message_id");
		String bId = text(event, "broadcaster_user_id");
		String bLogin = text(event, "broadcaster_user_login");
		String cId = text(event, "chatter_user_id");
		String cLogin = text(event, "chatter_user_login");
		String cName = text(event, "chatter_user_name");
		String text = "";
		if (event.has("message") && event.get("message").isJsonObject()) {
			text = text(event.getAsJsonObject("message"), "text");
		}
		if (text.isEmpty() && cLogin.isEmpty()) {
			return null;
		}
		return new TwitchChatMessage(messageId, bId, bLogin, cId, cLogin, cName, text);
	}

	private void startKeepaliveWatch() {
		cancelKeepaliveWatch();
		int timeout = keepaliveTimeoutSeconds;
		keepaliveWatch = scheduler.scheduleAtFixedRate(() -> {
			long silence = System.currentTimeMillis() - lastMessageAt.get();
			// Twitch keepalive timeout + small grace
			if (silence > (timeout + 5L) * 1000L && !intentionalClose.get()) {
				DonutSmpMod.LOGGER.warn("EventSub keepalive timeout ({}s silence)", silence / 1000);
				scheduleReconnect(1);
			}
		}, timeout, Math.max(3, timeout / 2), TimeUnit.SECONDS);
	}

	private void cancelKeepaliveWatch() {
		ScheduledFuture<?> f = keepaliveWatch;
		if (f != null) {
			f.cancel(false);
			keepaliveWatch = null;
		}
	}

	private void scheduleReconnect(int delaySeconds) {
		if (intentionalClose.get()) {
			return;
		}
		cancelReconnect();
		setState(EventSubConnectionState.RECONNECTING);
		reconnectTask = scheduler.schedule(() -> {
			if (!intentionalClose.get()) {
				worker.execute(() -> openSocket(WS_URL, true));
			}
		}, Math.max(1, delaySeconds), TimeUnit.SECONDS);
	}

	private void cancelReconnect() {
		ScheduledFuture<?> f = reconnectTask;
		if (f != null) {
			f.cancel(false);
			reconnectTask = null;
		}
	}

	private void fail(String message) {
		lastError.set(message == null ? "Unknown error" : message);
		setState(EventSubConnectionState.ERROR);
		DonutSmpMod.LOGGER.warn("EventSub: {}", lastError.get());
	}

	private void setState(EventSubConnectionState next) {
		state.set(next);
		try {
			stateListener.accept(next);
		} catch (Exception e) {
			DonutSmpMod.LOGGER.debug("EventSub state listener error: {}", e.toString());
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
		if (json.has("error") && json.get("error").isJsonPrimitive()) {
			return json.get("error").getAsString();
		}
		return fallback;
	}
}
