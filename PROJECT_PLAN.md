# Maison Rguig — order management app: project plan

**Status:** Development authorized. Product and stack decisions remain provisional where this plan marks them open; printer purchase and production hosting are not yet decided.

**Purpose of this document:** Describe the bakery's current requirements, a proposed product and technical design, the important unknowns, and the tests that would show whether the design works. A reviewer should challenge the proposal before development starts.

## 1. Context and objective

Maison Rguig is a bakery and pâtisserie in Oujda, Morocco. The client wants an internal tablet app for taking customer orders, coordinating production teams, recording payments, printing relevant information, and reviewing historical activity. The first deployment will use one tablet; later, several tablets must share the same orders.

The app is for bakery staff. Customers do not place orders or pay inside the app. The bakery may notify a customer when an order is ready, but the communication channel has not been chosen.

The word **commande** means an order in this document. **Pickup time** means the date and time when the customer is expected to collect it; the client described this as *date livraison*, but did not describe home delivery.

The public business name appears as "Maison Rguig"; the repository uses "Maison-Rguigue". Confirm the final branding with the client before designing printed material or the app icon.

## 2. Confirmed requirements

1. A manager or caissier can take a commande containing the customer's full name, telephone number, pickup date and time, and a description. The app records which staff member took it.
2. One commande can contain multiple articles. Each line has an article, quantity, and agreed price. Article-specific instructions should be possible.
3. A dashboard shows all commandes, today's commandes, upcoming commandes (including tomorrow), and completed/collected commandes.
4. Staff can manage a catalogue of articles.
5. Staff record whether and how the customer paid, including partial payment and cash/card. The app does not process a card transaction.
6. Customer details and order history are retained for later review or audit.
7. The app must connect to a thermal printer. Its model, connection type, and required document layouts are still unknown.
8. A commande created on one tablet becomes visible on other tablets.
9. A commande must be creatable when the internet is unavailable.
10. The production team responsible for an article should receive a task/alert and report when its work is done.
11. The bakery may notify the customer when the order is ready for pickup.
12. Staff roles: **Admin** (the person commissioning and managing the app), **Manager**, **Caissier**, and **Production team member** (employee assigned to a team). Both Manager and Caissier may take orders and assign their articles to teams. Confirm whether the bakery owner also needs an admin account.
13. During the first-tablet stage, the manager hands production work to the responsible team. A manual or printed handoff during an internet outage is acceptable.
14. For articles made for shop display and walk-in customers (*passage*), the manager creates a production request by choosing an article and entering its quantity. No customer or price is required. The responsible team receives the request and reports completion.
15. The planned tablets run Android. Their exact models and Android versions are not yet known.

## 3. Proposed product behavior

### 3.1 Order entry

- Search for an existing customer by telephone number, or create a new customer. Show likely matches to reduce duplicates.
- A manager or caissier selects one or more catalogue articles and can assign each article to a production team. Either role can enter an article that is not yet in the catalogue; whether this also creates a catalogue record is an open decision.
- For each line, record the article name, quantity, unit, agreed unit price, line total, production team, and instructions. Examples of instructions include cake inscription, flavor, size, decoration, or allergies; which fields deserve structure should be confirmed with staff.
- Display the order total and any deposit before saving. Store money in integer minor units (centimes), avoiding floating-point totals.
- Assign a stable UUID and a permanent, human-readable reference when the order is saved locally, including offline. A candidate format is a tablet code plus a durable per-tablet sequence (for example, `A-0147`). Register tablet codes centrally, never reuse one, and give a replacement tablet a new code. The reference must not change after synchronization.
- Keep a snapshot of each article's name and price on the order. Catalogue changes must not rewrite historical orders.

### 3.2 Production workflow

