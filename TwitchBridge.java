package com.frantiqo.donutsmp.client.streaming.twitch;

import com.frantiqo.donutsmp.DonutSmpMod;
import com.frantiqo.donutsmp.client.config.ModConfig;
import com.frantiqo.donutsmp.client.config.ModerationConfig;
import com.frantiqo.donutsmp.client.streaming.GiveawayManager;

/**
 * Twitch integration: OAuth, EventSub chat, and chat moderation monitor.
 * Isolated from the financial tracking engine.
 */
public final class TwitchBridge {
	private final ModConfig config;
	private final TwitchAuthService auth = new TwitchAuthService();
	private final ModerationMonitor moderationMonitor = new ModerationMonitor();
	private EventSubChatClient eventSub;
	private GiveawayManager giveaway;

	public TwitchBridge(ModConfig config) {
		this.config = config;
		if (config.moderation != null) {
			moderationMonitor.setEnabled(config.moderation.feedEnabled);
		}
		auth.setPersistCallback(this::persistTokens);
		auth.setStateListener(state -> {
			DonutSmpMod.LOGGER.debug("Twitch auth state -> {}", state);
			if (state == TwitchAuthState.CONNECTED) {
				maybeStartEventSub();
			} else if (state == TwitchAuthState.DISCONNECTED || state == TwitchAuthState.ERROR) {
				stopEventSub();
			}
		});
	}

	public void setGiveawayManager(GiveawayManager giveaway) {
		this.giveaway = giveaway;
	}

	public TwitchAuthService auth() {
		return auth;
	}

	public EventSubChatClient eventSub() {
		return eventSub;
	}

	public ModerationMonitor moderation() {
		return moderationMonitor;
	}

	public void onClientStart() {
		if (config.twitch == null) {
			return;
		}
		TwitchToken stored = config.twitch.toToken();
		if (stored.hasAccessToken()) {
			auth.restore(stored);
		}
	}

	public void onClientStop() {
		stopEventSub();
		persistTokens();
		auth.shutdown();
	}

	public void connect() {
		boolean modScopes = config.moderation == null || config.moderation.requestModerationScopes;
		auth.startDeviceLogin(clientId(), TwitchScopes.forLogin(modScopes));
	}

	public void disconnect() {
		stopEventSub();
		auth.logout(clientId());
		config.twitch.clearTokens();
		config.save();
	}

	public void cancelPending() {
		auth.cancelLogin();
	}

	public boolean isConnected() {
		return auth.isConnected();
	}

	public boolean isChatLive() {
		return eventSub != null && eventSub.isLive();
	}

	public String statusLine() {
		TwitchAuthState state = auth.getState();
		return switch (state) {
			case CONNECTED -> {
				String login = auth.getLoginOrEmpty();
				String base = login.isEmpty() ? "Connected" : "Connected as " + login;
				if (eventSub != null) {
					EventSubConnectionState es = eventSub.getState();
					if (es.isLive()) {
						yield base + " · EventSub live · " + moderationMonitor.statusLine();
					}
					if (es == EventSubConnectionState.ERROR) {
						yield base + " · EventSub error: " + eventSub.getLastError();
					}
					if (es.isBusy()) {
						yield base + " · EventSub " + es.name().toLowerCase();
					}
				}
				yield base;
			}
			case PENDING_DEVICE -> {
				DeviceCodeSession s = auth.getDeviceSession();
				if (s == null) {
					yield "Waiting for Twitch authorization…";
				}
				yield "Enter code " + s.userCode + " at " + s.verificationUri;
			}
			case AUTHENTICATING -> "Authenticating…";
			case ERROR -> "Error: " + auth.getLastError();
			case DISCONNECTED -> "Not connected";
		};
	}

	public void startEventSub() {
		if (!auth.isConnected()) {
			DonutSmpMod.LOGGER.warn("Cannot start EventSub: not authenticated");
			return;
		}
		TwitchToken token = auth.getTokenSnapshot();
		String readerId = token.userId;
		if (readerId == null || readerId.isBlank()) {
			DonutSmpMod.LOGGER.warn("Cannot start EventSub: missing user id (re-validate token)");
			auth.validateNow(clientId());
			return;
		}

		String broadcasterId = readerId;
		String channelLogin = config.twitch.channelLogin == null ? "" : config.twitch.channelLogin.trim();
		if (!channelLogin.isEmpty() && !channelLogin.equalsIgnoreCase(token.login)) {
			workerResolveAndConnect(channelLogin, readerId);
			return;
		}
		connectEventSub(broadcasterId, readerId);
	}

	public void stopEventSub() {
		if (eventSub != null) {
			eventSub.shutdown();
			eventSub = null;
		}
	}

	private void maybeStartEventSub() {
		boolean auto = config.giveaway == null || config.giveaway.autoListenWhenConnected;
		if (auto) {
			startEventSub();
		}
	}

	private void workerResolveAndConnect(String channelLogin, String readerId) {
		Thread t = new Thread(() -> {
			try {
				TwitchApiClient api = new TwitchApiClient(auth, clientId());
				var id = api.resolveUserId(channelLogin);
				if (id.isEmpty()) {
					DonutSmpMod.LOGGER.warn("Could not resolve Twitch login {}", channelLogin);
					connectEventSub(readerId, readerId);
					return;
				}
				connectEventSub(id.get(), readerId);
			} catch (Exception e) {
				DonutSmpMod.LOGGER.warn("Channel resolve failed: {}", e.toString());
				connectEventSub(readerId, readerId);
			}
		}, "donutsmp-eventsub-resolve");
		t.setDaemon(true);
		t.start();
	}

	private synchronized void connectEventSub(String broadcasterUserId, String readerUserId) {
		stopEventSub();
		eventSub = new EventSubChatClient(auth, clientId());
		ModerationConfig mod = config.moderation;
		if (mod != null) {
			eventSub.setModerationSubscriptions(mod.monitorChatControls, mod.monitorBans, mod.monitorModActions);
			moderationMonitor.setEnabled(mod.feedEnabled);
		}
		eventSub.setStateListener(s -> DonutSmpMod.LOGGER.debug("EventSub state -> {}", s));
		eventSub.addListener(msg -> {
			if (giveaway != null) {
				giveaway.onChatMessage(msg);
			}
		});
		eventSub.addModerationListener(moderationMonitor);
		eventSub.connect(broadcasterUserId, readerUserId);
	}

	private String clientId() {
		return config.twitch.clientId == null ? "" : config.twitch.clientId.trim();
	}

	private void persistTokens() {
		if (config.twitch == null) {
			return;
		}
		config.twitch.applyToken(auth.getTokenSnapshot());
		config.save();
	}
}
