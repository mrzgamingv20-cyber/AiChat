## AiChat 1.1.0

A redesign of the provider picker, plus a clearly signposted free way to use the app.

### New provider picker

The old cramped card grid is replaced by a full-width list. Each row shows the
provider icon, its name, a **Free** or **Paid** badge, a one-line description and
a check mark on the selected provider. Tapping a row loads that provider's saved
base URL, model and key state.

Also fixed:

- Badges no longer spill outside the card border.
- All rows share the same height instead of stretching unevenly.
- The key help link is styled as a link and points at the right console.
- The base URL hint now matches the selected provider instead of always talking
  about OpenAI-compatible servers.

### Free tier: Google Gemini

**Google Gemini** is badged *Free* because Google AI Studio issues API keys on a
free tier with no credit card. The hint under the list links straight to
`https://aistudio.google.com/apikey`: you sign in with your Google account in
your normal browser, create a key, and paste it back into the app.

The sign-in stays on Google's site. AiChat never sees your Google account, needs
no backend and keeps the pasted key encrypted on the device — the web UI can
only ask whether a key exists, never read it.

### Notes

- Version 1.1.0 (versionCode 2), `minSdk 26`, `targetSdk 35`.
- Signed with the same key as 1.0.0, so it installs as an update.
- No new permissions and no new dependencies.
