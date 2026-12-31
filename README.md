# Frantiqo's DonutSMP Mod 2.0

Client-side Fabric mod for DonutSMP: money tracking, protections, HUD, crafting helpers, and streaming utilities.

## Twitch API authentication

Streaming features use **Twitch OAuth Device Code Grant Flow** with a **Public** application (no client secret in the mod).

### One-time setup

1. Open [Twitch Developer Console](https://dev.twitch.tv/console).
2. Register an application:
   - **OAuth Redirect URLs**: `http://localhost:3000` (required by Twitch even for device flow).
   - **Client Type**: **Public**.
3. Copy the **Client ID** into the mod (**Streaming → Twitch** or Settings).

### In-game connect

1. Paste Client ID → **Connect**.
2. The mod requests a device code from `https://id.twitch.tv/oauth2/device`.
3. Your browser opens `https://www.twitch.tv/activate` (or use the shown URL).
4. Enter the on-screen **user code** and authorize.
5. The mod polls `https://id.twitch.tv/oauth2/token` until tokens arrive, then validates with `/oauth2/validate`.

### What is stored

Under `config/donutsmp/config.json`:

- Client ID
- Access token + refresh token
- Expiry, scopes, Twitch user id / login

Public-client refresh tokens are **single-use** and expire after **30 days** of inactivity; the mod always stores the new refresh token after each refresh. Access tokens last ~4 hours.

### Scopes (default)

- `chat:read` — giveaway keyword / chat utilities

Request only what you need; over-scoping can get an app suspended.

### Disconnect

**Disconnect** clears local tokens and calls Twitch `/oauth2/revoke` when possible.

### Security notes

- Never put a **Client Secret** in a distributed client mod.
- Tokens live only on the player's machine.
- Twitch auth is isolated from the financial tracking engine.

## Build

```bash
./gradlew build
```

Requires Java 25, Minecraft 26.3, Fabric Loader 0.19.5, Fabric API `0.165.0+26.3`, Loom `1.17-SNAPSHOT`.

## EventSub chat integration

After OAuth succeeds, the mod opens a WebSocket to Twitch EventSub and subscribes to `channel.chat.message`.

### How it works

1. Connect to `wss://eventsub.wss.twitch.tv/ws`
2. Read `session_welcome` → `session.id`
3. `POST https://api.twitch.tv/helix/eventsub/subscriptions` with:
   - `type`: `channel.chat.message`
   - `condition.broadcaster_user_id` / `condition.user_id`
   - `transport.method`: `websocket`
   - `transport.session_id`: session id from step 2
4. Receive `notification` events; parse chatter login + `message.text`
5. Feed messages into the giveaway keyword tracker
6. Handle `session_keepalive`, `session_reconnect`, and `revocation`

### Scope

Device login requests **`user:read:chat`** (required for EventSub chat over WebSocket with a user access token).

### Giveaway

- Configurable keyword (default `!giveaway`)
- One entry per Twitch login
- Ignored users list
- Random winner selection
- Entries only while the giveaway is active and EventSub is live

### Files

| Class | Role |
|-------|------|
| `EventSubChatClient` | WebSocket + subscription + reconnect |
| `TwitchChatMessage` | Normalized chat event |
| `GiveawayManager` | Keyword entries / winner |
| `TwitchBridge` | Ties auth → EventSub → giveaway |


## Chat moderation monitor

Alongside live chat, EventSub subscribes to moderation-related types (when scopes allow):

| Subscription | Scope | Events |
|--------------|-------|--------|
| `channel.chat.message_delete` | `user:read:chat` | Single message removed |
| `channel.chat.clear` | `user:read:chat` | Whole chat cleared |
| `channel.chat.clear_user_messages` | `user:read:chat` | One user's messages wiped |
| `channel.ban` / `channel.unban` | `channel:moderate` | Ban, timeout, unban |
| `channel.moderate` v2 | `moderator:read:banned_users` (+ related) | Unified mod actions |

`ModerationMonitor` keeps a rolling feed (last 100) with counters for deletes, clears, bans, and timeouts. Toggle via `config.moderation.*`. Login requests moderation scopes when `requestModerationScopes` is true.

