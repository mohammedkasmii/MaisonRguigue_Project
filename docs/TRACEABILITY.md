# Feature traceability: reference MVP 1.1.2 → our Kotlin app

Source studied: the full MVP package (requirements v1.1, README notes for 1.1, 1.1.1 and 1.1.2, all TypeScript and Kotlin source, tests, 204 screenshots in both orientations, 7 ticket samples, 6 Excel samples, verification reports).

**Before** = our app at `b730b82` (server-based, roles, catalogue). ❌ absent · ◐ partial · ✅ present.
**Decision**: *Same* = same behaviour as the MVP. *Changed* = deliberate difference, explained.

## 1. Where the MVP's documents and its 1.1.2 code disagree

| # | Documents (v1.1 requirements) | Code 1.1.2 | What we do |
|---|---|---|---|
| D1 | §5: five provisional statuses, changed by the staff | Three statuses. « Récupérée » computed from the date and written to the database at each load | **Owner decision:** three statuses, and only a confirmed staff action sets « Récupérée ». A past order stays « En attente » and is flagged « En retard » |
| D2 | §3: café period, no upper limit mentioned | Neither date can be after today (added in 1.1.1) | Same as the code: a period summary describes past deliveries |
| D3 | §3, §9: "delete" a café, outcome not decided | Removed from the daily list, history kept | Same as the code, plus « Remettre dans la liste » |
| D4 | §7: no backup or restore, by choice | None; Android backup disabled | **Owner decision:** local backup and restore, because the tablet holds the only copy |
| D5 | §3: extra orders from the daily list and the café page | Offered only while « Aujourd’hui » is selected | Same as the code; the date is always today |
| D6 | §2: a customer is created with the first order | Same; an existing number must be selected | Same |
| D7 | §4: shared phone numbers, let the staff choose | Choice between existing entries, but editing an entry can silently create a duplicate | Same choice; editing to a number already used asks for confirmation |
| D8 | §6: pickup date "highlighted" on tickets | Upper-case text only | Larger bold line |
| D9 | §7: totals consistent and numeric | Correct values, but placed under « Nom » (day) and « Récupération » (period) | Under « Prix (DH) » |
| D10 | §7: dates | Exported as text | Real Excel dates |
| D11 | §9: tests in the package, Jest and Android | Reports say 13 + 7 passed; we did not run them | Our own tests cover the same rules |

## 2. Screens and navigation

| ID | MVP behaviour | Before | Decision |
|---|---|---|---|
| S1 | Home: date, 4 counters for today, 7 shortcuts | ◐ | Same, plus « En retard » and backup warnings, and a « Sauvegarde » tile |
| S2 | New individual order: phone, last name, first name, date, details, price | ◐ | Same fields and order |
| S3 | Café orders: Today / Tomorrow, one card per active café | ❌ | Same |
| S4 | Extra café order | ❌ | Same |
| S5 | Batch summary | ❌ | Same, plus « Réimprimer les bons en échec » |
| S6 | Order page with actions and print results | ◐ | Same, plus « Marquer récupérée » and « Remettre en attente » |
| S7 | Edit order | ❌ | Same |
| S8 | Individual history with one search field | ◐ | Same; results come in pages, so it stays fast |
| S9 | Customers: list, search, order count | ❌ | Same |
| S10 | Customer page: details, edit, export, delete, history | ❌ | Same |
| S11 | Cafés: list, search, add | ❌ | Same |
| S12 | Café page: template, edit, remove, period history | ❌ | Same |
| S13 | Daily planning: any date, Today, Tomorrow, counters, café totals | ◐ | Same |
| S14 | Printer: mode, paired devices, paper width, cut, test ticket | ❌ | Same |
| S15 | Full-screen print result with ticket preview | ❌ | Same |
| S16 | After saving, « Retour » goes straight home | ❌ | Same |
| S17 | From a history, « Retour » keeps search, dates and position | ❌ | Same |
| S18 | Unsaved form: confirmation before leaving | ❌ | Same |
| S19 | Other café drafts are lost after saving one café (after a warning) | ❌ | **Changed:** they are kept, so no warning is needed |
| S20 | Two columns in landscape, stacked in portrait | ◐ | Same; the main button stays visible above the keyboard |
| S21 | Rotation keeps the form | ✅ | Kept, also after Android closes the app in the background |
| S22 | « Hors ligne » indicator | ◐ | Same; the release has no Internet permission |
| S23 | Loading, empty and database-error states with « Réessayer » | ◐ | Same |