- Each catalogue article has a default responsible team. The manager or caissier taking the order can assign or override the team on each order line; later reassignment records the actor, old and new team, time, and reason.
- Do not assume every article needs an individual production task. Custom articles may need a task for each order line; standard articles may be better shown in a team production sheet grouped by production date. Articles that require no preparation must be supported. Observe the bakery's actual batch and night-shift workflow before selecting this model.
- Use one production work queue for customer orders and *passage* requests, with each work item carrying its source type. For custom work, a commande with articles for several teams can produce separate work items. Team members see only the work and instructions needed for their team. The way standard articles are aggregated into production sheets remains to be validated with staff.
- Proposed task states: **à faire → en préparation → terminé**. A manager can reopen or reassign a task, with the change recorded in the audit history.
- Keep the order lifecycle, production progress, and payment balance separate. Proposed lifecycle states are **confirmée**, **récupérée**, **annulée**, and **non récupérée**. Readiness is calculated from applicable production work, with a manager override and reason for exceptions such as early or partial handover. Confirm whether partial pickup actually occurs.
- When the work is complete, show **prête à récupérer** and let the manager notify the customer. Record who acknowledged the completion. Changing an article after preparation begins must create an explicit change alert or replacement ticket, with an acknowledgment; the exact procedure needs validation in the shop.
- In-app alerts and live queues update on connected tablets. A background push notification is a possible later requirement; it should not be assumed to work merely because the app has live data subscriptions.
- In the first deployment, the manager hands work directly to production. The app must make the order details available to the manager; a printed ticket is an optional aid once the printer and desired format are known. The team reports completion back to the manager, who records it on the tablet. When production tablets are introduced, the same work can appear in digital team queues with in-app alerts and direct team updates.

### 3.3 Dashboard and search

- Views: all, today, tomorrow/upcoming, ready for pickup, collected, cancelled, and pending synchronization.
- Opening an order shows its full details: customer and pickup information; every article, quantity, agreed price, instructions and assigned team; production status per article; payments and remaining balance; sync, print and notification status; and a chronological activity history. Production employees see only the details needed for their assigned work.
- Group orders by **pickup date and time**, with urgent or overdue orders clearly visible. Search by customer name, normalized telephone number, and order reference.
- Show an order's production progress and payment balance separately. A paid order can still be in preparation, and a ready order can still have an unpaid balance.
- For the first release, basic filters and CSV export are sufficient. Revenue analytics and accounting reports require separate definitions.

### 3.4 Payments and audit

- Store each recorded payment as a separate immutable transaction: amount, method (cash/card/other), timestamp, recorder, and optional note/reference. Corrections should be reversals or explicitly audited adjustments rather than silent overwrites.
- Calculate `balance_due = order_total - sum(valid payments)`. Confirm how refunds, discounts, cancellations, and overpayments should work.
- Keep a searchable, append-only activity history for each order. Record who took it, who assigned or reassigned each article, and who changed prices, production status, payments, pickup, printing, or customer notifications. Each event has an actor ID and role, tablet ID, event type, affected record, local action time, server receipt time when synchronized, and relevant before/after values or a reason. An offline event stays queued and retains its original actor and local time after sync. Corrections add new events instead of silently rewriting history. Manager and Admin can inspect the full order history; the Caissier sees the order and payment details needed at the counter; production staff see only their assigned work. Define export rights and retention with the bakery.
- Ask what the owner means by an audit. A daily payment summary by method and staff member, including deposits for future orders, is a candidate for the first release if cash control is the goal.

### 3.5 Printing and customer notification

- Treat printing as a separate module. Candidate outputs are a production ticket, customer order summary, and payment receipt. The client has not chosen these templates or said which actions trigger printing.
- Test the real printer with the actual tablet before finalizing the printing implementation. Bluetooth, USB, and network printers have different integration requirements.
- Saving an order must not depend on successful printing. If a job fails, retain its status for retry and make reprints distinguishable from the first print. Confirm whether tickets need Arabic names or inscriptions as well as French.
- When an order becomes ready, provide a manager-controlled **Notify customer** action and record whether it was sent. SMS, WhatsApp, and automatic delivery remain open choices. The first implementation should not assume a messaging provider or a WhatsApp Business account.
- A printed payment receipt is not automatically a legally compliant fiscal invoice. If invoices are required, gather the bakery's accounting requirements separately.

