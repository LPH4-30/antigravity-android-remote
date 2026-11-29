# Antigravity Android Remote Control — Bridge Protocol v1

This document defines the exact REST and WebSocket protocol between the **Desktop Companion Bridge** (`d:\反重力手机端\bridge`) and the **Android Client** (`d:\反重力手机端\android`).

---

## 1. Transport & Defaults

- **Default Port**: `38472` (configurable via `BRIDGE_PORT`)
- **Bind Address**: `0.0.0.0` (LAN accessible; configurable via `BRIDGE_HOST`)
- **REST Base URL**: `http://<lan-ip>:38472/api`
- **WebSocket URL**: `ws://<lan-ip>:38472/ws?token=<bearerToken>&lastEventId=<optionalInt>`
- **Content-Type**: `application/json; charset=utf-8`
- **Protocol Version**: `1.0`

---

## 2. Authentication & Security

### Public Endpoints
Only the following endpoints are accessible without a Bearer token:
1. `GET /api/health`
2. `POST /api/pair`

### Protected Endpoints
- All other `/api/*` endpoints MUST include:
  ```http
  Authorization: Bearer <token>
  ```
- WebSocket `/ws` MUST authenticate via query parameter `?token=<token>` or header `Authorization: Bearer <token>`.
- Missing, malformed, revoked, or unknown tokens MUST return HTTP `401 Unauthorized`:
  ```json
  {
    "error": {
      "code": "UNAUTHORIZED",
      "message": "Valid Bearer token required"
    }
  }
  ```

### Standard Error Envelope
All non-2xx REST responses return:
```json
{
  "error": {
    "code": "ERROR_CODE",
    "message": "Human-readable description",
    "requiresConfirmation": false
  }
}
```
Common error codes:
- `UNAUTHORIZED` (`401`)
- `INVALID_PAIRING_CODE` (`401`)
- `RATE_LIMITED` (`429`) — too many failed `POST /api/pair` attempts from the same client IP (max 5 failed attempts per 5 minutes)
- `FORBIDDEN` (`403`) — e.g. attempting to mutate a read-only desktop session or path traversal outside registered workspaces
- `NOT_FOUND` (`404`)
- `BAD_REQUEST` (`400`)
- `PAYLOAD_TOO_LARGE` (`413`) — uploaded file exceeds 25 MB decoded limit or request body exceeds route limit
- `CONFIRMATION_REQUIRED` (`409` or `400`) — destructive or high-risk action missing `confirmed: true`
- `SESSION_BUSY` (`409`) — session already has an active run
- `INTERNAL_ERROR` (`500`)

### Pairing Security & Dual-Endpoint Pairing URI
- One-time 6-digit pairing codes expire automatically after **15 minutes** (and can be rotated anytime from the desktop console via `[r] + Enter`).
- `POST /api/pair` enforces per-IP rate limiting (identifying clients via `CF-Connecting-IP`, `X-Forwarded-For`, or socket address): after **5 failed attempts within 5 minutes**, subsequent requests return `429 RATE_LIMITED`.
- Pairing URI format (with optional `remote` HTTPS URL when Cloudflare Tunnel is active):
  ```text
  antigravity-remote://pair?host=<lan-ip>&port=38472&remote=<encodedHttpsUrl>&code=<6-digit-code>
  ```
  When no remote tunnel is active, `remote` is omitted:
  ```text
  antigravity-remote://pair?host=<lan-ip>&port=38472&code=<6-digit-code>
  ```

### High-Risk Confirmation Guard
Destructive or disruptive actions require explicit confirmation (`"confirmed": true` in JSON body; for `DELETE`, query `?confirmed=true` or header `X-Confirmed: true` is also accepted as fallback):
- `POST /api/auth/revoke`
- `DELETE /api/sessions/:id`
- `POST /api/sessions/:id/cancel` (when session is actively running)

If confirmation is missing, the server MUST reject with HTTP `409` and `error.code = "CONFIRMATION_REQUIRED"` and `error.requiresConfirmation = true`.

---

## 3. REST Endpoints

### 3.1 Health & Pairing

#### `GET /api/health` (Public)
Minimal liveness and engine readiness probe. Must NOT leak `publicUrl` or tunnel details.

Response `200 OK`:
```json
{
  "ok": true,
  "service": "antigravity-bridge",
  "version": "1.0.0",
  "protocolVersion": "1.0",
  "uptimeSec": 42,
  "pairingRequired": true,
  "engine": {
    "driver": "agy-cli",
    "ready": true,
    "message": "Antigravity CLI ready"
  }
}
```

#### `POST /api/pair` (Public)
Exchanges the one-time 6-digit pairing code printed on the desktop bridge console for a persistent device Bearer token.

Request body:
```json
{
  "code": "482913",
  "deviceName": "Pixel 9 Pro"
}
```

Response `200 OK`:
```json
{
  "token": "agb_64hexchars...",
  "deviceId": "dev_8f3a1c2d",
  "serverInfo": {
    "name": "DESKTOP-WORKSTATION",
    "hostname": "DESKTOP-WORKSTATION",
    "version": "1.0.0",
    "protocolVersion": "1.0",
    "port": 38472,
    "lanUrl": "http://192.168.0.54:38472",
    "remoteUrl": "https://example-tunnel.trycloudflare.com",
    "engine": {
      "driver": "agy-cli",
      "ready": true
    }
  }
}
```
Field notes:
- `serverInfo.lanUrl`: primary LAN HTTP base URL (`http://<lan-ip>:<port>`).
- `serverInfo.remoteUrl`: active Cloudflare Tunnel HTTPS base URL, or `null` when tunnel is disabled or not yet connected.

