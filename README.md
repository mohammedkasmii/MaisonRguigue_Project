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

## Backend (Supabase)

The shared backend is in `supabase/`: SQL migrations, fictional local seed data, pgTAP tests, and a development script. It runs on a local Supabase stack; no hosted project is configured yet, and no credentials are committed.

Requirements: Docker, [Supabase CLI](https://supabase.com/docs/guides/local-development/cli/getting-started) 3.7.0, and Python 3.

```sh
supabase start                                              # local stack; applies migrations and supabase/seed.sql
supabase test db                                            # pgTAP tests in supabase/tests/database
python3 supabase/scripts/dev_tablets.py smoke-test          # end-to-end check through Auth and the REST API
python3 supabase/scripts/dev_tablets.py enroll A counter    # create a development tablet account; prints its sign-in details
python3 supabase/scripts/dev_tablets.py hash-pin            # hash a staff PIN (6 to 12 digits) for admin_upsert_staff
supabase db reset                                           # rebuild the local database from the migrations
```

[Backend CI](.github/workflows/backend-ci.yml) runs the lint, the pgTAP tests, a clean re-apply, and the smoke test on every pull request.

### How tablets reach the data

- Tables live in a private `app` schema that the REST API does not expose. A tablet can call exactly three functions: `submit_command`, `pull_directory`, and `pull_changes`. Admin functions (`admin_*`) need the service role.
- `submit_command` applies a command at most once. Sending the same command again returns the original result; reusing its ID with other content is refused. A refusal is recorded with a code and a French message and does not block other commands. Unexpected server errors are not recorded, so the tablet retries.
- Each command is checked against current server records: the tablet must be enrolled and active, and the acting staff member must be active and allowed to perform the action (Admin, Manager, Caissier take orders; Admin and Manager create *passage* requests). Totals are recalculated and a mismatch is refused, never corrected.
- The order, its lines, its production work items, and its audit events are written in one transaction. Audit events and processed commands cannot be updated or deleted.
- Counter tablets download orders, *passage* requests, and work items. Production tablets download only their teams' work items, which contain no customer, price, or payment data.

### Staff identity on shared tablets (offline pilot)

Decision for the offline pilot: shared tablets with staff PINs. Each tablet signs in with its own Supabase Auth account. Staff switch on the tablet with a PIN, which works offline, and every command names the person who acted.

**What the server can and cannot prove:** the server authenticates the **tablet**. The **person** named in a command, and so in the audit trail, is *reported by that authenticated tablet*. The server does not verify it independently. The server does check that the reported person exists, is active, holds the permission, and may use that tablet. So a person deactivated while a tablet was offline cannot upload new work. Every audit event stores `actor_attribution = 'tablet_reported'`, and the columns that name a person carry the same description. Screens and reports must present these names as "recorded on tablet X as Y", not as proof of who acted.

Limits of this design:

- Someone who can extract an enrolled tablet's session (for example, on a rooted device) could attribute actions to another person who may use that tablet. Device lock and Android storage encryption are the main protection.
- Tablets need PIN hashes (PBKDF2-SHA256) to check PINs offline. A tablet receives hashes only for active staff who may sign in on it. A copied tablet database allows offline guessing, so PIN length matters.
- Server-verified attribution would need a per-person credential, such as one Auth account per staff member. Switching staff on a shared tablet would then need the internet. This is left for after the pilot.

**PIN rule: 6 to 12 digits.** The app refuses to check shorter PINs, so a person with a shorter PIN cannot sign in. `python3 supabase/scripts/dev_tablets.py hash-pin` refuses them too. The server only ever receives the hash, so it cannot check the length itself.

The development PINs for the fictional staff are listed in `supabase/seed.sql`. They exist only in the local stack.

### Connect the app to a backend

The app reads the backend address and its public (anon/publishable) key at build time. Without them it works offline only and says so in the sync banner. Never put the service-role key in the app.

1. Start the local stack and note `API_URL` and `ANON_KEY` from `supabase status -o env`.
2. Add them to `~/.gradle/gradle.properties` (outside the repository). The Android emulator reaches the computer at `10.0.2.2`:

   ```properties
   maisonrguig.supabaseUrl=http://10.0.2.2:54321
   maisonrguig.supabaseKey=<ANON_KEY>
   ```

   CI can use the environment variables `MAISONRGUIG_SUPABASE_URL` and `MAISONRGUIG_SUPABASE_KEY` instead. Debug builds allow plain HTTP only to the emulator host and localhost; release builds require HTTPS.
3. Enroll a tablet: `python3 supabase/scripts/dev_tablets.py enroll A counter`. Type the printed email and password on the app's tablet sign-in screen. The server decides the tablet code.
4. Choose a staff member and enter their development PIN (for example, the fictional caissier uses `333333`).

**Upgrading a tablet from the offline-only version (database v1):** the tablet keeps its code and its records, and opens on the tablet sign-in screen. It must sign in with the account for that same code; an account for another code is refused. **Orders and passage requests that were still waiting to sync under v1 stay on that tablet and will never sync.** v1 did not record who took them, and the server requires that. The upgrade marks them « Reste sur cette tablette » with an explanation, and never sends them. The sync banner counts them on their own line, not as sent or as refused by the server. If other tablets need them, re-enter them after signing in. New records sync normally, and numbering continues after the old ones.

Backend CI also runs `TwoTabletSupabaseIntegrationTest`: app databases against the real local stack. An order taken offline on tablet A is received once on tablet B with its reference and staff, and a production tablet receives only its team's work items.

## Development workflow

- Claude Code implements the app in focused changes on feature branches.
- Codex reviews the changes against `PROJECT_PLAN.md` before they are merged.
- Every pull request to `main` runs [Android CI](.github/workflows/android-ci.yml), which compiles the debug app and runs JVM unit tests on a GitHub-hosted runner. The first implementation PR must include the Gradle Wrapper and make this check pass.
- The first technical milestone is an offline-created order that survives an app restart, synchronizes exactly once, and appears on a second simulated tablet.
- Use fictional customer data in development. Keep secrets and local machine configuration out of Git.
