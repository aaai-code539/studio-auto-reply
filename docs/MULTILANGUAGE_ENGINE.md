# STUDIO Multi-language Engine

## Product direction

STUDIO is a developer-first Android bot development environment. It is not split into consumer and developer modes. Users create, inspect, run, stop, and debug their own scripts.

## Language inventory

The workspace recognizes JavaScript, TypeScript, Python, Kotlin, Java, Lua, C, C++, C#, Go, Rust, PHP, Ruby, Dart, SQL, HTML, and CSS.

Recognizing and storing a file is not the same as executing it. A language is executable only after a compatible runtime is registered.

## Runtime architecture

- ScriptLanguage: canonical language and file-extension registry.
- ScriptRepository: app-private script storage; user text is never used as a filesystem path.
- ScriptRuntime: language adapter contract.
- ScriptRuntimeRegistry: runtime discovery and registration.
- ScriptExecutionManager: bounded worker pool and cooperative cancellation.
- StudioBotApi: capability-based bridge to host functionality.

## Runtime rollout

1. JavaScript execution through embedded Rhino, with a restricted standard-object scope, console logging, key-value storage hooks, and instruction-count deadline checks.
2. MessengerBotR API1/API2 compatibility adapters and real message/event delivery. These are not implemented by the current JavaScript runtime.
3. Kotlin and Java JVM execution/build support.
4. C/C++ NDK toolchain and native plugin boundary.
5. TypeScript, Go, Rust, C#, PHP, Ruby, Dart, SQL and web preview integrations.

## Security requirements

- Never execute user scripts on the Android main thread.
- Each runtime must enforce execution deadlines and resource limits.
- Network, messaging, storage, notification and device capabilities must be permission-gated.
- Scripts must not receive Android Context, filesystem roots, API keys, or unrestricted reflection.
- Native code must run behind an explicit permission boundary; native code is not a safe sandbox.
- Script output and errors must be bounded before logging.
- Script files are private to the app sandbox by default.

## Current implementation status

The language registry, private script repository, runtime adapter contract, and execution manager are implemented. JavaScript can be executed from the editor using Rhino and its output appears in the console. Other listed languages are file-only until their engines are integrated. The current host bridge does not yet deliver KakaoTalk replies or MessengerBotR API1/API2 events; those require a separate notification/event adapter.

## Backend separation

AI credentials and model routing belong on the STUDIO service, not in the public Android client. The client should authenticate to the STUDIO backend and request permitted AI operations. Until that backend is implemented and configured, the existing direct-provider implementation is not a completed centralized service.