Errors:
- `400 BAD_REQUEST` if `code` is missing or not 6 digits.
- `401 INVALID_PAIRING_CODE` if code does not match or has already been consumed/expired (codes expire after 15 minutes).
- `429 RATE_LIMITED` if the client IP has reached 5 failed pairing attempts within the last 5 minutes.

Note: Once paired, the one-time code is invalidated and rotated so it cannot be replayed.

#### Pairing URI Format (for QR / Paste)
The desktop bridge prints an ASCII QR code and copyable pairing URI:
```text
antigravity-remote://pair?host=<lan-ip>&port=38472&code=<6-digit-code>
```
When Cloudflare Tunnel is active, the optional `remote` query parameter carries the URL-encoded public HTTPS endpoint:
```text
antigravity-remote://pair?host=<lan-ip>&port=38472&remote=<encodedHttpsUrl>&code=<6-digit-code>
```
Example:
```text
antigravity-remote://pair?host=192.168.0.54&port=38472&remote=https%3A%2F%2Fexample-tunnel.trycloudflare.com&code=482913
```

#### `GET /api/server/info` (Protected)
Returns the bridge's current LAN URL, active remote HTTPS URL (if any), and Cloudflare Tunnel runtime status.

Response `200 OK`:
```json
{
  "lanUrl": "http://192.168.0.54:38472",
  "remoteUrl": "https://example-tunnel.trycloudflare.com",
  "tunnel": {
    "enabled": true,
    "mode": "quick",
    "status": "connected",
    "publicUrl": "https://example-tunnel.trycloudflare.com"
  }
}
```
Field notes:
- `tunnel.mode`: `"none"` | `"quick"` | `"named"`.
- `tunnel.status`: `"disabled"` | `"starting"` | `"connected"` | `"reconnecting"` | `"error"`.
- `remoteUrl` and `tunnel.publicUrl` are `null` when no public URL is active.

#### `POST /api/auth/revoke` (Protected, High-Risk)
Revokes the current device token (or a specific `deviceId`).

Request body:
```json
{
  "confirmed": true,
  "deviceId": "dev_8f3a1c2d"
}
```
- `deviceId` is optional; if omitted, revokes the caller's own token.
- Missing `confirmed: true` returns `409 CONFIRMATION_REQUIRED`.

Response `200 OK`:
```json
{
  "ok": true,
  "revokedDeviceId": "dev_8f3a1c2d"
}
```

---

### 3.2 Workspaces & Models

#### `GET /api/workspaces` (Protected)
Lists configured and automatically discovered local Antigravity Desktop project directories with git status summary.

Response `200 OK`:
```json
{
  "workspaces": [
    {
      "id": "ws_1a2b3c4d",
      "name": "反重力手机端",
      "path": "d:\\反重力手机端",
      "projectId": "9e924c8c-227a-4a57-8f7c-f9d2c05c3f09",
      "isGitRepo": true,
      "branch": "main",
      "dirtyCount": 3,
      "lastModified": "2026-11-27T16:30:00.000Z"
    }
  ],
  "parentRoots": [
    "d:\\"
  ]
}
```

#### `POST /api/workspaces` (Protected)
Creates (or registers if already existing) a new project folder inside an allowed parent root and persists it to the bridge custom workspace list.

Request:
```json
{
  "parentPath": "d:\\",
  "name": "my-new-project"
}
```

Response `201 Created`:
```json
{
  "workspace": {
    "id": "ws_9f8e7d6c",
    "name": "my-new-project",
    "path": "d:\\my-new-project",
    "projectId": null,
    "isGitRepo": false,
    "branch": null,
    "dirtyCount": 0,
    "lastModified": "2026-11-29T11:30:00.000Z"
  },
  "alreadyExisted": false,
  "workspaces": [],
  "parentRoots": ["d:\\"]
}
```

#### `GET /api/models` (Protected)
Lists available models supported by the active Antigravity engine driver, ordered with flagship / most-used Antigravity 4.x and Claude 5.5 models first, and automatically merges any additional model IDs discovered in local Antigravity transcripts (excluding internal `-tiered-` duplicates).

Response `200 OK`:
```json
{
  "driver": "python-sdk",
  "defaultModel": "gemini-4-neon-medium",
  "models": [
    {
      "id": "gemini-4-neon-xhigh",
      "name": "Gemini 4 Neon (XHigh)",
      "label": "Gemini 4 Neon (XHigh)",
      "provider": "google",
      "description": "旗舰深度推理与复杂任务",
      "capabilities": ["streaming", "thinking", "tools"]
    },
    {
      "id": "gemini-4-neon-medium",
      "name": "Gemini 4 Neon (Medium)",
      "label": "Gemini 4 Neon (Medium)",
      "provider": "google",
      "description": "日常主力 · 速度与质量均衡",
      "capabilities": ["streaming", "thinking", "tools"]
    },
    {
      "id": "claude-opus-5-5-high",
      "name": "Claude Opus 5.5 (High)",
      "label": "Claude Opus 5.5 (High)",
      "provider": "anthropic",
      "description": "复杂架构与长程任务",
      "capabilities": ["streaming", "thinking", "tools"]
    },
    {
      "id": "gpt-oss-120b-medium",
      "name": "GPT-OSS 120B (Medium)",
      "label": "GPT-OSS 120B (Medium)",
      "provider": "openai",
      "description": "开源大模型",
      "capabilities": ["streaming", "thinking", "tools"]
    }
  ]
}
```
Field notes:
- `name` and `label` carry the same human-readable display string for client compatibility.
- Additional model IDs discovered from local transcripts are appended with `description: "本地对话记录自动发现"`.

