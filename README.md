# WhatsApp Permanent About

LSPosed module that makes the About you set in WhatsApp never expire.

Tested on **WhatsApp 2.26.48.78**. The method is located at runtime, so other versions
work as long as WhatsApp keeps the same About-setting code.

## How it works

`setAbout(text, emoji, onSuccess, onError, durationSec)` (`X.GKY.A05` in 2.26.48.78) is
WhatsApp's entry point for setting the About. It saves the duration locally and sends it
to the server as `ephemeral_duration_sec` (GraphQL mutation `UpdateTextStatus`). The module
hooks it and replaces any positive duration with `-1`, the value WhatsApp itself uses for
an About that never expires. Clearing the About (duration `0`) is left unchanged.

The obfuscated names change with every release, so the module finds the method with
[DexKit](https://github.com/LuckyPray/DexKit): a `void` method with parameters
`(String, String, Function0, Function1, long)` that uses the strings
`ephemeral_duration_sec`, `UpdateTextStatus` and `text_status_input`. It only hooks when
exactly one method matches. The result is cached in WhatsApp's cache directory and
reused until the WhatsApp APK changes, so the scan (a few seconds) only runs on the first
start after each update.

## Usage

1. Download the APK from [Releases](../../releases), or build it: `gradlew assembleRelease`
   (needs the Android SDK), then sign and install the APK.
2. Enable the module in LSPosed with scope `com.whatsapp`, then force-stop WhatsApp.
3. Set your About in WhatsApp as usual. Any text, emoji, and duration choice works.

Expected LSPosed log:

```
[PermanentAbout] Hooked X.GKY.A05
[PermanentAbout] duration 86400 s -> -1 (never expires), sending...
```

The server's answer is shown as a Toast in WhatsApp:

- Success: `Permanent About set successfully`
- Refused: `Permanent About failed: server rejected the update`

If the hook is missing after a WhatsApp update, the log shows
`Expected 1 About setter, found N; not hooking`.

The result comes from the `status` enum (`SUCCESS` / `FAILURE`) in the `UpdateTextStatus`
response. If no Toast appears, the request did not get a response (for example,
a network error). WhatsApp handles that path elsewhere and the module does not report it.

Abouts set before enabling the module keep their original expiry. Set it again after enabling.

The module only needs to be active while you set the About. Once one About has been set
with the hook, it stays permanent, and you can remove the module. Reinstall it only when you
want to set a new permanent About.
