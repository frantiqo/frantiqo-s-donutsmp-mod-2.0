package com.frantiqo.donutsmp.client.streaming.twitch;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Minimal blocking HTTP helpers for Twitch OAuth + Helix.
 * All network work must run off the Minecraft render/client tick thread.
 */
public final class TwitchHttp {
	public static final String ID_BASE = "https://id.twitch.tv";
	public static final String HELIX_BASE = "https://api.twitch.tv/helix";
	public static final Gson GSON = new Gson();

	private TwitchHttp() {}

	public record HttpResult(int status, String body) {
		public boolean ok() {
			return status >= 200 && status < 300;
		}

		public JsonObject jsonObject() {
			if (body == null || body.isBlank()) {
				return new JsonObject();
			}
			JsonElement el = JsonParser.parseString(body);
			return el.isJsonObject() ? el.getAsJsonObject() : new JsonObject();
		}
	}

	public static HttpResult postForm(String url, Map<String, String> form) throws IOException {
		String encoded = encodeForm(form);
		HttpURLConnection conn = open(url, "POST");
		conn.setDoOutput(true);
		conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
		byte[] bytes = encoded.getBytes(StandardCharsets.UTF_8);
		conn.setRequestProperty("Content-Length", Integer.toString(bytes.length));
		try (OutputStream os = conn.getOutputStream()) {
			os.write(bytes);
		}
		return read(conn);
	}

	public static HttpResult get(String url, Map<String, String> headers) throws IOException {
		HttpURLConnection conn = open(url, "GET");
		if (headers != null) {
			for (Map.Entry<String, String> e : headers.entrySet()) {
				conn.setRequestProperty(e.getKey(), e.getValue());
			}
		}
		return read(conn);
	}

	public static HttpResult postFormAuth(String url, Map<String, String> form) throws IOException {
		return postForm(url, form);
	}

	public static HttpResult postJson(String url, String jsonBody, Map<String, String> headers) throws IOException {
		HttpURLConnection conn = open(url, "POST");
		conn.setDoOutput(true);
		conn.setRequestProperty("Content-Type", "application/json");
		if (headers != null) {
			for (Map.Entry<String, String> e : headers.entrySet()) {
				conn.setRequestProperty(e.getKey(), e.getValue());
			}
		}
		byte[] bytes = (jsonBody == null ? "" : jsonBody).getBytes(StandardCharsets.UTF_8);
		conn.setRequestProperty("Content-Length", Integer.toString(bytes.length));
		try (OutputStream os = conn.getOutputStream()) {
			os.write(bytes);
		}
		return read(conn);
	}

	private static HttpURLConnection open(String url, String method) throws IOException {
		HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
		conn.setRequestMethod(method);
		conn.setConnectTimeout(12_000);
		conn.setReadTimeout(20_000);
		conn.setInstanceFollowRedirects(true);
		conn.setRequestProperty("Accept", "application/json");
		conn.setRequestProperty("User-Agent", "FrantiqoDonutSMPMod/2.0");
		return conn;
	}

	private static HttpResult read(HttpURLConnection conn) throws IOException {
		int status = conn.getResponseCode();
		InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
		String body = "";
		if (stream != null) {
			body = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}
		conn.disconnect();
		return new HttpResult(status, body);
	}

	private static String encodeForm(Map<String, String> form) {
		StringBuilder sb = new StringBuilder();
		for (Map.Entry<String, String> e : form.entrySet()) {
			if (sb.length() > 0) {
				sb.append('&');
			}
			sb.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8));
			sb.append('=');
			sb.append(URLEncoder.encode(e.getValue() == null ? "" : e.getValue(), StandardCharsets.UTF_8));
		}
		return sb.toString();
	}
}