---

### 3.3 Sessions (ChatGPT-like Conversation Management)

#### Data Types

**`SessionUsage`** (optional; `null` when no token telemetry is recorded):
```json
{
  "inputTokens": 12450,
  "cacheReadTokens": 98200,
  "outputTokens": 3120,
  "totalTokens": 113770,
  "cacheHitRate": 0.8875
}
```
- `totalTokens`: `inputTokens + cacheReadTokens + outputTokens`
- `cacheHitRate`: `cacheReadTokens / (inputTokens + cacheReadTokens)` in `[0, 1]` (`0` when denominator is `0`)

**`SessionSummary`**:
```json
{
  "id": "sess_01j9xyz",
  "title": "Fix Android WebSocket reconnect",
  "source": "bridge",
  "readOnly": false,
  "workspacePath": "d:\\反重力手机端",
  "projectId": "9e924c8c-227a-4a57-8f7c-f9d2c05c3f09",
  "projectName": "反重力手机端",
  "model": "gemini-4-neon-medium",
  "executionPolicy": "request_review",
  "pendingApprovalCount": 0,
  "runState": "idle",
  "createdAt": "2026-11-27T16:00:00.000Z",
  "updatedAt": "2026-11-27T16:35:00.000Z",
  "messageCount": 4,
  "lastMessagePreview": "Updated exponential backoff in WsClient.kt...",
  "usage": {
    "inputTokens": 12450,
    "cacheReadTokens": 98200,
    "outputTokens": 3120,
    "totalTokens": 113770,
    "cacheHitRate": 0.8875
  }
}
```
- `source`: `"bridge"` (interactive, managed by bridge) | `"desktop"` (read-only session parsed from `C:\Users\Administrator\.gemini\antigravity\brain\*\.system_generated\logs\transcript.jsonl`)
- `projectId`: nullable Antigravity Desktop project UUID inferred from `ConversationService/ListConversations` / `ANTIGRAVITY_PROJECT_ID`
- `projectName`: clean folder basename of `workspacePath` (e.g. `"反重力手机端"`, `"比赛提交文件"`), or `null` when unknown
- `runState`: `"idle"` | `"running"` | `"cancelling"` | `"completed"` | `"error"`

**`ToolCallItem`**:
```json
{
  "id": "tc_1",
  "name": "run_command",
  "args": { "command": "npm test" },
  "status": "completed",
  "output": "12 passing",
  "error": null,
  "startedAt": "2026-11-27T16:34:00.000Z",
  "completedAt": "2026-11-27T16:34:02.000Z"
}
```

**`MessageAttachment`**:
```json
{
  "id": "upl_8f3a1c2d9e4b5a6f",
  "name": "screenshot.png",
  "url": "/api/uploads/upl_8f3a1c2d9e4b5a6f/screenshot.png",
  "mimeType": "image/png",
  "size": 148204,
  "kind": "image"
}
```
- `kind`: `"image"` | `"video"` | `"file"` (defaults to `"image"` for Desktop `.user_uploaded` image attachments).
- `size`: raw file size in bytes (optional / `0` for legacy Desktop image entries).

**`ChatMessage`**:
```json
{
  "id": "msg_01",
  "role": "assistant",
  "content": "All tests pass.",
  "thinking": "Checking test runner output...",
  "toolCalls": [],
  "attachments": [],
  "status": "completed",
  "createdAt": "2026-11-27T16:34:00.000Z",
  "updatedAt": "2026-11-27T16:34:03.000Z"
}
```
- `role`: `"user"` | `"assistant"` | `"system"`
- `attachments`: optional array of `MessageAttachment` (defaults to `[]`). When a Desktop user turn has verified uploaded image attachments and no accompanying text, `content` is `""`.
- `status`: `"streaming"` | `"completed"` | `"cancelled"` | `"error"`

#### `GET /api/sessions` (Protected)
Query parameters:
- `source` (optional): `"all"` (default) | `"bridge"` | `"desktop"`
- `limit` (optional): integer, default `50`, max `200`

Response `200 OK`:
```json
{
  "sessions": [ /* SessionSummary[] sorted by updatedAt desc */ ]
}
```

#### `POST /api/sessions` (Protected)
Creates a new interactive bridge session.

Request body:
```json
{
  "workspacePath": "d:\\反重力手机端",
  "model": "gemini-4-neon-medium",
  "title": "New session"
}
```
All fields are optional; defaults use the first registered workspace, default model, and `"New Session"`.
If `workspacePath` is provided, it MUST be a registered workspace (or subdirectory of one); otherwise returns `403 FORBIDDEN`.