### 3.6 Production requests for shop display (*passage*)

The manager can request production of articles for the shop display without creating a customer commande. The form needs an article from the catalogue and a quantity; it does not ask for customer details or a price. The request goes to the article's responsible production team. In the first-tablet stage, the manager hands it to that team directly and records its completion. With production tablets, the request appears in the team's digital queue alongside customer-order work, clearly labeled as *passage*.

These requests are separate from customer commandes and do not contribute to order totals, payment balances, or customer history. The app does not yet need to track shop stock or walk-in sales. A requested completion date/time, urgency, and batching rules can be added after observing how the bakery plans daily production; they are not required input fields now.

## 4. Roles and access proposal

The home screen and actions depend on the signed-in staff member. A staff member who performs more than one job may be granted more than one role, with every action still attributed to that person. The Admin account belongs to the person managing the app; confirm who at the bakery receives business administration rights after handover.

| Capability | Admin | Manager | Caissier | Production team employee |
| --- | --- | --- | --- | --- |
| Manage users, roles, teams, and app settings | Yes | No | No | No |
| Manage catalogue and default team assignments | Yes | To confirm | No | No |
| Take orders and assign articles to teams | Yes | Yes | Yes | No |
| View complete customer orders and operational dashboard | Yes | Yes | Counter orders and payment views | Assigned work only |
| Reassign work or correct an order | Yes | Yes | To confirm | No |
| Create *passage* production requests | Yes | Yes | To confirm | No |
| Start and finish assigned production work | Yes | Yes | No | Yes |
| Record payments and view balances | Yes | Yes | Yes | No |
| View full order activity history | Yes | Yes | Counter actions relevant to the order | Assigned work only |
| Export customer, payment, or audit data | Yes | To confirm | No | No |

The Manager and Caissier both have a fast order-entry route. The Caissier can take an order, set its initial team assignments, record a deposit or later payment, and find an order for collection. Collection and payment are separate actions; a paid order may still be in production. The employee opens a team queue and acknowledges or completes only assigned tasks. Admin and Manager can inspect who took, assigned, changed, and completed an order.

Production APIs and local storage should contain only the work data that production staff need; hiding fields in the UI is insufficient. Each action should be attributable to a staff member and tablet. Because the first tablet may be shared, test a practical staff-switching method; a local PIN is a candidate, but its offline security and audit limits must be understood before selection.

## 5. Proposed data model

The exact schema will be designed after workflow validation. Candidate entities:

- `users`, `staff_roles`, `teams`, `team_memberships`: staff identities, one or more roles per person, and production team membership.
- `customers`: full name, normalized telephone number, optional notes, timestamps.
- `catalogue_items`: name, category, default price/unit, default production team, active flag; production mode and lead time if staff confirm that these are useful.
- `orders`: UUID, permanent local display reference, customer reference and contact snapshot, pickup local date, pickup local time, time-zone name, lifecycle state, order notes, staff ID of the person who took the order, creating tablet, timestamps, revision. The local date and time express the promised wall-clock pickup; a derived UTC instant can support reminders, but should not replace those fields. The local date and time express the promised wall-clock pickup; a derived UTC instant can support reminders, but should not replace those fields.
- `order_items`: order reference, catalogue reference when applicable, name/price snapshot, decimal quantity and unit, instructions, line total, assigned team and assigning staff ID; production date if the bakery schedules work separately from pickup.
- `work_items`: source type (`order_item` or `passage`), source reference, assigned team, work details needed by production, status, acknowledgment, timestamps. This table or its restricted read API must exclude customer phone numbers, order prices, and payments. How standard articles become a batch production sheet remains open.
- `payments`: order reference, signed amount or adjustment type, method, timestamp, recorder, reference/note.
- `audit_events`: immutable event ID, order or other entity ID, actor staff ID and role, tablet ID, event type, local action time, server receipt time, old/new values or reason where relevant, and command ID for deduplication. The order detail uses these events as a readable timeline. Server-side writes and their audit events are committed together.
- `customer_notifications`: intended channel, recipient, message type, status, timestamp, initiator.
- `print_jobs`: document type, order reference, target printer, result/status, attempts, timestamps, and reprint reason where needed.
- `shop_production_requests` and request lines: article, requested quantity/unit, responsible team, creator, status, and timestamps. They share the team work queue with customer-order work but have no customer or price fields. The exact task schema should follow the observed production workflow.
- `processed_commands`: unique command ID, payload hash, result, and timestamps for safe retries. A repeated ID with the same payload returns the recorded result; a repeated ID with different content is rejected.
- Local-only `outbox`: unsynchronized changes and retry metadata on each tablet.

