# Permanent About

LSPosed module that makes the About you set in WhatsApp never expire.

Targets **WhatsApp 2.26.48.78 only**. Obfuscated class names change between versions.

## How it works

`X.GKY.A05(text, emoji, onSuccess, onError, durationSec)` is WhatsApp's entry point for
setting the About. It saves the duration locally and sends it to the server as
`ephemeral_duration_sec` (GraphQL mutation `UpdateTextStatus`). The module hooks it and
replaces any positive duration with `-1`, the value WhatsApp itself uses for an About
that never expires. Clearing the About (duration `0`) is left unchanged.

## Usage

1. Build: `gradlew assembleRelease` (needs the Android SDK), then sign and install the APK.
2. Enable the module in LSPosed with scope `com.whatsapp`, then force-stop WhatsApp.
3. Set your About in WhatsApp as usual. Any text, emoji, and duration choice works.

Expected LSPosed log:

```
[PermanentAbout] Hooked X.GKY.A05
[PermanentAbout] duration 86400 s -> -1 (never expires), sending...
```

The server's answer is shown as a Toast in WhatsApp:

- Success: `Permanent About set successfully`
- Refused: `Permanent About failed: FAILURE (server rejected the update)`

The result comes from the `status` enum (`SUCCESS` / `FAILURE`) in the `UpdateTextStatus`
response. If no Toast appears, the request did not get a response (for example,
a network error). WhatsApp handles that path elsewhere and the module does not report it.

Abouts set before enabling the module keep their original expiry. Set it again after enabling.
