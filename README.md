# Maison Rguig

Android tablet app for a bakery's customer and café orders. **One tablet, no server, no Internet connection, no account.**

- Scope, decisions, and open questions: [PROJECT_PLAN.md](PROJECT_PLAN.md)
- Every feature compared with the reference MVP: [docs/TRACEABILITY.md](docs/TRACEABILITY.md)
- Final test on an emulator, then on the real tablet and printer: [docs/TEST_FINAL.md](docs/TEST_FINAL.md)

## Build and test

Requirements: Android Studio (current stable), or JDK 17+ with the Android SDK including platform API 37.1.

```sh
./gradlew :app:testDebugUnitTest   # all tests; no device needed
./gradlew :app:installDebug        # test build « Maison Rguig (essai) » on an emulator or tablet
```

The test build has its own package (`com.maisonrguig.app.debug`), so it installs beside the client's app and never touches its data. Its « Sauvegarde » screen can load fictional data.

Room writes the database schema to `app/schemas/`. Commit it, and add a migration for every change after the first delivery: the tablet holds the only copy of the data.

## Release APK

| | |
|---|---|
| Package ID | `com.maisonrguig.app` (never change it) |
| Certificate SHA-256 | `62bc992ee46f08fcc2e8aa38cb2ec5cf04561444f7a5e03f69b9969e085bbafb` |
| Key | Outside the repository, held by the project owner |

**The key must be backed up.** Without it, an installed app can never be updated: it would have to be uninstalled, which deletes its data. Never commit it, and never deliver an APK signed with another key.

For each new delivery, first increase `versionCode` and `versionName` in `app/build.gradle.kts`.

**With the Android SDK** (Mac): point Gradle to the key's `signing.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`).

```sh
./gradlew :app:assembleRelease -Pmaisonrguig.signing=/path/to/signing.properties
# app/build/outputs/apk/release/app-release.apk
```

Without that setting the result is `app-release-unsigned.apk`, which Android refuses to install. It is never signed with a test key.

**Without the Android SDK** (Windows): download the `release-unsigned` artifact of the Android CI run for the exact commit, then sign it with JDK 17+ and Google's [apksig](https://dl.google.com/dl/android/maven2/com/android/tools/build/apksig/9.5.3/apksig-9.5.3.jar):

```sh
java -cp apksig-9.5.3.jar tools/SignApk.java app-release-unsigned.apk MaisonRguig-1.0.0.apk /path/to/signing.properties
```

It prints the certificate SHA-256, which must match the table above.

## What CI checks

[Android CI](.github/workflows/android-ci.yml) runs on every pull request:

1. Compiles the test and release builds and runs all tests (rules, database, tickets, printing, Excel, backup, and the screens in both orientations).
2. Fails if the release app has a network permission or if the code writes logs.
3. Installs the **release APK** on Android 8 and Android 15 emulators and uses it like the staff: order, rotation, restart, update. On Android 15 it also covers Excel export, backup, uninstall, and restore.
4. Publishes pictures of every screen, sample Excel files, and tickets (`review-samples`).

## Privacy

Customer names and phone numbers stay on the tablet. The app has no Internet permission, writes no logs, and is excluded from Android's cloud backup. Backup and Excel files leave the app only when the staff choose a location. **They are not encrypted: store them safely.** There is no code to open the app, so protect the tablet with a screen lock.

## Earlier server version

The multi-tablet version (Supabase, sync, staff PINs) ends at commit `b730b82`. The `supabase/` folder is kept for reference; the app does not use it.
