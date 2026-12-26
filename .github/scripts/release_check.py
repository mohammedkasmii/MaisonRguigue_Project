"""Uses the release APK on an emulator the way the staff do, by the words on screen.

usage: release_check.py app.apk [--no-files]

Covers what tests on a computer cannot: installing, updating without losing data, a real
restart, rotation, Android's file picker, and restoring a backup after an uninstall.
All data is fictional.
"""
import io
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
import zipfile

PACKAGE = "com.maisonrguig.app"
APK = sys.argv[1]
WITH_FILES = "--no-files" not in sys.argv


def adb(*args, check=True, binary=False):
    result = subprocess.run(["adb", *args], capture_output=True, timeout=120)
    if check and result.returncode != 0:
        raise SystemExit(f"adb {args} failed: {result.stderr.decode(errors='replace')}")
    return result.stdout if binary else result.stdout.decode(errors="replace")


def nodes():
    for _ in range(8):
        out = adb("exec-out", "uiautomator", "dump", "/dev/tty", check=False)
        start, end = out.find("<?xml"), out.rfind("</hierarchy>")
        if start >= 0 and end > start:
            return list(ET.fromstring(out[start : end + 12].encode()).iter("node"))
        time.sleep(1)
    raise SystemExit("The screen could not be read.")


def words(node):
    return [node.get("text", ""), node.get("content-desc", ""), node.get("hint", "")]


def center(node):
    left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
    return (left + right) // 2, (top + bottom) // 2


def find(text, exact=True, last=False):
    match = (lambda w: w.lower() == text.lower()) if exact else (lambda w: text.lower() in w.lower())
    found = [n for n in nodes() if any(match(w) for w in words(n))]
    return (found[-1] if last else found[0]) if found else None


def fail(message):
    shown = [w for n in nodes() for w in words(n) if w]
    with open("failure.png", "wb") as file:
        file.write(adb("exec-out", "screencap", "-p", binary=True))
    print("On screen:", shown)
    print(adb("logcat", "-d", "-b", "crash"))
    raise SystemExit(f"FAILED: {message}")



def see(text, exact=False, seconds=25, scroll=False, last=False):
    deadline = time.time() + seconds
    while time.time() < deadline:
        node = find(text, exact, last)
        if node is not None:
            return node
        if scroll:
            # Upper half only: the keyboard may cover the rest.
            xs = [center(n) for n in nodes()[:1]][0]
            adb("shell", "input", "swipe", str(xs[0]), str(int(xs[1] * 0.9)), str(xs[0]), str(int(xs[1] * 0.4)), "300")
        time.sleep(0.7)
    fail(f"« {text} » is not on screen")


def tap(text, exact=True, scroll=True, last=False):
    x, y = center(see(text, exact, scroll=scroll, last=last))
    adb("shell", "input", "tap", str(x), str(y))
    time.sleep(1)


def write(label, value):
    tap(label)
    adb("shell", "input", "text", value.replace(" ", "%s"))
    time.sleep(0.5)


def back():
    adb("shell", "input", "keyevent", "4")
    time.sleep(1)


def launch():
    adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")


def stop():
    adb("shell", "am", "force-stop", PACKAGE)


def rotate(value):
    adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
    adb("shell", "settings", "put", "system", "user_rotation", str(value))
    time.sleep(3)


def step(message):
    print("OK:", message, flush=True)


def new_order(name, price, turn=False):
    tap("Nouvelle commande particulier")
    write("Téléphone", "0612345678" if name == "Tazi" else "0600000002")
    write("Nom", name)
    write("Prénom", "Ines")
    if turn:
        rotate(1)
        see(name, exact=True, scroll=True)
        rotate(0)
    write("Détails de la commande", "2 tartes")
    write("Prix total (DH)", price)
    tap("Valider et imprimer")
    see("Simulation : aperçu", scroll=True)


adb("install", APK)
launch()
see("Que souhaitez-vous faire", scroll=True)
step("installed and opened")

new_order("Tazi", "350.25", turn=True)
back()
see("Aucune sauvegarde")
step("order saved after a rotation, then back to the home screen")

stop()
launch()
tap("Historique particuliers")
see("Tazi Ines")
see("350,25 DH")
step("order kept after the app was stopped")

adb("install", "-r", APK)
launch()
tap("Historique particuliers")
see("Tazi Ines")
step("order kept after installing an update")
back()

if WITH_FILES:
    tap("Historique particuliers")
    tap("Tazi Ines", exact=False)
    tap("Exporter vers Excel")
    tap("Save")
    see("Commande_1.xlsx enregistré")
    tap("OK")
    workbook = adb("exec-out", "cat", "/sdcard/Download/Commande_1.xlsx", binary=True)
    sheet = zipfile.ZipFile(io.BytesIO(workbook)).read("xl/worksheets/sheet1.xml").decode()
    if "<v>350.25</v>" not in sheet or "Tazi" not in sheet:
        fail("The Excel file does not contain the order")
    step("Excel file written through Android's file picker")
    back()
    back()

    tap("Sauvegarde")
    tap("Enregistrer une sauvegarde")
    tap("Save")
    see("Sauvegarde enregistrée et vérifiée")
    tap("OK")
    step("backup written and verified")

    adb("uninstall", PACKAGE)
    adb("install", APK)
    launch()
    tap("Historique particuliers")
    see("Aucune commande trouvée")
    back()
    tap("Sauvegarde")
    tap("Choisir une sauvegarde")
    # The last match is the file name; the first is its preview button.
    tap("MaisonRguig_", exact=False, last=True)
    see("Remplacer toutes les données")
    tap("Remplacer")
    see("Données restaurées : 1 commande(s)")
    tap("OK")
    tap("Historique particuliers")
    see("Tazi Ines")
    step("everything restored after an uninstall")
    back()
    new_order("Alami", "80")
    see("Commande n°2")
    step("numbers continue after the restore")

crashes = adb("logcat", "-d", "-b", "crash")
if PACKAGE in crashes:
    print(crashes)
    raise SystemExit("FAILED: the app crashed")
log = adb("logcat", "-d")
if "Tazi" in log or "0612345678" in log:
    raise SystemExit("FAILED: customer data found in the Android log")
step("no crash, and no customer data in the Android log")
