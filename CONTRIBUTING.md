# Contributing to VaaniDub

Thank you for helping improve offline, privacy-first English → Hindi dubbing on Android!

## Development Guidelines

1. **Offline-First Rule**: Never add cloud AI APIs, telemetry, analytics SDKs, or mandatory sign-in flows.
2. **Low-RAM Discipline**: Any new AI model must be loaded on-demand inside a `Closeable` wrapper and unloaded immediately after its pipeline stage completes.
3. **License Compliance**: Only contribute Apache-2.0 compatible code and verify model licenses in `THIRD_PARTY_LICENSES.md`.
4. **Testing**: Add JUnit/Robolectric unit tests in `app/src/test/` and verify `./gradlew testDebugUnitTest lintDebug assembleDebug` passes before opening a PR.