Define exact money and quantity rounding rules. The tablet must calculate totals offline; the server must validate them without silently changing an agreed price or printed total. Payment balance and production readiness should have explicit, tested rules. Order creation and its lines/work items should reach the server atomically; a partially uploaded order must not appear as ready for production. Audit entries for server changes should be written in the same transaction as those changes.

## 6. Architecture proposal and alternatives

### Provisional recommendation: native Android app with a cloud backend

- **Client:** Kotlin and Jetpack Compose for a touch-friendly Android tablet UI. Android is the confirmed tablet platform; there is no current iPad requirement.
- **Local data:** Room over SQLite for the cached catalogue, orders, team work, and a durable outbox of changes made offline. Screens read local data so order entry works without a network connection.
- **Sync:** Save the new order, its permanent local reference, and its queued upload command in one Room transaction. The open app sends pending commands promptly and in dependency order; Android WorkManager retries later after outages or restarts. A rejected order blocks only dependent commands, such as its payment, while unrelated orders can continue.
- **Shared backend:** Supabase PostgreSQL for orders, payments, users, and audit data; Supabase Auth for staff. Expose only deliberately granted operations. Database functions are proposed for atomic order/payment commands, idempotency, and audit entries, with explicit permission and active-staff checks. Their default privileges and `security definer` behavior require review and negative access tests.
- **Live updates:** a private, authorized Broadcast signal can tell connected tablets that data changed, without sending customer or payment details. On reconnect or app restart, the tablet fetches the current database state; events alone are not the source of truth. Compare this with simpler Postgres Changes during the prototype.
- **Hardware:** a native Android printer adapter, chosen and tested against the real printer. The app's order-saving path must work even if printing fails.

This is a **candidate**, not a final sync implementation or printer choice. A small command outbox is the leading sync approach because the required offline writes are limited. A maintained offline synchronization library/service remains an option if the technical proof shows custom downloads or conflict handling are too costly. Neither choice removes the need to define atomic order writes, validation errors, and visible recovery for rejected commands. The latest stable `supabase-kt` release checked for this draft is **3.9.0**; version 4.0 is in alpha. Start the integration proof with the stable line, keep the SDK behind an app-owned interface, and reassess the version before implementation.

### Offline boundary

An offline tablet can save a new commande locally and show **pending sync**. The manager can hand the work to production manually, with a printed ticket if the agreed printer setup supports it. When the internet returns, the tablet uploads the order and downloads changes from other tablets. Other tablets cannot receive the new order through the cloud while the creating tablet remains disconnected; staff must continue the manual handoff during an outage. The app must make that sync state clear.

For the initial scope, **offline creation of new orders is required**. Offline payment recording, collection, and printing are strong operational candidates but are not yet confirmed. Editing existing lines or prices, cancellation, catalogue changes, and user administration may be restricted to online operation to reduce conflicts; confirm this with staff. Add-only payments can still be entered twice by people or exceed the balance across disconnected tablets, so they require duplicate warnings and reconciliation.

Sync safeguards to design and test:

