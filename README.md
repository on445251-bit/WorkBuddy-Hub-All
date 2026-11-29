# WorkBuddy Hub — all variants

Three builds of the same local gateway, sharing one protocol layer:

| Directory | UI | Runs on |
| --- | --- | --- |
| `Android/` | Compose + foreground service + overlay | Android 8+ |
| `Windows/` | Swing + tray + autostart | Windows 10/11 x64 |
| `Linux/` | ANSI TUI + browser admin page | Linux, JRE 21+ |

`proto/` and `bridge/` are the shared assets: the Android build is the original,
and the other two are ports of it. A change to the upstream protocol has to be
made in all three, which is what having them in one repository makes visible.

## Ports

```
external client / LAN
      │  8765   metering gateway (sub-key billing)
      ▼
 18765  Linux endpoint  ·  18770  Linux admin page
      │
      ▼  upstream
```

The Windows and Android builds listen on 8765 by default and are normally used
directly. The Linux build is the inner hop: it listens on 18765/18770 and the
metering gateway in front of it owns the outward 8765. Installing over an older
Linux build migrates 8765/8770 once; a port chosen by hand is left alone.

## Building

CI builds and tests all three (`.github/workflows/build-all.yml`) and uploads one
artefact per platform. Locally:

```bash
# Windows / Linux — no Gradle, no network; the compiler is in lib/
cd Windows && ./build.sh && ./package.sh
cd Linux   && ./package.sh

# Android — needs JDK 21 and an Android SDK
cd Android && ./gradlew testDebugUnitTest assembleDebug
```

## Fixes carried in this revision

- **UTF-8 across read boundaries** (all three): the stream is read in 4096-byte
  chunks, and a multi-byte character split across two reads was decoded as
  replacement marks. Measured before: 23 of 24 block sizes corrupted a mixed
  Chinese/emoji string; after: none. Regression tests in
  `Android/app/src/test/java/com/wbhub/app/bridge/Utf8StreamTest.kt`.
- **Request body limit before allocation** (all three): an unauthenticated
  request could make the server reserve up to 64 MB per connection.
- **`x-api-key` accepted, `/healthz` exempt from auth** (Android): Anthropic
  SDKs send `x-api-key`, so `/v1/messages` was unreachable with them.
- **402 carries `Payment Required`** (all three).
- **Dialect refusal names the setting** (Android): a bare 404 for an unsupported
  path sent callers looking for a typo; it is now a 403 that says which switch
  to turn on.
- **Refused-request capture** (Android): the same diagnostics the other two had.
- **Linux ports**: 18765/18770 behind the gateway, with a one-shot migration.

## Licence

MIT, see each directory's `LICENSE`. Protocol and business logic come from
[xc3qaq/WorkBuddy-Hub-Android](https://github.com/xc3qaq/WorkBuddy-Hub-Android)
(MIT). For personal use only; comply with the upstream service terms.
