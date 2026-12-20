# Maison Rguig

Internal Android tablet app for bakery customer orders and shop production requests (*passage*).

The reviewed product scope, architecture proposal, open questions, and acceptance checks are in [PROJECT_PLAN.md](PROJECT_PLAN.md). The planned client stack is Kotlin, Jetpack Compose, Room, and WorkManager; the shared backend is Supabase PostgreSQL. Printer integration remains dependent on testing the actual hardware.

## Development workflow

- Claude Code implements the app in focused changes on feature branches.
- Codex reviews the changes against `PROJECT_PLAN.md` before they are merged.
- The first technical milestone is an offline-created order that survives an app restart, synchronizes exactly once, and appears on a second simulated tablet.
- Use fictional customer data in development. Keep secrets and local machine configuration out of Git.