- Client-generated command IDs, a server-side command record, and payload comparison for idempotent uploads. Automatic retries cannot create duplicate orders or payments; a repeated ID with changed content is an error. Manual re-entry still needs a warning for likely duplicate orders or *passage* requests.
- A visible status for locally saved, syncing, synced, and failed records. Never show a local save as though other tablets have received it.
- Server-side validation and atomic order creation. Prefer a command-level API or database function for a complete order, payment, or *passage* request, with its audit record in the same transaction. Revoke default function execution rights, grant only the intended entry points, and check the caller's current role and active status inside privileged operations. A privileged `security definer` function needs a fixed empty `search_path` and explicit schema names. Keep internal helpers outside the exposed API; any exposed view must use caller permissions (`security_invoker`) or remain inaccessible to tablet roles.
- A durable **needs attention** queue for rejected uploads. No rejected order should silently disappear or permanently block unrelated uploads.
- A defined policy for simultaneous edits and task updates, using revisions or another conflict mechanism rather than silent last-write-wins for payment and price changes.
- Recovery after app crash or device restart; queued orders must survive both.
- A clear warning that an order existing only on a lost or damaged tablet has not yet reached the shared backup.

### Alternatives worth reviewing

| Option | Potential advantage | Main concern to validate |
| --- | --- | --- |
| Kotlin + Compose + Room + Supabase (leading option) | One Android client language, direct hardware integration, structured local and server databases | Custom synchronization and Kotlin client integration need a proof |
| Flutter + Drift + Supabase | Cross-platform option with a mature Flutter client and typed local SQLite | Adds Dart and an Android bridge for any printer-specific native code; sync is still required |
| Flutter or Kotlin + Cloud Firestore | Built-in offline caching and write synchronization | Last-write-wins on conflicting document edits; offline transactions and audit/payment rules need careful design |
| On-site local server with cloud backup | Tablets on the shop Wi-Fi could communicate during internet outages | Hardware maintenance and recovery; the accepted manual handoff currently avoids this need |

Do not choose between these solely from a feature list. Test the actual printer, outage behavior, and two-tablet workflow first.

## 7. Security, reliability, and operations

- Require staff login and enforce permissions in the backend, not only by hiding UI controls. Restrict database rows, operations, and returned fields by role/team. Check current staff role and active status from server-side records for sensitive reads and writes; a role copied into a login token may be stale. Production devices should download only work items, with no customer or payment records unless explicitly needed.
- Keep customer and payment information off production screens where it is unnecessary. Protect local tablet data with device access controls and an appropriate local storage strategy.
- Define backup, restore, and export procedures. Test restoration rather than assuming that a backup exists.
- Write server audit entries transactionally for money changes, status changes, reassignment, and deletions/cancellations. Include the staff and device identity; note that offline staff identity depends on the local switching mechanism.
- Decide how tablets are enrolled, replaced, and signed out when a staff member leaves.
- Store the promised pickup as Oujda local date and time plus `Africa/Casablanca`, and use the local date for today/tomorrow lists. Keep device and server time-zone data current; an old Android tablet may still use the rules from before Morocco's September 2026 move to GMT year-round. Test the actual tablet's offset and date boundaries before launch. Do not hard-code a UTC offset.
- Define data retention and customer-contact rules with the business before launch.

## 8. Proposed screens

1. Login and tablet sync status.
2. Role-based home: Manager and Caissier have fast order entry; Manager sees today's, upcoming, ready, overdue, and production counts; Caissier sees orders and balances to collect; production employees see assigned tasks; Admin sees staff, configuration, and audit tools.
3. Order list with filters and search.
4. New/edit order form with customer lookup, multiple article lines, total, deposit, and pickup time.
5. Full order detail with customer and pickup information, every article and team assignment, production progress, payment balance and history, print and customer notification status, and a chronological actor-attributed activity timeline. Actions are shown only to authorized roles.
6. Team work queue and task detail with start/finish actions.
7. Catalogue and default team assignments.
8. Customer history and audit/export views (permissions limited by role).
9. Admin staff/team settings.
10. Shop production request form and list, labeled *passage*, with progress visible to the manager and responsible team.

