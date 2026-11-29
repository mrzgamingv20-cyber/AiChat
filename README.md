# under development, please wait☕
to many bugs😑

# AiChat

AiChat is a small Android chat client that talks to AI providers **with your own
API key**. There is no backend, no account and no analytics: the app sends your
messages straight from the phone to the provider you configure, and keeps the
history on the device.

The native shell is Kotlin. The interface is plain HTML/CSS/JavaScript rendered
in a hardened `WebView`; all networking, storage and secret handling happen in
Kotlin, and the web layer only talks to it through one narrow JSON bridge.

---

## Features

- **Bring your own key** — OpenAI-compatible endpoints, Anthropic and Google
  Gemini are supported out of the box.
- **Streaming replies** with a Stop button, Markdown rendering, fenced code
  blocks with copy buttons, Regenerate and Edit-and-resend.
- **Local history** in Room: create, rename and delete conversations; the list
  is ordered by last activity and reopened where you left off.
- **Settings** for provider, base URL, API key, model, system prompt and
  temperature, with a *Test connection* button.
- **Clear errors** for missing keys, 401/403, 404, 429, 5xx, timeouts, DNS and
  connection failures — no raw exception text in the UI.
- **Light/dark** follows the system, and the layout respects the system bars and
  the keyboard.

## Free Gemini with your Google account

Google does not let a third-party app borrow your free Gemini allowance through a
plain "Sign in with Google": OAuth tokens are billed against the Cloud project that
owns the OAuth client, not against the signed-in user. The supported free route is an
API key created in Google AI Studio while signed in with your Google account.

The app guides you through it (**Continue with Google** on the welcome screen or at
the top of Settings):

1. It selects the Gemini provider and opens <https://aistudio.google.com/apikey>.
2. Sign in with Google there, create a key and copy it.
3. Back in the app, tap **Paste key from clipboard**. Kotlin reads the clipboard,
   checks the key format, stores it encrypted and clears the clipboard; the key never
   reaches the web layer. A connection test runs right away.

Free-tier limits apply, and Google may use free-tier prompts to improve its products.

## Requirements

| Tool | Version |
| --- | --- |
| JDK | 17 (the Gradle toolchain compiles to Java 17) |
| Android SDK | Platform 35, Build-Tools 35.0.0 |
| Gradle | 8.13 (wrapper included) |
| Android Studio | Ladybug or newer (optional) |

The app has `minSdk 26` (Android 8.0) and `targetSdk 35`.

## Build and run

1. Point Gradle at your SDK. Create `local.properties` in the project root:

   ```properties
   sdk.dir=/path/to/Android/sdk
   ```

   (Android Studio writes this for you when you open the project.)

2. Build the debug APK:

   ```bash
   ./gradlew assembleDebug
   ```

   The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

3. Install it on a device or emulator with USB debugging enabled:

   ```bash
   ./gradlew installDebug
   # or
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

4. Or open the project in Android Studio and press **Run**.

To build a release APK you must add your own signing config first; the template
does not ship keys.

## First run

1. The settings sheet opens automatically when no key is stored.
2. Pick a provider, keep or edit the base URL and model, paste your API key.
3. Press **Test connection** to verify the URL, key and model, then **Save**.
4. Type a message. The key stays in the app; it is never written to the web
   layer, logs or the database.

Base URLs:

| Provider | Default base URL |
| --- | --- |
| OpenAI compatible | `https://api.openai.com/v1` |
| Anthropic | `https://api.anthropic.com/v1` |
| Google Gemini | `https://generativelanguage.googleapis.com/v1beta` |

For any OpenAI-compatible server (Ollama, LM Studio, vLLM, OpenRouter, a proxy)
choose **OpenAI compatible** and enter its base URL *including* the API version
segment, for example `http://10.0.2.2:11434/v1` from the emulator.

### Cleartext HTTP

`http://` is accepted **only** for `localhost`, `127.0.0.1` and `10.0.2.2`, and
`res/xml/network_security_config.xml` permits cleartext for exactly those hosts.
Everything else must be `https://`. This is deliberate: an API key must not
travel over plaintext to a remote host. To talk to a server on your LAN, put it
behind HTTPS or forward it over `adb reverse` to `127.0.0.1`.

