# Maison Rguig: project plan (offline single-tablet version)

Revised 26 December 2026. This replaces the earlier multi-tablet plan, which remains in Git history (`b730b82`).

## 1. Goal

One Android tablet replaces the paper order slips of a bakery. The salesperson records advance orders, prepares the regular café orders, prints tickets, follows collections, and exports to Excel. **No server, account, or Internet connection is used.**

## 2. Decisions that take priority

1. One tablet only.
2. No server for normal use: no Supabase, enrollment, synchronization, or staff PIN in the delivered app.
3. An order is « Récupérée » **only after staff confirm it**. A past date never changes a status; it only shows « En retard ».
4. An order is saved before anything is printed.
5. The tablet holds the only copy of the data, so backup and restore are part of the product.
6. One release APK, with a stable package ID and a private key kept outside the repository.
7. All data so far is fictional. No migration from earlier apps is needed.

The reference MVP's documents are evidence, not approval. Every feature, and each place where its documents and code disagree, is in [docs/TRACEABILITY.md](docs/TRACEABILITY.md).

## 3. Scope

| Included | Not included |
|---|---|
| Individual orders: free text and one total price | Product catalogue, stock |
| Customer directory and history | Payments, deposits, debts |
| Cafés, usual templates, today/tomorrow, batch, extra orders | User accounts, roles, PIN |
| Edit, cancel, delete, collect, correct a mistake | Several tablets, remote access |
| Search, daily planning, café period summaries | Customer messages |
| Tickets, selective reprinting, simulation, Bluetooth | Shop logo and branding settings |
| Excel exports, backup and restore | Cash register |

## 4. Architecture

Kotlin, Jetpack Compose, Room. No network library and no Internet permission.

| Package | Responsibility |
|---|---|
| `orders` | Model, validation, Room database, `OrderRepository` (every write is one transaction) |
| `tickets` | Ticket text, image rendering, print queue, simulation, Bluetooth |
| `exports` | Excel file writer and the four exports |
| `backup` | Backup format, folder, automatic backup, restore |
| `ui` | Screens and navigation |

- **Order number:** `AUTOINCREMENT`, so a deleted number is never given again. A restore continues after the highest number issued on this tablet or in the backup.
- **One usual order per café and day:** a unique key in the database, not only a check on screen.
- **Printing** runs on its own thread. A printer that does not answer never delays saving an order.
- **Status** is stored only by a staff action.
- **Privacy:** nothing is logged; Android's cloud backup is disabled; error messages never contain customer data.

## 5. Backup and restore

- A backup is one `.mrbackup` file: all customers, cafés and orders, with a checksum.
- **Automatic:** the staff choose a folder once. The app then writes a backup there when it opens and when it is left, if something changed (at most every 30 minutes). It keeps the 5 newest and the last one of each of the 30 most recent days.
- **Manual:** « Enregistrer une sauvegarde » saves a file wherever the staff choose.
- A backup counts only after it was read back and compared.
- **Restore** checks the whole file first, shows its date and content, asks for confirmation, then replaces everything in one transaction. The replaced data is kept on the tablet and can be brought back.
- The home screen warns when there is no backup, when the last one failed, or when it is over a day old and something changed.

**Limits.** A folder on the tablet's own storage survives an uninstall but not a lost or broken tablet: use a USB key or SD card, or copy the file elsewhere regularly. Backup files are not encrypted: they contain names and phone numbers and must be stored safely. The app must be opened for automatic backups to run.

## 6. Milestones

| # | Content | Done when |
|---|---|---|
| 1 | Scope, traceability, offline core (data, tickets, printing, Excel, backup) | Core tests pass |
| 2 | All screens; server, sync and PIN code removed | Screen tests pass in both orientations |
| 3 | Release build, emulator tests, handover documents | Emulator tests pass on the release APK |
| 4 | Real tablet and printer | Checklist in `docs/TEST_FINAL.md` completed |

## 7. Still open

1. Printer model. Bluetooth printing is written but **unproven until tried on the real printer**.
2. Tablet model and Android version (minimum Android 8.0).
3. Where backups go (USB key, SD card, computer) and who checks them.
4. Whether backup files must be password-protected.
5. Whether deleting or restoring should need a code. There is none today, only a confirmation.
6. Official logo and colours.