Tablet UI should prioritize large touch targets, fast order entry, a legible production queue, and obvious offline/sync indicators. The supplied visual references suggest a calm beige/white/brown palette and large action cards; use them as visual direction, not as a requirement for a serverless app. Show only the actions relevant to the signed-in role rather than every feature on one screen. The working UI language is French; confirm whether Arabic is needed.

## 9. Delivery sequence and acceptance checks

### Discovery and technical proof

- Observe how a real order is taken, prepared, paid, collected, and corrected. Gather sample articles and order tickets without copying real customer data into development.
- Confirm team structure, catalogue units/prices, printer model, internet reliability, and notification channel.
- Prove printer connectivity and an offline-created order synchronizing to a second tablet. Compare sync implementation options.
- Verify the tablet model, Android version, local time-zone data, and that the selected Supabase Kotlin client works with staff Auth, atomic RPC calls, and private Realtime subscriptions.

### Initial release and first-tablet pilot

- Staff access, catalogue, customer lookup, order entry, dashboard, payment ledger, audit trail, offline order creation, synchronization, and agreed print template(s). With one counter tablet, the manager hands work to production and records its completion; printing can support the handoff if the agreed printer allows it.
- Shop production requests for *passage*: catalogue article plus quantity, assigned to a team, with completion tracked. No stock accounting or walk-in checkout is included.
- Pilot with the first tablet, then validate digital team queues and live alerts with at least two tablets before relying on them operationally. The data model should support team work from the start even if the first physical handoff uses paper.

### Later additions if requested

- Automatic customer messages, background push alerts, richer analytics/accounting exports, and additional print layouts. None is assumed to be part of the initial release without a defined workflow.

Minimum scenarios to demonstrate before launch:

1. A manager and a caissier can each take an order with multiple articles for different teams; each team sees only its assigned work. The order detail identifies who took the order and assigned each article.
2. The order becomes ready only after every active task is finished; it can then be collected.
3. A partial cash deposit plus a later card payment produces the correct balance and audit entries.
4. Tablet A creates an order offline, restarts, reconnects, and syncs exactly once; tablet B then sees it.
5. Failed sync and conflicting changes are visible and recoverable; no order disappears silently.
6. Role restrictions prevent production staff from viewing payments or exporting customer records. Manager and Admin can inspect the full actor-attributed order history; the Caissier can record payments and see the counter details needed for collection.
7. The actual printer produces the agreed ticket with readable accents and correct line/total values.
8. Historical orders retain their agreed prices after a catalogue price change.
9. A failed print does not lose an order; its job remains visible and can be retried without confusing a reprint with the original.
10. The same order upload repeated after a lost server response creates one order, and a rejected order remains visible for correction.
11. A *passage* request with an article and quantity reaches the correct team, can be marked complete, and never appears as a priced customer commande.
12. Saving a local order also saves its upload command atomically; killing and restarting the app leaves both intact.
13. Replaying a command returns the original result, while replaying its ID with changed data is rejected; a rejected order does not block unrelated orders.
14. A deactivated staff member cannot perform a new server action with an otherwise valid session. Production access to customer and payment data is denied through direct API calls as well as in the UI.
15. The real tablet displays pickup dates correctly with current `Africa/Casablanca` rules, including orders near midnight.
16. A previously signed-in tablet remains usable for permitted local work throughout a long outage and reconnects without silently losing its queued commands; a staff member deactivated while it was offline cannot submit new commands after reconnection.
17. A caissier takes an order and assigns two articles to different teams. The order detail shows the person who took it and each assignment; after a reassignment, both the old and new team remain visible in the chronological activity history.
18. On a shared tablet, actions by two different signed-in staff members remain attributed to the correct person and tablet after synchronization. Manager and Admin can review the full timeline, while a production employee cannot fetch customer, price, or payment history.

## 10. Open decisions for the bakery

**Operationally critical**

1. Which production teams exist? Which articles are made per order, in batches, or the night before? Can one article require several teams or sequential steps?
2. When the manager hands work to production, does the team need a printed ticket or is a verbal/direct handoff enough? How does the manager learn that it is finished? This can be specified with the printer workflow later.
3. What is the actual thermal printer model and connection type? What exactly must be printed, and when? Is more than one printer available or affordable?
4. Should payment recording and production status changes also work offline, or only new order creation?
5. Who can change an order after production has started, and how must the team be alerted?