## How it works

```
WebView (assets/web)                    Kotlin
┌───────────────────────┐   JSON RPC   ┌──────────────────────────────┐
│ app.js  chat.js       │ ───────────► │ NativeBridge (@JavascriptInterface)
│ settings.js           │ ◄─────────── │   ├─ ChatRepository ─ Room   │
│ bridge.js             │  onMessage   │   ├─ SettingsStore ─ prefs   │
│ markdown.js           │  onEvent     │   ├─ SecureKeyStore ─ Keystore
└───────────────────────┘              │   └─ ProviderRegistry ─ OkHttp/SSE
                                       └──────────────────────────────┘
```

- `MainActivity` serves `assets/web` through `WebViewAssetLoader` at the virtual
  origin `https://appassets.androidplatform.net/assets/web/index.html`. File
  access, content access and universal file access are off, cookies are off,
  mixed content is blocked and any request to another host is answered with
  403. Links to real websites open in the browser instead of the WebView.
- `NativeBridge` exposes a single `postMessage(json)` method. Requests carry an
  `id`, a `method` and `params`; replies arrive as
  `window.NativeBridge.onMessage(json)` with `{id, ok, result}` or
  `{id, ok: false, error: {code, message}}`. Streaming uses a second channel,
  `window.NativeBridge.onEvent(json)`, with `stream.start`, `stream.delta`,
  `stream.done` and `stream.error`.
- Providers implement one interface and stream text as a Kotlin `Flow<String>`.
  The repository persists the final or partial text, so a stopped or failed
  reply is never lost.
- Conversation state is written *before* the request starts: the user turn and
  an empty assistant placeholder are inserted first, then streamed into. If the
  process dies mid-stream, the next launch marks that placeholder as `stopped`
  instead of leaving a spinner forever.

### Security model for API keys

- Keys live in `EncryptedSharedPreferences` (AES-256-GCM values, AES-256-SIV
  names) backed by a `MasterKey` in the Android Keystore.
- The key is read only when a request is about to be made. It travels in
  `ProviderConfig.apiKey`, whose `toString()` prints `***`, and it is never put
  into `toJson()`, the database or the WebView.
- The web layer can only ask *whether* a key exists, save a new one, or delete
  it. `settings.get` returns `hasKey: true/false` and never the value, so the
  key input is always empty when the sheet opens.
- `Logger` redacts anything that looks like a bearer token or an `sk-` key; no
  request headers or bodies are logged.

## Project layout

```
AiChat/
├── app/
│   ├── build.gradle.kts
│   ├── proguard-rules.pro
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── assets/web/
│       │   ├── index.html
│       │   ├── css/style.css
│       │   └── js/{bridge,markdown,chat,settings,app}.js
│       ├── kotlin/com/example/aichat/
│       │   ├── AiChatApp.kt            Application wiring (DB, stores, registry)
│       │   ├── MainActivity.kt         Hardened WebView host
│       │   ├── bridge/NativeBridge.kt  JSON bridge and streaming pump
│       │   ├── data/
│       │   │   ├── ChatRepository.kt   History + stream persistence
│       │   │   ├── SecureKeyStore.kt   EncryptedSharedPreferences
│       │   │   ├── SettingsStore.kt    Provider/model/prompt/temperature
│       │   │   └── db/                 Room entities, DAOs, database
│       │   ├── provider/
│       │   │   ├── AiProvider.kt       Interface + ProviderConfig
│       │   │   ├── OpenAiCompatProvider.kt
│       │   │   ├── AnthropicProvider.kt
│       │   │   ├── GeminiProvider.kt
│       │   │   ├── ProviderRegistry.kt
│       │   │   ├── Http.kt             OkHttp client, timeouts, redaction
│       │   │   └── Sse.kt              Server-sent events parser
│       │   └── util/                   AppError, HttpErrors, Logger
│       └── res/                        Themes, colors, icon, network config
├── gradle/libs.versions.toml
├── build.gradle.kts
├── settings.gradle.kts
└── local.properties                    (not committed)
```

