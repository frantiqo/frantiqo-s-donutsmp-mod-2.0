package com.frantiqo.donutsmp.client.ui;

import com.frantiqo.donutsmp.client.DonutSmpClient;
import com.frantiqo.donutsmp.client.streaming.twitch.DeviceCodeSession;
import com.frantiqo.donutsmp.client.streaming.twitch.TwitchAuthState;
import com.frantiqo.donutsmp.client.streaming.twitch.TwitchBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.network.chat.Component;

/**
 * Streaming → Twitch settings content.
 * Shows Client ID field, Connect / Disconnect, and live device-code instructions.
 *
 * Note: In 26.3 custom screens use extractRenderState; this panel is structured so a parent
 * MainMenuScreen can own layout and call {@link #tick()} each client tick for status refresh.
 */
public final class TwitchAuthPanel {
	private final TwitchBridge twitch;
	private EditBox clientIdBox;
	private StringWidget statusWidget;
	private StringWidget codeWidget;
	private Button connectButton;
	private Button disconnectButton;
	private Button cancelButton;

	public TwitchAuthPanel(TwitchBridge twitch) {
		this.twitch = twitch;
	}

	/**
	 * Build widgets into a vertical layout. Parent screen should position the layout.
	 */
	public LinearLayout buildLayout(int width) {
		LinearLayout column = LinearLayout.vertical().spacing(6);

		column.addChild(new StringWidget(Component.literal("Twitch API Authentication"), Minecraft.getInstance().font));
		column.addChild(new StringWidget(
			Component.literal("Register a Public app at dev.twitch.tv/console"),
			Minecraft.getInstance().font
		));

		clientIdBox = new EditBox(Minecraft.getInstance().font, 0, 0, Math.min(240, width - 40), 20, Component.literal("Client ID"));
		clientIdBox.setMaxLength(128);
		clientIdBox.setValue(DonutSmpClient.CONFIG.twitch.clientId == null ? "" : DonutSmpClient.CONFIG.twitch.clientId);
		clientIdBox.setHint(Component.literal("Twitch Client ID"));
		column.addChild(clientIdBox);

		statusWidget = new StringWidget(Component.literal(twitch.statusLine()), Minecraft.getInstance().font);
		column.addChild(statusWidget);

		codeWidget = new StringWidget(Component.empty(), Minecraft.getInstance().font);
		column.addChild(codeWidget);

		LinearLayout buttons = LinearLayout.horizontal().spacing(8);
		connectButton = Button.builder(Component.literal("Connect"), b -> onConnect()).width(90).build();
		disconnectButton = Button.builder(Component.literal("Disconnect"), b -> onDisconnect()).width(90).build();
		cancelButton = Button.builder(Component.literal("Cancel"), b -> onCancel()).width(90).build();
		buttons.addChild(connectButton);
		buttons.addChild(disconnectButton);
		buttons.addChild(cancelButton);
		column.addChild(buttons);

		refreshButtons();
		return column;
	}

	public void tick() {
		if (statusWidget != null) {
			statusWidget.setMessage(Component.literal(twitch.statusLine()));
		}
		DeviceCodeSession session = twitch.auth().getDeviceSession();
		if (codeWidget != null) {
			if (session != null && twitch.auth().getState() == TwitchAuthState.PENDING_DEVICE) {
				codeWidget.setMessage(Component.literal(
					"Code: " + session.userCode + "  ·  " + session.secondsRemaining(System.currentTimeMillis()) + "s left"
				));
			} else {
				codeWidget.setMessage(Component.empty());
			}
		}
		refreshButtons();
	}

	private void onConnect() {
		String id = clientIdBox.getValue() == null ? "" : clientIdBox.getValue().trim();
		DonutSmpClient.CONFIG.twitch.clientId = id;
		DonutSmpClient.CONFIG.save();
		twitch.connect();
		refreshButtons();
	}

	private void onDisconnect() {
		twitch.disconnect();
		refreshButtons();
	}

	private void onCancel() {
		twitch.cancelPending();
		refreshButtons();
	}

	private void refreshButtons() {
		TwitchAuthState state = twitch.auth().getState();
		boolean busy = state.isBusy();
		if (connectButton != null) {
			connectButton.active = !busy && !state.isConnected();
		}
		if (disconnectButton != null) {
			disconnectButton.active = state.isConnected() || state == TwitchAuthState.ERROR;
		}
		if (cancelButton != null) {
			cancelButton.active = busy;
		}
		if (clientIdBox != null) {
			clientIdBox.setEditable(!busy);
		}
	}
}