**Business rules**

6. Are quantities always pieces, or also kilograms, trays, portions, or custom sizes?
7. Are discounts, refunds, cancellations, order deposits, and mixed payment methods needed at launch?
8. Should the catalogue have fixed prices, suggested prices, or prices always entered per order?
9. Which dashboard figures and audit exports does the owner actually need?
10. Should staff notify customers by SMS, WhatsApp, phone call, or another method? Should messages be manual or automatic?
11. Can the Caissier reassign work or edit an order after saving, create *passage* requests, or mark an order collected? Which staff roles may manage the catalogue, see all customer details, and export records?
12. Is French enough for the UI and printed ticket, or is Arabic also required?
13. What does "audit" mean to the owner: cash reconciliation, staff accountability, order history, or something else?
14. The user said they will be Admin. Does the bakery owner need a separate admin account, and who will manage access after handover?
15. For *passage* requests, should the manager optionally set a needed-by time or urgency, or is article plus quantity enough? Confirm this after staff try the simple form.
16. What tablet model and Android version will be used? The current Supabase Kotlin client requires Android API 26 or newer; confirm this on the actual device.
17. Who will maintain the app after handover, and what experience do they have with Kotlin/Android?

## 11. Request for Claude Code review

Please **critique this plan; do not implement it yet**. Focus on:

1. Missing or contradictory bakery workflows and data fields.
2. Offline and multi-tablet failure modes, especially duplicate uploads, edits, payments, and outage-time production alerts.
3. Whether the proposed data model and per-article team tasks are appropriate.
4. Security and audit gaps for customer and payment records.
5. Printer and notification assumptions that should be tested before choosing a stack.
6. A simpler or more reliable architecture, with its tradeoffs and what evidence would decide between options.
7. The smallest useful initial release and acceptance tests that would expose serious mistakes early.

Please separate **must fix before development**, **questions for the bakery**, and **later improvements**. State where the plan makes an assumption instead of a confirmed requirement.

## 12. Reference material

- [Maison Rguig public bakery listing](https://www.findglocal.com/MA/Oujda/106719294166984/Boulangerie%2C-Patisserie-Maison-RGUIG--Oujda-)
- [Flutter: local database guidance](https://docs.flutter.dev/data-and-backend/persistence/choose-a-database)
- [Flutter: Android platform integration](https://docs.flutter.dev/platform-integration/platform-channels)
- [Supabase: real-time database changes](https://supabase.com/docs/guides/realtime/postgres-changes)
- [Supabase: row-level security](https://supabase.com/docs/guides/database/postgres/row-level-security)
- [Android: Bluetooth permissions](https://developer.android.com/develop/connectivity/bluetooth/bt-permissions)
- [Android: Jetpack Compose](https://developer.android.com/develop/ui/compose)
- [Android: Room local database](https://developer.android.com/training/data-storage/room)
- [Android: persistent background work](https://developer.android.com/develop/background-work/background-tasks/persistent)
- [Supabase: Kotlin client status](https://supabase.com/changelog/supabase-kt-v4-alpha)
- [Supabase Kotlin releases](https://github.com/supabase/supabase-kt/releases)
- [Supabase: database function security](https://supabase.com/docs/guides/database/functions)
- [Supabase: authorized database Broadcast](https://supabase.com/docs/guides/realtime/subscribing-to-database-changes)
- [Firebase: offline data behavior](https://firebase.google.com/docs/firestore/manage-data/enable-offline)
- [PowerSync: upload error handling and rejected writes](https://docs.powersync.com/configuration/app-backend/client-side-integration)
- [IANA time-zone discussion for Morocco's 2026 change](https://lists.iana.org/hyperkitty/list/tz%40iana.org/thread/OICICWYCOLRJSRJWO5O2SU3AADR5GAUJ/)