## Adding a provider

1. Implement `AiProvider` (see `OpenAiCompatProvider.kt` for a compact example):

   ```kotlin
   class MyProvider(
       private val http: Http
   ) : AiProvider {
       override val id = "my-provider"
       override val displayName = "My provider"
       override val defaultBaseUrl = "https://api.example.com/v1"
       override val defaultModel = "my-model"

       override fun streamChat(
           messages: List<ChatMessage>,
           config: ProviderConfig
       ): Flow<String> = flow {
           val body = JSONObject()
               .put("model", config.model)
               .put("stream", true)
               .put("messages", messages.toJson())
           // Read SSE lines with sseFlow(...) and emit each text delta.
       }

       override suspend fun testConnection(config: ProviderConfig) {
           // Send a one-token request; throw AppError on failure.
       }
   }
   ```

   Rules: emit plain text deltas, honour cancellation (the Stop button cancels
   the collecting coroutine), throw `AppError` for anything the user should see,
   and never log the key.

2. Register it in `ProviderRegistry`:

   ```kotlin
   class ProviderRegistry(http: Http) {
       private val providers = listOf(
           OpenAiCompatProvider(http),
           AnthropicProvider(http),
           GeminiProvider(http),
           MyProvider(http)          // <- here
       )
       ...
   }
   ```

3. Add model hints for the new id in `assets/web/js/settings.js`
   (`MODEL_HINTS`). Everything else — the provider dropdown, key storage,
   validation and streaming — is generic.

No changes to the bridge, the web UI or the database are needed.

## Error handling

| Situation | Code | What the user sees |
| --- | --- | --- |
| No key stored | `auth` | "No API key saved for …" and Settings opens |
| 401 / 403 | `auth` | "Authentication failed (401). Check your API key in Settings." |
| 404 | `not_found` | "Endpoint not found (404). Check the Base URL and the model name." |
| 429 | `rate_limit` | "Rate limit or quota reached (429). Wait a moment and try again." |
| 400 / 422 | `config` | "The provider rejected the request (400)." + provider detail |
| 5xx | `server` | "The provider had a server error (500). Try again later." |
| Timeout | `timeout` | "The request timed out. Check your connection and try again." |
| DNS / connect / TLS | `network` | "Cannot reach the server…" / "The secure connection failed…" |

Failed replies keep their partial text and show an inline error box with
**Try again** and **Settings**. Provider error bodies are trimmed to 300
characters and never contain the key.

## Design decisions

- **Vanilla web UI instead of Compose.** It keeps the UI code small, gives
  precise control over streaming re-renders and Markdown, and makes the same
  assets usable in a browser during development. The trade-off is a JSON bridge
  and a WebView, which are locked down as described above.
- **Keys only in Kotlin.** JavaScript cannot read a key, and no AI HTTP request
  originates in the WebView; this removes the easiest exfiltration path for a
  key stored in a browser context.
- **Room for history, SharedPreferences for settings.** Chats are relational and
  queried by recency; settings are a handful of scalars.
- **Lazy conversation creation.** "New chat" only clears the view; the row is
  created on the first send, so abandoned taps do not litter the history.
- **One `AiProvider` interface.** OpenAI-compatible, Anthropic and Gemini differ
  only in request/response shape; the rest of the app is provider-agnostic.
- **`Activity` + platform Material theme.** No AppCompat/Material dependency is
  needed because the entire UI is HTML; this keeps the APK small.
- **Streaming state is persisted eagerly.** A killed app shows "Generation
  stopped." rather than an eternal typing indicator.

## Development notes

- Syntax-check the web assets with `node --check app/src/main/assets/web/js/*.js`.
- The database schema is exported to `app/schemas/` by Room's KSP processor.
- Debug builds enable WebView remote debugging
  (`chrome://inspect`); release builds do not.
- There is no telemetry. The only network traffic is the provider request you
  trigger, plus whatever the provider itself does.
