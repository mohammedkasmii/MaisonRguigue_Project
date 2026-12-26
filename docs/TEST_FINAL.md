# Final test

Fictional data only. Part A runs on a Mac emulator (about 40 minutes). Part B needs the bakery's tablet and printer.

**Report for each step:** ✅, or ❌ with a screenshot and what you did just before.

## A. Mac emulator

### Preparation

1. In Android Studio's Device Manager, create a **Pixel Tablet** with API 35 or newer.
2. Install the signed APK you received, not a build from Android Studio: `adb install MaisonRguig-1.0.0.apk`
3. Turn on **airplane mode** and leave it on until the end.

### Orders

| # | Do this | Expected |
|---|---|---|
| 1 | Open « Maison Rguig » | Home screen, counters at 0, « Hors ligne ». No sign-in, no PIN |
| 2 | « Nouvelle commande particulier » → « Valider et imprimer » without typing | Each missing field says what is wrong. Nothing is saved |
| 3 | Type phone `0612345678`, name `Tazi`, first name `Inès`, details on two lines, price `350,25`. **Rotate the tablet twice** | Everything you typed is still there |
| 4 | Tap « Retour » | It asks before losing the draft. Choose « Continuer la saisie » |
| 5 | « Valider et imprimer », tapping twice quickly | One order, n°1. Two tickets « Simulation ». « Retour » goes to the home screen |
| 6 | New order: type `0612` | Inès Tazi is suggested. Select her, choose « Demain », save: n°2 |
| 7 | New order: type the full `+212 612 345 678`, another name | It asks you to select the existing customer |
| 8 | Open n°1 → « Modifier », price `400` → save. « Imprimer / réimprimer » → « Bon laboratoire » | 400,00 DH. Only the laboratory ticket, **without price or phone** |
| 9 | n°1 → « Annuler la commande », then « Remettre en attente » | Each asks first. A cancelled order stays visible |

### Collection

| # | Do this | Expected |
|---|---|---|
| 10 | Edit n°1 and set the pickup date to **yesterday** | « En retard », still not collected. The home screen shows « 1 commande en retard » |
| 11 | Close the app completely and reopen it | Still « En retard »: the date never collects an order |
| 12 | Tap the red card → « Marquer récupérée » → « Oui, récupérée » | Collected, with the time on its page. The card disappears |

### Cafés

| # | Do this | Expected |
|---|---|---|
| 13 | « Gestion des cafés » → add `Café Atlas` and `Café Jardin`, each with a usual order and price | Both are in the list |
| 14 | « Commandes cafés »: change Atlas's quantity only for today. Rotate | The change is kept and shown as « pour ce jour seulement » |
| 15 | « Tout valider et imprimer (2) » | Summary with 2 orders and the total |
| 16 | Return to « Commandes cafés » | « 0 à valider · 2 enregistrée(s) »: no way to create them twice |
| 17 | « Demain » | Both to validate, with the **original** usual order |
| 18 | « Aujourd'hui » → add **two** extra orders to Atlas | Both saved. One ticket each, no laboratory ticket |
| 19 | « Gestion des cafés » → Atlas: period from yesterday to today | Three orders and the right total. Cancel one: the total goes down |
| 20 | On that page: « Imprimer le récapitulatif », then choose a start date after the end date | One ticket with the same total. Then a clear message, and buttons disabled |

### Lists, Excel, printer

| # | Do this | Expected |
|---|---|---|
| 21 | « Commandes du jour »: Aujourd'hui, Demain, another date. Print the summary | Counters, total per café, orders. One continuous ticket |
| 22 | « Historique particuliers »: search `tazi`, `0612`, then `1`. Open a result → « Retour » | Found each time. The search is still there |
| 23 | Export an order, a customer, a day, and a café period. Open them in Excel or Numbers | Accents and line breaks correct. Phones keep their 0. Prices and totals are numbers in the same column |
| 24 | « Imprimante » → « Simuler un échec partiel », then create an order | The order is saved, one ticket failed. « Réimprimer ce bon » works after returning to « Simulation » |

### Backup: the most important part

| # | Do this | Expected |
|---|---|---|
| 25 | « Sauvegarde » → « Choisir le dossier » → create a folder in Documents | « Sauvegarde enregistrée et vérifiée » |
| 26 | « Enregistrer une sauvegarde » → Downloads | Saved. Note the number of orders |
| 27 | **Uninstall the app**, install the same APK, open it | Empty app |
| 28 | « Sauvegarde » → « Choisir une sauvegarde » → a photo or another file | Refused. Nothing changes |
| 29 | Choose the backup from step 26 | Its date and counts are shown, then everything is back after « Remplacer » |
| 30 | Create an order | Its number continues after the last one |
| 31 | Install the same APK again: `adb install -r …` | All data still there |
| 32 | Go through every screen in portrait, then in landscape | Nothing cut off or unreachable, also with the keyboard open |

## B. Real tablet and printer (not verified yet)

Nothing below has been proven on hardware.

| # | Check |
|---|---|
| 1 | The tablet's Android version is 8.0 or newer, and the signed APK installs |
| 2 | Pair the printer in Android's settings, then « Imprimante » → « Lister les appareils appairés » → select it |
| 3 | Choose the paper width and send the test ticket: accents, long lines, nothing cut at the right edge |
| 4 | The cut works, or turn it off if the printer has no cutter |
| 5 | Print an order, a batch of 10 cafés, and a long day summary: nothing missing at the end of any ticket |
| 6 | Printer off, out of paper, out of range, or turned off during a batch: the order stays saved, the message is clear, and missing tickets can be reprinted |
| 7 | **Out of paper may not be detected**: the app only knows that data was sent. Check the paper |
| 8 | Leave the tablet on overnight: the new day appears by itself |
| 9 | Back up to the real USB key or SD card, then restore that file on another device |
| 10 | One hour of real use by the staff, with fictional orders |