Response `201 Created`:
```json
{
  "session": {
    "id": "sess_01j9xyz",
    "title": "New session",
    "source": "bridge",
    "readOnly": false,
    "workspacePath": "d:\\反重力手机端",
    "model": "gemini-4-neon-medium",
    "runState": "idle",
    "createdAt": "2026-11-27T16:35:00.000Z",
    "updatedAt": "2026-11-27T16:35:00.000Z",
    "messageCount": 0,
    "lastMessagePreview": "",
    "messages": []
  }
}
```

#### `GET /api/sessions/:id` (Protected)
Returns full session detail including message history, thoughts, tool calls, and outputs. Works for both `"bridge"` and `"desktop"` sessions.

Response `200 OK`:
```json
{
  "session": {
    "id": "sess_01j9xyz",
    "title": "Fix Android WebSocket reconnect",
    "source": "bridge",
    "readOnly": false,
    "workspacePath": "d:\\反重力手机端",
    "model": "gemini-4-neon-medium",
    "runState": "idle",
    "createdAt": "2026-11-27T16:00:00.000Z",
    "updatedAt": "2026-11-27T16:35:00.000Z",
    "messageCount": 2,
    "lastMessagePreview": "All tests pass.",
    "usage": {
      "inputTokens": 12450,
      "cacheReadTokens": 98200,
      "outputTokens": 3120,
      "totalTokens": 113770,
      "cacheHitRate": 0.8875
    },
    "messages": [ /* ChatMessage[] */ ]
  }
}
```

#### `POST /api/sessions/:id/messages` (Protected)
Appends a user prompt (and/or phone-uploaded attachments) and starts a streaming agent run. Real-time deltas are pushed over `/ws`.

Request body:
```json
{
  "content": "Run the unit tests and summarize any failures",
  "model": "gemini-4-neon-medium",
  "attachments": [
    {
      "id": "upl_8f3a1c2d9e4b5a6f",
      "name": "screenshot.png",
      "mimeType": "image/png",
      "size": 148204,
      "kind": "image",
      "url": "/api/uploads/upl_8f3a1c2d9e4b5a6f/screenshot.png"
    }
  ]
}
```
- `model` is optional (overrides session model for this turn).
- `attachments` is optional; each attachment `id` MUST have been created via `POST /api/uploads` (the server resolves `localPath` strictly from its upload registry and never trusts client-supplied filesystem paths).
- Empty `content` is allowed when `attachments` is non-empty.
- Returns `403 FORBIDDEN` if session is `source: "desktop"` (read-only).
- Returns `409 SESSION_BUSY` if session `runState` is `"running"` or `"cancelling"`.
- Returns `400 BAD_REQUEST` if both `content` and `attachments` are empty, or if any attachment `id` is unknown.

Response `202 Accepted`:
```json
{
  "runId": "run_9a8b7c",
  "userMessageId": "msg_u1",
  "assistantMessageId": "msg_a1",
  "session": { /* updated SessionSummary with runState: "running" */ }
}
```

#### `POST /api/sessions/:id/takeover` (Protected)
Takes over a read-only Desktop session (`desktop_*`) by creating a new interactive bridge session titled `"续聊 · <desktopTitle>"`, inheriting the Desktop session's `workspacePath`, `projectId`, and `projectName`, pre-populating it with the Desktop session's recent cleaned user/assistant turns (last 10 turns), and immediately dispatching `content` (and optional `attachments`) to the active driver (carrying `[此前对话上下文]` and `projectId` into Antigravity Desktop).