## 3. Business rules

| ID | MVP behaviour | Before | Decision |
|---|---|---|---|
| R1 | One number sequence for all orders, never reused | ◐ | Same, also after a restore |
| R2 | Order and new customer saved in one transaction | ❌ | Same |
| R3 | Contact details copied onto the order | ✅ | Same |
| R4 | One usual order per café and day, enforced by the database | ❌ | Same |
| R5 | Unlimited extra orders, date fixed to today | ❌ | Same |
| R6 | Batch creates only the missing usual orders | ❌ | Same; one invalid café cancels the batch and is shown |
| R7 | Changing today's quantity never changes the template | ❌ | Same |
| R8 | Changing the template never changes saved orders | ❌ | Same |
| R9 | Editing keeps number, creation time and cancellation | ❌ | Same |
| R10 | Cancelling keeps the order and its price, excluded from totals | ❌ | Same |
| R11 | Deleting an order keeps the customer | ❌ | Same |
| R12 | Deleting a customer deletes their orders | ❌ | Same, with the number of orders in the confirmation |
| R13 | Saved before printing; a print failure never loses the order | ❌ | Same |
| R14 | Double tap cannot create two orders | ✅ | Same, also if the app is closed while saving |
| R15 | Today changes at midnight and on return to the app | ◐ | Same |
| R16 | « Récupérée » from the date | ✅ staff only | **Changed (owner):** staff action with confirmation, time recorded, correctable |
| R17 | Price in centimes, comma or point | ✅ | Same |
| R18 | +212, 00212 and 0 are the same number | ✅ | Same |

## 4. Validation and error paths

| ID | Case | MVP message | Decision |
|---|---|---|---|
| E1 | Missing name / first name | Dialog | Under the field |
| E2 | Invalid phone | Dialog | Under the field |
| E3 | Empty details | Dialog | Under the field |
| E4 | Invalid price | Dialog | Under the field |
| E5 | Known number not selected | Dialog | Under the field, with the matching customers |
| E6 | Pickup date has passed (form left open overnight) | Text, button disabled | Under the date |
| E7 | Café template empty | Dialog | Under the field |
| E8 | Usual order moved onto another one | Dialog | Message |
| E9 | Reversed or future period | Text, buttons disabled | Same |
| E10 | No result / empty lists | Text | Same |
| E11 | Printer off, missing, not paired, Bluetooth off, permission refused | Text per ticket | Same, saying what to do |
| E12 | Printer fails in the middle of a batch | Each ticket retried, up to 30 s each | **Changed:** the rest is marked not sent at once and can be reprinted together |
| E13 | Excel file cannot be written | Dialog | Message, incomplete file removed |
| E14 | File picker cancelled | Nothing | Same |
| E15 | Damaged, foreign or newer backup | — | Refused before anything changes |

## 5. Printed tickets

| ID | Ticket | Content | Decision |
|---|---|---|---|
| T1 | Customer | Shop, number, name, phone, saved at, status, pickup, details, total, thanks | Same |
| T2 | Laboratory | Shop, number, name, status, pickup, details. **No price or phone** | Same |
| T3 | Café, usual | As T1, « Habituelle », plus T2 | Same |
| T4 | Café, extra | As T1, « Supplémentaire », alone | Same |
| T5 | Café period | Every order with status and price, total without cancelled | Same |
| T6 | Day | Every order, then a total per café | Same |
| T7 | Test ticket | Accents and a long line | Same |
| T8 | Reprint both, customer only, or laboratory only | Dialog | Same |
| T9 | Accents printed as an image; 58 / 80 mm; optional cut | Yes | Same; needs the physical printer |

## 6. Excel exports

| ID | File | Decision |
|---|---|---|
| X1 | `Commande_<n>.xlsx` | Same, plus « Récupérée le » |
| X2 | `Client_<id>.xlsx`: details and history sheets | Same |
| X3 | `Planning_<date>.xlsx` with café totals | Same; total under the price |
| X4 | `Cafe_<id>_<start>_<end>.xlsx` | Same; total under the price |
| X5 | Phone as text, price as number, line breaks and accents kept | Same |

## 7. In our previous app, not in the new scope

Supabase sign-in, tablet enrollment, synchronization, staff PINs and roles, catalogue, production teams, *passage* requests, audit by person. They remain in Git history (`b730b82`). The `supabase/` folder is untouched and is not used by the app.
