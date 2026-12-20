# Maison Rguig

Internal Android tablet app for bakery customer orders and shop production requests (*passage*).

The reviewed product scope, architecture proposal, open questions, and acceptance checks are in [PROJECT_PLAN.md](PROJECT_PLAN.md). The planned client stack is Kotlin, Jetpack Compose, Room, and WorkManager; the shared backend is Supabase PostgreSQL. Printer integration remains dependent on testing the actual hardware.

## Build and test

Requirements: Android Studio (current stable) or JDK 17+ with the Android SDK, including the API 37.1 platform. The Gradle wrapper (9.9.4) downloads Gradle itself.

```sh
./gradlew :app:testDebugUnitTest   # unit + Robolectric tests, no device needed
./gradlew :app:assembleDebug       # APK in app/build/outputs/apk/debug/
./gradlew :app:installDebug        # install on a connected tablet or emulator (minimum Android 8.0, API 26)
```

On first launch the app asks for a **tablet code** (for example `A`). It prefixes every local reference (`A-0001`, `A-P0001`) and cannot be changed later. Use fictional data only.

Room writes the database schema to `app/schemas/` during the build; commit it so later migrations can be tested.

## Development workflow

- Claude Code implements the app in focused changes on feature branches.
- Codex reviews the changes against `PROJECT_PLAN.md` before they are merged.
- Every pull request to `main` runs [Android CI](.github/workflows/android-ci.yml), which compiles the debug app and runs JVM unit tests on a GitHub-hosted runner. The first implementation PR must include the Gradle Wrapper and make this check pass.
- The first technical milestone is an offline-created order that survives an app restart, synchronizes exactly once, and appears on a second simulated tablet.
- Use fictional customer data in development. Keep secrets and local machine configuration out of Git.
