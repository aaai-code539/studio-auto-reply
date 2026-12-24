# Python runtime

STUDIO embeds CPython in the Android application using Chaquopy 17.2.0 and Python 3.13.

## Example

```python
print("Hello from STUDIO")
Bot.log("Python script started")
Bot.putValue("runs", "1")
print(Bot.getValue("runs"))
```

## Current API

- `Bot.log(message)`
- `Bot.getValue(key)`
- `Bot.putValue(key, value)`

Messaging and arbitrary HTTP access remain disabled in the local API until capability permissions are implemented.

## Important security boundary

This embedded interpreter is for scripts written and run by the device owner. It is not a security sandbox for downloaded or untrusted scripts. Python is a general-purpose language and may access process and device resources available to the app. Do not auto-run scripts from other users. Strong isolation requires a separate process or remote sandbox with an explicit permission protocol.

The line tracer enforces a best-effort execution deadline and checks cancellation between Python line events. Native extension calls may not be interruptible while inside native code.

## Build footprint

Chaquopy bundles a native Python runtime. The app currently packages ARM64 Android and x86_64 emulator ABIs. This increases APK/AAB size compared with a JavaScript-only build.
