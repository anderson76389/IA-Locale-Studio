"""Exercise the published APK's native workshop navigation on a clean emulator."""
import re
from pathlib import Path
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PACKAGE = "fr.ialocale.mobile"
DUMP = "/sdcard/ia-workshops.xml"


def adb(*args):
    return subprocess.check_output(["adb", *args], encoding="utf-8", timeout=35)


def view():
    adb("shell", "uiautomator", "dump", DUMP)
    root = ET.fromstring(adb("shell", "cat", DUMP))
    return {(node.get("text") or node.get("content-desc")): node.attrib for node in root.iter("node")
            if node.get("package") == PACKAGE and (node.get("text") or node.get("content-desc"))}


def capture(name):
    folder=Path("android-ui-screenshots")
    folder.mkdir(exist_ok=True)
    pixels=subprocess.check_output(["adb","exec-out","screencap","-p"],timeout=35)
    assert pixels.startswith(b"\x89PNG\r\n\x1a\n"), "Screenshot invalid"
    (folder/(name+".png")).write_bytes(pixels)


def require_visible(nodes, *labels):
    for name in labels:
        assert name in nodes, f"Missing visible control: {name}"
        left,top,right,bottom=map(int,re.findall(r"\d+",nodes[name]["bounds"]))
        assert right>left and bottom>top, f"Empty bounds: {name}"


def expect_workshop(active):
    inactive = "Code" if active == "Texte" else "Texte"
    for _ in range(5):
        nodes = view()
        if nodes.get(active, {}).get("selected") == "true":
            assert nodes[inactive]["selected"] == "false"
            assert all(nodes[name]["enabled"] == "true" for name in (active, inactive))
            return nodes
        time.sleep(0.5)
    raise AssertionError(f"Atelier {active} non sélectionné. Nœuds visibles : {list(nodes)}")