Request body:
```json
{
  "content": "继续排查刚才那个测试失败的原因",
  "model": "gemini-4-neon-medium",
  "attachments": [
    {
      "id": "upl_8f3a1c2d9e4b5a6f"
    }
  ]
}
```
- `model` is optional (defaults to the Desktop session's model or the bridge default model).
- `attachments` is optional (empty `content` is allowed when `attachments` is non-empty).
- Returns `400 BAD_REQUEST` if `:id` is not a `desktop_*` session, if both `content` and `attachments` are empty, or if any attachment `id` is unknown.
- Returns `404 NOT_FOUND` if the Desktop session does not exist.

Response `201 Created`:
```json
{
  "session": { /* full SessionDetail of the newly created interactive bridge session (runState: "running") */ },
  "userMessageId": "msg_u1",
  "assistantMessageId": "msg_a1",
  "runId": "run_9a8b7c"
}
```

#### `POST /api/uploads` (Protected)
Uploads a base64-encoded image, short video, PDF, or code/document file from the phone to the PC (`<dataDir>/uploads/<uploadId>_<safeFileName>`).

- Route JSON body limit: **35 MB** (normal JSON routes remain capped at **2 MB**).
- Maximum decoded raw file size: **25 MB** (exceeding returns `413 PAYLOAD_TOO_LARGE`).

Request body:
```json
{
  "fileName": "screen_recording.mp4",
  "mimeType": "video/mp4",
  "dataBase64": "AAAAIGZ0eXBpc29t..."
}
```

Response `201 Created`:
```json
{
  "attachment": {
    "id": "upl_8f3a1c2d9e4b5a6f",
    "name": "screen_recording.mp4",
    "mimeType": "video/mp4",
    "size": 1048576,
    "kind": "video",
    "url": "/api/uploads/upl_8f3a1c2d9e4b5a6f/screen_recording.mp4"
  }
}
```
- `kind`: `"image"` | `"video"` | `"file"`.
- The server tracks `localPath` exclusively in its internal upload registry (`<dataDir>/uploads/registry.json`) and never exposes or accepts arbitrary host paths from clients.

#### `GET /api/uploads/:id/:filename` (Protected)
Streams a previously uploaded file from `<dataDir>/uploads/<id>_<filename>`.

Authentication:
- Accepts either `Authorization: Bearer <token>` header OR `?token=<token>` query parameter.
- Missing or invalid token returns `401 UNAUTHORIZED`.

Validation & Security:
- `:id` MUST strictly match `/^[A-Za-z0-9_-]+$/`.
- `:filename` MUST strictly match `/^[A-Za-z0-9._-]+$/`, MUST NOT contain `..` or start with `.`.
- Resolved `realpath` MUST remain strictly inside `<dataDir>/uploads/` (zero path traversal or symlink escape).
- Invalid parameters return `400 BAD_REQUEST`; symlink escapes return `403 FORBIDDEN`; missing files return `404 NOT_FOUND`.

Response `200 OK`:
- Raw file bytes with `Content-Type`, `Cache-Control: private, max-age=3600`, and `X-Content-Type-Options: nosniff`.

#### `GET /api/desktop/media/:convId/:filename` (Protected)
Streams an uploaded image file stored inside `<brainDir>/<convId>/.user_uploaded/<filename>`.

Authentication:
- Accepts either `Authorization: Bearer <token>` header OR `?token=<token>` query parameter (for mobile image loaders).
- Missing or invalid token returns `401 UNAUTHORIZED`.

Validation & Security:
- `:convId` MUST strictly match `/^[A-Za-z0-9_-]+$/`.
- `:filename` MUST strictly match `/^[A-Za-z0-9._-]+$/`, MUST NOT contain `..` or start with `.`, and MUST have an allowed image extension (`.jpg`, `.jpeg`, `.png`, `.webp`, `.gif`).
- Resolved `realpath` MUST remain strictly inside `<brainDir>/<convId>/.user_uploaded/` (zero path traversal or symlink escape).
- Invalid parameters return `400 BAD_REQUEST`; symlink escapes return `403 FORBIDDEN`; missing files return `404 NOT_FOUND`.

Response `200 OK`:
- Raw image bytes with `Content-Type` (`image/jpeg`, `image/png`, `image/webp`, or `image/gif`), `Cache-Control: private, max-age=3600`, and `X-Content-Type-Options: nosniff`.

#### `POST /api/sessions/:id/cancel` (Protected, High-Risk when running)
Requests cancellation of an active run.

Request body:
```json
{
  "confirmed": true
}
```
- When `runState === "running"`, if `confirmed !== true`, returns `409 CONFIRMATION_REQUIRED` with `requiresConfirmation: true`.
- When `runState !== "running"`, returns `200 OK` with `{ "ok": true, "sessionId": "...", "runState": "idle", "cancelled": false }`.

Response `200 OK`:
```json
{
  "ok": true,
  "sessionId": "sess_01j9xyz",
  "runState": "cancelling",
  "cancelled": true
}
```

#### `DELETE /api/sessions/:id` (Protected, High-Risk)
Permanently deletes a bridge-managed session and its local history.

Request body (or query `?confirmed=true` / header `X-Confirmed: true`):
```json
{
  "confirmed": true
}
```
- MUST reject with `409 CONFIRMATION_REQUIRED` unless `confirmed === true`.
- Returns `403 FORBIDDEN` for read-only `"desktop"` sessions.

Response `200 OK`:
```json
{
  "ok": true,
  "deletedSessionId": "sess_01j9xyz"
}
```

---

### 3.4 Cursor-like Workspace & Task Monitoring

#### `GET /api/workspaces/changes?path=<workspacePath>` (Protected)
Returns git working-tree changed files for a registered workspace.

Response `200 OK`:
```json
{
  "workspacePath": "d:\\反重力手机端",
  "isGitRepo": true,
  "branch": "main",
  "files": [
    {
      "path": "bridge/src/server.js",
      "status": "M",
      "staged": false,
      "additions": 45,
      "deletions": 12
    },
    {
      "path": "docs/protocol.md",
      "status": "U",
      "staged": false,
      "additions": 120,
      "deletions": 0
    }
  ],
  "updatedAt": "2026-11-27T16:38:00.000Z"
}
```
- `status`: `"M"` (modified) | `"A"` (added) | `"D"` (deleted) | `"U"` (untracked) | `"R"` (renamed)
- Returns `403 FORBIDDEN` if `path` is outside registered workspaces.

#### `GET /api/workspaces/diff?path=<workspacePath>&file=<relativeFilePath>` (Protected)
Returns unified diff text for a single file inside a registered workspace.

Response `200 OK`:
```json
{
  "workspacePath": "d:\\反重力手机端",
  "file": "bridge/src/server.js",
  "status": "M",
  "additions": 45,
  "deletions": 12,
  "isBinary": false,
  "diff": "diff --git a/bridge/src/server.js b/bridge/src/server.js\n--- a/bridge/src/server.js\n+++ b/bridge/src/server.js\n@@ -1,3 +1,5 @@\n..."
}
```
- Path traversal (`..`, absolute paths escaping workspace root) MUST be rejected with `403 FORBIDDEN`.

#### `GET /api/sessions/:id/terminal` (Protected)
Returns recent terminal/command execution logs for a session.

Query parameters:
- `limit` (optional): integer, default `100`, max `500`

Response `200 OK`:
```json
{
  "sessionId": "sess_01j9xyz",
  "entries": [
    {
      "id": "term_01",
      "command": "npm test",
      "cwd": "d:\\反重力手机端\\bridge",
      "stdout": "✔ pairing flow (12ms)\n",
      "stderr": "",
      "exitCode": 0,
      "status": "completed",
      "startedAt": "2026-11-27T16:34:00.000Z",
      "completedAt": "2026-11-27T16:34:02.000Z",
      "durationMs": 2015
    }
  ]
}
```

#### `GET /api/tasks` (Protected)
Returns currently active and recent tasks across all bridge and desktop sessions.

Response `200 OK`:
```json
{
  "tasks": [
    {
      "id": "task_sess_01j9xyz",
      "sessionId": "sess_01j9xyz",
      "sessionTitle": "Fix Android WebSocket reconnect",
      "source": "bridge",
      "workspacePath": "d:\\反重力手机端",
      "runState": "running",
      "summary": "Running npm test",
      "activeTool": "run_command",
      "updatedAt": "2026-11-27T16:38:10.000Z"
    }
  ]
}
```

---

### 3.5 Usage Metrics & Weekly Quota Dashboard

#### `GET /api/metrics/usage` (Protected)
Aggregates real token consumption, cache hit rate, 7-day trend, per-model breakdown, session counts, and weekly quota budget across all local Antigravity transcripts (including subagent and swarm-worker runs for accurate total account consumption).

Response `200 OK`:
```json
{
  "generatedAt": "2026-11-28T12:30:00.000Z",
  "today": {
    "inputTokens": 182400,
    "cacheReadTokens": 1520300,
    "outputTokens": 41200,
    "totalTokens": 1743900,
    "cacheHitRate": 0.8929,
    "requests": 48
  },
  "week": {
    "weekStart": "2026-11-22T16:00:00.000Z",
    "weekResetAt": "2026-11-29T16:00:00.000Z",
    "inputTokens": 1240000,
    "cacheReadTokens": 10850000,
    "outputTokens": 285000,
    "totalTokens": 12375000,
    "cacheHitRate": 0.8974,
    "requests": 312,
    "budgetTokens": 50000000,
    "budgetUsedRatio": 0.2475,
    "quotaSource": "local_estimated_budget"
  },
  "groups": [
    {
      "id": "gemini",
      "label": "Gemini 系列",
      "week": {
        "inputTokens": 920000,
        "cacheReadTokens": 8450000,
        "outputTokens": 195000,
        "totalTokens": 9565000,
        "cacheHitRate": 0.9018,
        "requests": 240,
        "budgetTokens": 500000000,
        "usedRatio": 0.0191
      },
      "window5h": {
        "inputTokens": 140000,
        "cacheReadTokens": 1180000,
        "outputTokens": 31000,
        "totalTokens": 1351000,
        "cacheHitRate": 0.8939,
        "requests": 36,
        "budgetTokens": 100000000,
        "usedRatio": 0.0135
      }
    },
    {
      "id": "claude_gpt",
      "label": "Claude / GPT 系列",
      "week": {
        "inputTokens": 320000,
        "cacheReadTokens": 2400000,
        "outputTokens": 90000,
        "totalTokens": 2810000,
        "cacheHitRate": 0.8824,
        "requests": 72,
        "budgetTokens": 200000000,
        "usedRatio": 0.0141
      },
      "window5h": {
        "inputTokens": 42400,
        "cacheReadTokens": 340300,
        "outputTokens": 10200,
        "totalTokens": 392900,
        "cacheHitRate": 0.8892,
        "requests": 12,
        "budgetTokens": 50000000,
        "usedRatio": 0.0079
      }
    }
  ],
  "dailyTrend": [
    {
      "date": "2026-11-22",
      "label": "日",
      "inputTokens": 120000,
      "cacheReadTokens": 980000,
      "outputTokens": 25000,
      "totalTokens": 1125000,
      "cacheHitRate": 0.8909,
      "requests": 30
    },
    {
      "date": "2026-11-28",
      "label": "今",
      "inputTokens": 182400,
      "cacheReadTokens": 1520300,
      "outputTokens": 41200,
      "totalTokens": 1743900,
      "cacheHitRate": 0.8929,
      "requests": 48
    }
  ],
  "models": [
    {
      "model": "gemini-4-neon-medium",
      "displayName": "Gemini 4 Neon (Medium)",
      "inputTokens": 920000,
      "cacheReadTokens": 8450000,
      "outputTokens": 195000,
      "totalTokens": 9565000,
      "cacheHitRate": 0.9018,
      "requests": 240,
      "share": 0.7729
    }
  ],
  "sessions": {
    "activeCount": 1,
    "totalHumanSessions": 16,
    "totalWorkerSessions": 39
  }
}
```
Field notes:
- `today`: local timezone day starting `00:00:00.000`.
- `week`: local Monday `00:00:00.000` (`weekStart`, ISO-8601 UTC) to next local Monday `00:00:00.000` (`weekResetAt`, ISO-8601 UTC). Default `budgetTokens` is `50000000`, persisted in `.data/metrics-config.json`. `budgetUsedRatio` = `week.totalTokens / week.budgetTokens` (may exceed `1.0`). `quotaSource` is `"local_estimated_budget"`.
- `groups`: 2-element array mirroring Antigravity Desktop's 2-group × 2-window layout:
  - `id: "claude_gpt"` (`label: "Claude / GPT 系列"`): transcript models matching `/claude|gpt/i`.
  - `id: "gemini"` (`label: "Gemini 系列"`): all other models (`gemini*`, `orchestrator*`, etc.).
  - Each group reports `week` (`created_at >= weekStart`) and rolling `window5h` (`now - 5h <= created_at <= now`), each with `{ inputTokens, cacheReadTokens, outputTokens, totalTokens, cacheHitRate, requests, budgetTokens, usedRatio }`.
  - Default group reminder budgets (persisted in `.data/metrics-config.json`): `geminiWeeklyBudget = 500000000`, `gemini5hBudget = 100000000`, `claudeGptWeeklyBudget = 200000000`, `claudeGpt5hBudget = 50000000`.
- `dailyTrend`: always 7 elements covering the last 7 local days (oldest -> today). `date` is local `YYYY-MM-DD`; `label` is Chinese weekday `"一"`..`"日"`, or `"今"` for today.
- `models`: sorted by `totalTokens` descending across the current week window (falling back to the 7-day window if the current week has no usage yet). `share` is `model.totalTokens / sum(models.totalTokens)` in `[0, 1]`.
- `sessions`: `activeCount` counts currently running sessions across bridge + desktop; `totalHumanSessions` counts genuine user sessions (bridge + desktop); `totalWorkerSessions` counts internal subagent / swarm-worker desktop transcripts.
- Token formulas: `totalTokens = inputTokens + cacheReadTokens + outputTokens`; `cacheHitRate = cacheReadTokens / (inputTokens + cacheReadTokens)` (`0` when denominator is `0`).

#### `PUT /api/metrics/budget` (Protected)
Updates and persists the local weekly and per-group reminder budgets used by `GET /api/metrics/usage`.

Request body (all fields optional, at least one MUST be provided):
```json
{
  "weeklyBudgetTokens": 100000000,
  "geminiWeeklyBudget": 600000000,
  "gemini5hBudget": 120000000,
  "claudeGptWeeklyBudget": 250000000,
  "claudeGpt5hBudget": 60000000
}
```
Validation:
- At least one recognized budget field MUST be provided; otherwise returns `400 BAD_REQUEST`.
- `weeklyBudgetTokens` (if provided) MUST be a finite number `>= 100000`.
- `geminiWeeklyBudget`, `gemini5hBudget`, `claudeGptWeeklyBudget`, `claudeGpt5hBudget` (if provided) MUST be finite numbers `>= 10000`.
- Validation is atomic: if any provided field is invalid, returns `400 BAD_REQUEST` without mutating any saved budget. Backward compatible when only `{ "weeklyBudgetTokens": ... }` is sent.

Response `200 OK`:
```json
{
  "weeklyBudgetTokens": 100000000,
  "geminiWeeklyBudget": 600000000,
  "gemini5hBudget": 120000000,
  "claudeGptWeeklyBudget": 250000000,
  "claudeGpt5hBudget": 60000000
}
```

---

### 3.6 Swarm Board (Read-Only Multi-Agent Collaboration)

Exposes local Antigravity Swarm boards stored under `<brainDir>/<conversation-id>/.system_generated/swarm/` (`swarm.json`, `members.json`, `plan.json`, `board.jsonl`) in read-only mode.

#### `GET /api/swarms` (Protected)
Lists all discovered local Swarm boards, sorted by `updatedAt` descending.

Response `200 OK`:
```json
{
  "swarms": [
    {
      "id": "d5609d5f-99e9-4945-ac84-b18e4ac0b4e4",
      "title": "Antigravity Android Remote",
      "goalTitle": "Fix models, zero flicker, add mobile Swarm UI",
      "goalLine": "Update live models, kill Compose flicker, and add native Swarm board.",
      "workingCount": 2,
      "waitingCount": 3,
      "killedCount": 9,
      "totalMembers": 14,
      "messageCount": 54,
      "updatedAt": "2026-11-28T12:50:21.000Z",
      "status": "active"
    }
  ]
}
```
Field notes:
- `status`: `"active"` if any non-killed member is `"working"`, or a non-killed non-monitor worker exists and the latest non-monitor board post is not a `[done]` post; otherwise `"completed"`.
- `workingCount`, `waitingCount`, `killedCount`: member counts grouped by normalized state (`stopped` members are counted in `waitingCount`); `totalMembers = workingCount + waitingCount + killedCount`.

#### `GET /api/swarms/:id` (Protected)
Returns full read-only detail for a single Swarm board, including goal, work threads, member roster with normalized live states, and recent board messages.

Query parameters:
- `limit` (optional): integer in `[1, 500]`, default `80` (returns the most recent `limit` messages in ascending `seq` order).

Validation & errors:
- `:id` MUST strictly match `/^[A-Za-z0-9_-]+$/`; invalid IDs or traversal attempts return `400 BAD_REQUEST`.
- Unknown Swarm IDs return `404 NOT_FOUND`.

Response `200 OK`:
```json
{
  "swarm": {
    "id": "d5609d5f-99e9-4945-ac84-b18e4ac0b4e4",
    "title": "Antigravity Android Remote",
    "createdAt": "2026-11-27T16:31:32Z",
    "updatedAt": "2026-11-28T12:50:21.000Z",
    "status": "active",
    "goal": {
      "title": "Fix models, zero flicker, add mobile Swarm UI",
      "line": "Update live models, kill Compose flicker, and add native Swarm board."
    },
    "threads": [
      {
        "id": "t-swarm-ui",
        "title": "Native Mobile Swarm UI",
        "goal": "View live Swarm goals, worker states, and message board on phone.",
        "tasks": ["bridge-fix", "android-fix", "fix-verifier", "monitor"]
      }
    ],
    "members": [
      {
        "name": "bridge-fix",
        "role": "worker",
        "model": "gemini-4-neon-xhigh",
        "modelDisplayName": "Gemini 4 Neon (XHigh)",
        "state": "working",
        "killed": false,
        "taskDescription": "Update live models and add read-only Swarm Board API",
        "lastPostSeq": 52,
        "lastPostTime": "2026-11-28 20:50:16"
      }
    ],
    "messages": [
      {
        "seq": 52,
        "agent": "coordinator",
        "text": "@bridge-fix Add-on user request...",
        "time": "2026-11-28 20:50:16",
        "kind": "post",
        "isDone": false,
        "mentions": ["@bridge-fix"]
      }
    ]
  }
}
```
Field notes:
- `members[].state`: `"working"` | `"waiting"` | `"stopped"` | `"killed"`.
- `members[].lastPostSeq` / `lastPostTime`: computed across all board posts before applying `?limit=`; `null` if the member has not posted yet.
- `messages[].kind`: `"brief"` (assignment brief) or `"post"` (standard board post).
- `messages[].isDone`: `true` for actual completion posts containing `[done]` (not assignment briefs or backtick-quoted examples).
- `messages[].mentions`: deduplicated list of `@handle` mentions (e.g. `["@bridge-fix", "@coordinator"]`).

---

## 4. WebSocket Protocol (`/ws`)

### Connection & Catch-up
Connect to:
```text
ws://<lan-ip>:38472/ws?token=<bearerToken>&lastEventId=<optionalInt>
```
1. Server validates `token`. Invalid tokens are rejected during HTTP upgrade with `401 Unauthorized`.
2. If `lastEventId` is provided and numeric, server replays all buffered events with `eventId > lastEventId` in order.
3. Server sends `connection.ready` immediately after any replayed events:
   ```json
   {
     "eventId": 0,
     "type": "connection.ready",
     "timestamp": "2026-11-27T16:38:00.000Z",
     "sessionId": null,
     "payload": {
       "latestEventId": 42,
       "replayCount": 3,
       "replayTruncated": false
     }
   }
   ```
   If `replayTruncated` is `true`, the client SHOULD refresh active sessions via `GET /api/sessions/:id`.

### Server-to-Client Event Envelope
Every pushed event uses the uniform envelope:
```json
{
  "eventId": 43,
  "type": "<eventType>",
  "timestamp": "2026-11-27T16:38:01.000Z",
  "sessionId": "sess_01j9xyz",
  "payload": {}
}
```

### Event Types

| `type` | `sessionId` | `payload` |
|---|---|---|
| `session.delta` | string | `{ "messageId": "msg_a1", "delta": "Hello ", "content": "Hello " }` |
| `session.thinking` | string | `{ "messageId": "msg_a1", "delta": "Analyzing...", "thinking": "Analyzing..." }` |
| `session.tool_call` | string | `{ "messageId": "msg_a1", "toolCallId": "tc_1", "name": "run_command", "args": {...}, "status": "running" }` |
| `session.tool_result` | string | `{ "messageId": "msg_a1", "toolCallId": "tc_1", "name": "run_command", "status": "completed" \| "error", "output": "...", "error": null }` |
| `session.state` | string | `{ "runState": "running" \| "paused" \| "cancelling" \| "idle" \| "completed" \| "error", "messageId": "msg_a1", "summary": "...", "error": null }` |
| `session.policy_changed` | string | `{ "executionPolicy": "request_review" \| "turbo" }` |
| `session.approval_required` | string | `{ "approval": { "id": "apr_1", "sessionId": "sess_01", "toolCallId": "tc_1", "toolName": "run_command", "command": "npm test", "cwd": "...", "args": {...}, "createdAt": "..." } }` |
| `session.approval_resolved` | string | `{ "approvalId": "apr_1", "decision": "allow" \| "deny" \| "cancelled", "executionPolicy": "request_review" \| "turbo" }` |
| `terminal.log` | string | `{ "entryId": "term_01", "command": "npm test", "stream": "stdout" \| "stderr" \| "meta", "chunk": "...", "exitCode": null, "timestamp": "..." }` |
| `workspace.changed` | `null` | `{ "workspacePath": "d:\\反重力手机端", "changedFiles": ["bridge/src/server.js"], "timestamp": "..." }` |
| `ping` | `null` | `{ "ts": 1732725600000 }` |
| `pong` | `null` | `{ "ts": 1732725600000 }` |

### Client-to-Server Messages
- Heartbeat:
  ```json
  { "type": "ping", "ts": 1732725600000 }
  ```
  Server responds with `pong` echoing `ts`.
- Optional session filter:
  ```json
  { "type": "subscribe", "sessionId": "sess_01j9xyz" }
  ```
  Pass `sessionId: null` to receive all sessions again (default on connect).
