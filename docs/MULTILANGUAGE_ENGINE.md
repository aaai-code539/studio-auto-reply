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

1. JavaScript runtime and common Bot API.
2. Python and Lua runtimes.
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

The language registry, private script repository, runtime adapter contract, and execution manager are the initial foundation. No language runtime is registered yet, so this commit does not claim that the listed languages can already execute. Language-specific engines and editor UI remain to be implemented.

## Backend separation

AI credentials and model routing belong on the STUDIO service, not in the public Android client. The client should authenticate to the STUDIO backend and request permitted AI operations. Until that backend is implemented and configured, the existing direct-provider implementation is not a completed centralized service.