def tap(node):
    left, top, right, bottom = map(int, re.findall(r"\d+", node["bounds"]))
    adb("shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))


def confirm_dialog(label):
    # Material may uppercase action labels. Match the native positive action
    # and check its label before tapping, including destructive confirmations.
    for _ in range(5):
        nodes = view()
        for text, node in nodes.items():
            if node.get("resource-id") == "android:id/button1" and text.casefold() == label.casefold():
                tap(node)
                return
    raise AssertionError(f"Confirmation {label} introuvable : {list(nodes)}")


adb("install", sys.argv[1])
launch = adb("shell", "am", "start", "-W", "-a", "android.intent.action.MAIN",
    "-c", "android.intent.category.LAUNCHER", "-f", "0x10200000", "-n", f"{PACKAGE}/.MainActivity")
assert "Status: ok" in launch, launch
first = view()
assert "Claude" in first, "Le nom fixe Claude est absent"
require_visible(first,"Historique","Nouvelle discussion","Choisir un modèle ▾","Générer localement")
capture("01-chat-compact")
tap(first["Choisir un modèle ▾"])
sheet=view()
require_visible(sheet,"Importer un modèle GGUF","Bibliothèque Hugging Face","Tester hors ligne")
capture("02-modele")
adb("shell","input","keyevent","4")
tap(view()["Historique"])
drawer=view()
require_visible(drawer,"Texte","Code","Image","Vidéo","Musique","Nouvelle discussion","Paramètres")
capture("03-historique")
tap(drawer["Paramètres"])
settings=view()
require_visible(settings,"Paramètres","Retour","Modèles installés","Bibliothèque Hugging Face")
capture("04-parametres")
tap(settings["Retour"])
tap(view()["Historique"])
all_workshops = expect_workshop("Texte")
assert all(name in all_workshops for name in ("Texte","Code","Image","Vidéo","Musique")), "Ateliers masqués sur écran compact"
tap(all_workshops["Code"])
assert "Claude" in view(), "Le nom a disparu après changement d'atelier"
tap(view()["Historique"])
tap(expect_workshop("Code")["Texte"])
tap(view()["Historique"])
expect_workshop("Texte")
adb("shell", "input", "keyevent", "4")
print("PASS : installation, démarrage et sélection native Texte → Code → Texte")

import struct


def private(*args):
    return adb("shell", "run-as", PACKAGE, *args)


tap(view()["Choisir un modèle ▾"])
tap(view()["Bibliothèque Hugging Face"])
catalog = view()
require_visible(catalog,"Bibliothèque Hugging Face","Rechercher","SmolLM2-135M-Instruct")
capture("05-bibliotheque")
tap(next(node for text, node in catalog.items() if "SmolLM2-135M" in text))
confirm_dialog("Télécharger")
until = time.monotonic() + 300
while time.monotonic() < until:
    nodes = view()
    if "SmolLM2-135M-Instruct ▾" in nodes:
        break
    time.sleep(1)
else:
    raise AssertionError(f"Installation du modèle : {view()}")
print("PASS : téléchargement, vérification et sélection du GGUF dans le catalogue", flush=True)
adb("shell","wm","size","1080x2400")
adb("shell","wm","density","320")
time.sleep(2)
require_visible(view(),"Claude","Historique","Générer localement")
capture("06-chat-grand-ecran")
for category, ext in [("Image","png"),("Vidéo","mp4"),("Musique","wav")]:
    tap(view()["Historique"])
    tap(view()[category])
    nodes=view()
    model_button=next(node for node in nodes.values() if node.get("content-desc")=="Modèles locaux")
    tap(model_button)
    tap(view()["Tester hors ligne"])
    until=time.monotonic()+300
    while time.monotonic()<until:
        paths=private("find","files/creations","-name",f"creation.{ext}") if "creations" in private("ls","files") else ""
        if "Création enregistrée" in str(view()) and paths.strip():
            break
        if paths.strip() and private("ls","-l",paths.strip()).strip():
            # The status is below the fold on some emulator sizes. Wait for
            # workshop navigation to unlock after the file and history commit.
            if "Arrêter" not in view(): break
        time.sleep(1)
    else:raise AssertionError(f"{category} : {view()}")
    content=subprocess.check_output(["adb","exec-out","run-as",PACKAGE,"cat",paths.strip()])
    if ext=="png":
        assert content.startswith(b"\x89PNG") and struct.unpack(">II",content[16:24])==(768,768)
    elif ext=="mp4":
        assert b"ftyp" in content[:40] and b"moov" in content and b"avc1" in content
    else:
        assert content[:4]==b"RIFF" and content[8:12]==b"WAVE" and len(content)>10000
    print("PASS génération GGUF réelle",category,len(content),"octets",flush=True)

# Reopen the generated music from a filtered history after starting a fresh chat.
tap(view()["Historique"])
tap(view()["Nouvelle discussion"])
tap(view()["Historique"])
search = view()["Rechercher une discussion"]
tap(search)
adb("shell", "input", "text", "introuvable")
assert "Aucun résultat" in view()
adb("shell", "input", "keyevent", *(["67"] * len("introuvable")))
tap(view()["Une mélodie au piano"])
assert "Exporter la création" in view()
print("PASS : recherche, nouvelle discussion et reprise de la création")


def open_workshop(name):
    tap(view()["Historique"])
    tap(view()[name])


def enter_prompt(text):
    editor = next(node for node in view().values()
                  if node["class"] == "android.widget.EditText")
    tap(editor)
    adb("shell", "input", "text", text.replace(" ", "%s"))
    adb("shell", "input", "keyevent", "4")


def generate_reply(question):
    enter_prompt(question)
    tap(view()["Générer localement"])
    until = time.monotonic() + 300
    while time.monotonic() < until:
        nodes = view()
        # The response follows the bottom of the chat; long replies can
        # move the question above the viewport. The history test below
        # verifies the actual saved question and reopens the discussion.
        if "Arrêter" not in nodes and "Générer localement" in nodes:
            if any(node.get("class") == "android.widget.EditText" and text != question
                   for text, node in nodes.items()):
                return
        time.sleep(1)
    raise AssertionError(f"Demande sans réponse : {question} : {view()}")


for category, question in [("Texte", "Reply with OK"), ("Code", "Print 42 in Python")]:
    open_workshop(category)
    generate_reply(question)
    tap(view()["Historique"])
    nodes = expect_workshop(category)
    tap(nodes[question])
    assert question in view()
    print("PASS : envoi et reprise", category, flush=True)

stream_log=adb("logcat","-d","-s","ClaudeNative:D","ClaudeUI:D")
assert "first response snapshot" in stream_log, "Native streaming callback missing"
assert "response displayed progressively" in stream_log, "UI never consumed a response snapshot"
print("PASS : snapshots natifs affichés par l'interface")
for line in stream_log.splitlines():
    if "model cache" in line or "model load" in line:
        print(line)
# Report the emulator's real frame and memory observations, without
# pretending they establish 120 Hz on physical hardware.
print(adb("shell","dumpsys","gfxinfo",PACKAGE).split("View hierarchy:")[0][-12000:])
print(adb("shell","dumpsys","meminfo",PACKAGE)[-10000:])

enter_prompt("Brouillon mobile")
# A background process kill retains the task, like Android reclaiming memory.
adb("shell", "input", "keyevent", "3")
time.sleep(2)
adb("shell", "am", "kill", PACKAGE)
pid = subprocess.run(["adb", "shell", "pidof", PACKAGE], capture_output=True, text=True)
assert pid.returncode == 1 and not pid.stdout.strip(), pid
adb("shell", "am", "start", "-W", "-a", "android.intent.action.MAIN",
    "-c", "android.intent.category.LAUNCHER", "-f", "0x10200000", "-n", f"{PACKAGE}/.MainActivity")
restored = view()
assert "Brouillon mobile" in restored and "Print 42 in Python" in restored, restored
print("PASS : discussion et brouillon restaurés après arrêt du processus")

tap(view()["Historique"])
item = view()["Print 42 in Python"]
left, top, right, bottom = map(int, re.findall(r"\d+", item["bounds"]))
x, y = str((left + right) // 2), str((top + bottom) // 2)
adb("shell", "input", "swipe", x, y, x, y, "800")
confirm_dialog("Supprimer")
assert "Aucune discussion dans cet atelier" in view()
print("PASS : suppression de la discussion de test")
