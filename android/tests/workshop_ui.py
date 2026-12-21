"""Exercise the published APK's native workshop navigation on a clean emulator."""
import re
import csv
import hashlib
import os
import json
from pathlib import Path
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from personalization_ui import scroll_find, check_themes, check_webui

PACKAGE = "fr.ialocale.mobile"
DUMP = "/sdcard/ia-workshops.xml"


def adb(*args):
    return subprocess.check_output(["adb", *args], encoding="utf-8", timeout=35)


def view():
    adb("shell", "uiautomator", "dump", DUMP)
    root = ET.fromstring(adb("shell", "cat", DUMP))
    return {(node.get("text") or node.get("content-desc")): node.attrib for node in root.iter("node")
            if node.get("package") == PACKAGE and (node.get("text") or node.get("content-desc"))}


def wait_visible(*labels, timeout=35, startup=False):
    deadline=time.monotonic()+timeout
    while time.monotonic()<deadline:
        nodes=view()
        if startup and not nodes:
            recover_launcher_anr()
        if all(label in nodes for label in labels):
            return nodes
        time.sleep(0.25)
    raise AssertionError(f"Contrôles non visibles : {labels} ; présents : {list(nodes)}")


METRICS=Path("android-ui-metrics")
METRICS.mkdir(exist_ok=True)
measurements={}
def reset_frames():
    adb("shell","dumpsys","gfxinfo",PACKAGE,"reset")


def record_phase(name):
    gfx=adb("shell","dumpsys","gfxinfo",PACKAGE,"framestats")
    mem=adb("shell","dumpsys","meminfo",PACKAGE)
    (METRICS/(name+"-frames.txt")).write_text(gfx,encoding="utf-8")
    (METRICS/(name+"-memory.txt")).write_text(mem,encoding="utf-8")
    total=re.search(r"Total frames rendered:\s*(\d+)",gfx)
    jank=re.search(r"Janky frames:\s*(\d+)\s*\(([\d.]+)%\)",gfx)
    pss=re.search(r"TOTAL PSS:\s*(\d+)",mem)
    result={"frames":int(total.group(1)) if total else None,
            "janky_frames":int(jank.group(1)) if jank else None,
            "janky_percent":float(jank.group(2)) if jank else None,
            "pss_kib":int(pss.group(1)) if pss else None}
    for key,label in (("median_ms","50th percentile"),("p90_ms","90th percentile"),
                      ("p95_ms","95th percentile"),("p99_ms","99th percentile"),
                      ("slow_ui","Number Slow UI thread"),("slow_draw","Number Slow issue draw commands"),
                      ("high_input_latency","Number High input latency")):
        metric=re.search(r"^"+re.escape(label)+r":\s*(\d+)",gfx,re.MULTILINE)
        result[key]=int(metric.group(1)) if metric else None
    if result["frames"] is not None and result["janky_frames"] is not None:
        assert 0<=result["janky_frames"]<=result["frames"], result
    # gfxinfo rounds its histogram to integer milliseconds. Supplement it with
    # raw frame deadlines, without changing Android's reported jank counters.
    blocks=gfx.split("---PROFILEDATA---")
    late=[]
    intervals=[]
    for block in blocks[1::2]:
        previous=None
        for row in csv.DictReader(block.strip().splitlines()):
            if row.get("Flags")!="0" or not row.get("FrameDeadline"):continue
            due=int(row["FrameDeadline"])
            start=int(row["IntendedVsync"])
            done=int(row["FrameCompleted"])
            if due>start and start<=done<2**63-1:
                late.append(max(0,done-due)/1e6)
                if previous is not None and start>previous:intervals.append((start-previous)/1e6)
                previous=start
    if intervals:
        result["vsync_gap_p95_ms"]=round(sorted(intervals)[(95*len(intervals)-1)//100],3)
        result["vsync_gaps_over_25ms"]=sum(v>25 for v in intervals)
        result["vsync_intervals"]=len(intervals)
    if late:
        result["raw_sample"]=len(late)
        result["overrun_p95_ms"]=round(sorted(late)[(95*len(late)-1)//100],3)
        result["overrun_gt_16_67ms"]=sum(v>1000/60 for v in late)
    measurements[name]=result
    (METRICS/"summary.json").write_text(json.dumps({
        "environment":"Android x86_64 emulator; UI automation adds overhead; no physical FPS certification",
        "phases":measurements},indent=2),encoding="utf-8")
    print("METRICS",name,json.dumps(result),flush=True)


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


# Preserve diagnostic evidence even for a failure on the first frame.
# UI automation must wait for the real content, not only ActivityManager's
# launch acknowledgement (which may precede the splash-screen exit).
def report_failure(exc_type,exc_value,tb):
    try:
        capture("00-echec")
    except Exception as capture_error:
        print("Screenshot unavailable:",capture_error,flush=True)
    for name,args in [
        ("crash",("logcat","-b","crash","-d")),
        ("activity",("shell","dumpsys","activity","activities")),
        ("ui",("logcat","-d","-s","ClaudeUI:D","ClaudeNative:D","AndroidRuntime:E")),
    ]:
        try:
            content=adb(*args)
            (METRICS/(name+"-failure.txt")).write_text(content,encoding="utf-8")
            print("DIAGNOSTIC",name,content[-12000:],flush=True)
        except Exception as diagnostic_error:
            print("Diagnostic unavailable:",name,diagnostic_error,flush=True)
    try:
        print("DIAGNOSTIC visible nodes:",view(),flush=True)
    except Exception:
        pass
    sys.__excepthook__(exc_type,exc_value,tb)

def recover_launcher_anr():
    # A cold Google APIs image can put a Pixel Launcher ANR over the
    # freshly launched activity. Only acknowledge that exact system
    # window, only on the disposable CI emulator. Never dismiss app ANRs.
    if os.environ.get("GITHUB_ACTIONS")!="true" or not any(
            adb("shell","getprop",key).strip()=="1" for key in ("ro.kernel.qemu","ro.boot.qemu")):
        return
    launcher="com.google.android.apps.nexuslauncher"
    for _ in range(3):
        windows=adb("shell","dumpsys","window")
        focus=next((line for line in windows.splitlines() if "mCurrentFocus=" in line),"")
        if "Application Not Responding: "+launcher+"}" not in focus:
            return
        print("CI: Pixel Launcher ANR on emulator startup",flush=True)
        adb("shell","am","force-stop",launcher)
        time.sleep(2)


sys.excepthook=report_failure
adb("install", sys.argv[1])
adb("logcat","-c")
launch = adb("shell", "am", "start", "-W", "-a", "android.intent.action.MAIN",
    "-c", "android.intent.category.LAUNCHER", "-f", "0x10200000", "-n", f"{PACKAGE}/.MainActivity")
assert "Status: ok" in launch, launch
print("Activity start:",launch,flush=True)
first=wait_visible("Claude","Historique","Nouvelle discussion","Choisir un modèle ▾","Générer localement",timeout=45,startup=True)
require_visible(first,"Claude","Historique","Nouvelle discussion","Choisir un modèle ▾","Générer localement")
capture("00-demarrage")
print("PASS: cold launch and all native chat controls visible",flush=True)
tap(first["Claude"])
modes=wait_visible("Changer d’atelier","Texte","Code","Image","Vidéo","Musique")
capture("00-ateliers")
tap(modes["Code"])
tap(wait_visible("Claude","Code","Qu'allons-nous coder ?")["Claude"])
tap(wait_visible("Changer d’atelier","Texte")["Texte"])
first=wait_visible("Historique","Texte","Comment puis-je t’aider ?","Organiser une semaine")
print("PASS: direct workshop picker and contextual suggestions",flush=True)
# Only actual offers occupy the home screen. The current build is
# newer than the last published release during CI.
assert "Vérifier les mises à jour" not in first,first
assert "Mises à jour" not in first,first
assert "Mise à jour disponible" not in first,first
# Inspect actual metadata lookup in Settings, not via a permanently pinned banner.
tap(first["Historique"])
tap(wait_visible("Paramètres")["Paramètres"])
tap(scroll_find("Mises à jour"))
tap(wait_visible("Rechercher une mise à jour")["Rechercher une mise à jour"])
deadline=time.monotonic()+70
result=""
while time.monotonic()<deadline:
    rows=view()
    result=next((x for x in rows if " · à jour" in x or "Recherche indisponible" in x or "Hors ligne · rechercher plus tard" in x or x.endswith(" disponible") and x.startswith("Claude ")),"")
    if result:break
    time.sleep(.5)
assert result,"No visible result or explicit failure after metadata lookup"
tap(wait_visible("Retour")["Retour"])
tap(wait_visible("Paramètres","Retour")["Retour"])
first=wait_visible("Historique","Choisir un modèle ▾")
assert "Vérifier les mises à jour" not in first
print("PASS: live update check in settings, no permanent banner:",result,flush=True)
capture("01-chat-compact")

def display_size():
    return tuple(map(int,re.findall(r"(\d+)x(\d+)",adb("shell","wm","size"))[-1]))

def swipe_across(direction,y_fraction=.35,from_edge=False):
    width,height=display_size()
    left=int(width*(.10 if from_edge else .20));right=int(width*.80)
    x1,x2=(left,right) if direction>0 else (right,left)
    y=int(height*y_fraction)
    adb("shell","input","swipe",str(x1),str(y),str(x2),str(y),"280")

def put_draft(value):
    editor=next(node for node in view().values() if node["class"]=="android.widget.EditText")
    tap(editor)
    adb("shell","input","text",value.replace(" ","%s"))
    adb("shell","input","keyevent","4")

# The chat uses the current display dimensions, not a centered narrow phone
# canvas. Keep controls clear of the actual status and navigation bars.
width,height=display_size()
l,t,r,b=map(int,re.findall(r"\d+",first["Historique"]["bounds"]))
assert l<=width*.10 and t<height*.12,first
l,t,r,b=map(int,re.findall(r"\d+",first["Nouvelle discussion"]["bounds"]))
assert r>=width*.90,first
l,t,r,b=map(int,re.findall(r"\d+",first["Générer localement"]["bounds"]))
assert r>=width*.88 and b>height*.80 and b<=height,first
# A short horizontal drag must visibly move the current content, then
# return to the same section without committing a navigation.
adb("logcat","-c")
density=int(re.findall(r"\d+",adb("shell","wm","density"))[-1])
distance=round(45*density/160)
x=int(width*.70);y=int(height*.35)
adb("shell","input","swipe",str(x),str(y),str(x-distance),str(y),"380")
wait_visible("Texte","Comment puis-je t’aider ?")
assert "Code" not in view()
gesture_log=adb("logcat","-d","-s","ClaudeUI:D")
assert re.search(r"touch-drag workshop translation=-[1-9]\d*",gesture_log),gesture_log
assert "touch-drag cancelled" in gesture_log,gesture_log
print("PASS: short tactile displacement and rollback without changing the workshop",flush=True)
put_draft("Brouillon Texte")
swipe_across(-1)
wait_visible("Code","Qu'allons-nous coder ?")
assert "Brouillon Texte" not in view()
put_draft("Brouillon Code")
swipe_across(-1)
wait_visible("Image","Imagine ton illustration")
swipe_across(-1)
wait_visible("Vidéo","Crée une scène animée")
swipe_across(-1)
wait_visible("Musique","Compose une mélodie")
swipe_across(-1)
wait_visible("Musique")
swipe_across(1)
wait_visible("Vidéo")
swipe_across(1)
wait_visible("Image")
swipe_across(1)
wait_visible("Code","Brouillon Code")
tap(view()["Nouvelle discussion"])
swipe_across(1)
wait_visible("Texte","Brouillon Texte")
tap(view()["Nouvelle discussion"])
width,height=display_size()
adb("shell","input","swipe",str(width//2),str(int(height*.30)),str(width//2),str(int(height*.65)),"350")
wait_visible("Texte")
assert "Conversations" not in view()
swipe_across(1,from_edge=True)
wait_visible("Conversations","Paramètres")
capture("16-tiroir-horizontal")
# Use coordinates within the drawer, not the underlying screen.
adb("shell","input","swipe",str(int(width*.57)),str(int(height*.60)),str(int(width*.13)),str(int(height*.60)),"280")
wait_visible("Claude","Historique","Générer localement")
assert "Conversations" not in view()
gesture_log=adb("logcat","-d","-s","ClaudeUI:D")
assert re.search(r"touch-drag drawer-open offset=[1-9]\d* width=[1-9]\d*",gesture_log),gesture_log
assert re.search(r"touch-drag drawer-close translation=-[1-9]\d*",gesture_log),gesture_log
# System back also closes the same existing panel, without exiting Claude.
tap(view()["Historique"])
wait_visible("Conversations","Paramètres")
adb("shell","input","keyevent","4")
wait_visible("Claude","Historique","Générer localement")
assert "Conversations" not in view()
print("PASS: finger-tracked drawer open/close, cancellation, system back, preserved independent drafts and vertical scroll",flush=True)

tap(view()["Joindre un document, une image ou un audio"])
menu=wait_visible("Ajouter à la discussion","Appareil photo","Photos","Fichiers","Audio et vidéo","Coller du texte")
capture("17-menu-pieces-jointes")
tap(menu["Fichiers"])
deadline=time.monotonic()+15
picker=False
while time.monotonic()<deadline:
    activities=adb("shell","dumpsys","activity","activities")
    if any("documentsui" in l.lower() for l in activities.splitlines() if "ResumedActivity" in l or "topResumedActivity" in l):
        picker=True;break
    time.sleep(.5)
assert picker,"The file action did not launch Android's document picker"
adb("shell","input","keyevent","4")
wait_visible("Claude","Historique","Joindre un document, une image ou un audio")
print("PASS: edge-to-edge controls, attachment menu and real Android file picker",flush=True)
reset_frames()
tap(wait_visible("Choisir un modèle ▾")["Choisir un modèle ▾"])
sheet=view()
require_visible(sheet,"Android · Texte · GGUF sur cet appareil","Importer un modèle GGUF","Bibliothèque Hugging Face","Tester hors ligne")
capture("02-modele")
adb("shell","input","keyevent","4")
tap(view()["Historique"])
drawer=view()
require_visible(drawer,"Texte","Code","Image","Vidéo","Musique","Nouvelle discussion","Paramètres")
capture("03-historique")
tap(drawer["Paramètres"])
settings=view()
require_visible(settings,"Paramètres","Retour","Modèles et stockage","Performances")
capture("04-parametres")
tap(wait_visible("Rechercher un réglage")["Rechercher un réglage"])
adb("shell","input","text","modeles")
filtered=wait_visible("Modèles et stockage")
assert "Performances" not in filtered, filtered
adb("shell","input","keyevent",*(["67"]*7))
settings=wait_visible("Modèles et stockage","Performances")
tap(settings["Modèles et stockage"])
print("PASS : recherche sans accents et restauration des réglages",flush=True)
models_settings=wait_visible("Modèles installés","Bibliothèque Hugging Face","Importer un modèle GGUF","Retour")
capture("08-parametres-modeles")
tap(models_settings["Modèles installés"])
empty_models=wait_visible("Aucun modèle installé","Importer un modèle GGUF","Retour")
capture("12-modeles-installes")
tap(empty_models["Retour"])
tap(wait_visible("Modèles installés","Retour")["Retour"])
tap(wait_visible("Performances")["Performances"])
perf=wait_visible("Mode de calcul","Tester hors ligne","Libérer le modèle de la mémoire","Retour")
capture("09-parametres-performances")
tap(perf["Mode de calcul"])
tap(wait_visible("Économie — moins de consommation")["Économie — moins de consommation"])
wait_visible("Mode de calcul","Tester hors ligne")
# The saved preference must survive leaving/reopening the settings.
assert re.search(r'<string name="performance-mode">eco</string>',adb("shell","run-as",PACKAGE,"cat","shared_prefs/MainActivity.xml"))
tap(view()["Retour"])
tap(wait_visible("Performances")["Performances"])
tap(wait_visible("Mode de calcul")["Mode de calcul"])
tap(wait_visible("Rapide — priorité au calcul")["Rapide — priorité au calcul"])
wait_visible("Mode de calcul")
assert re.search(r'<string name="performance-mode">fast</string>',adb("shell","run-as",PACKAGE,"cat","shared_prefs/MainActivity.xml"))
tap(view()["Mode de calcul"])
tap(wait_visible("Automatique — équilibre")["Automatique — équilibre"])
perf=wait_visible("Mode de calcul","Retour")
assert re.search(r'<string name="performance-mode">auto</string>',adb("shell","run-as",PACKAGE,"cat","shared_prefs/MainActivity.xml"))
print("PASS : modes Automatique, Économie et Rapide persistants",flush=True)
tap(perf["Retour"])
tap(scroll_find("Confidentialité et données"))
privacy=wait_visible("Confidentialité et données","Sur cet appareil","Espace disponible","Retour")
capture("10-parametres-confidentialite")
tap(privacy["Retour"])
tap(scroll_find("Mises à jour"))
updates=wait_visible("Mises à jour","Rechercher une mise à jour","Recherche automatique","Retour")
assert any(re.fullmatch(r"Claude \d+\.\d+\.\d+",text) for text in updates),updates
assert updates["Recherche automatique"]["checked"]=="true"
capture("07-mises-a-jour")
tap(updates["Recherche automatique"])
assert wait_visible("Recherche automatique")["Recherche automatique"]["checked"]=="false"
tap(view()["Retour"])
tap(scroll_find("Mises à jour"))
assert wait_visible("Recherche automatique")["Recherche automatique"]["checked"]=="false"
tap(view()["Retour"])
tap(wait_visible("Paramètres","Retour")["Retour"])
print("PASS : pages de paramètres, navigation retour et préférence de recherche persistante")
check_themes()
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
record_phase("01-navigation-sans-generation")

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
# The second entry is a copy of the validated test model inside the
# disposable emulator only. Exercise two real files without another download.
if os.environ.get("GITHUB_ACTIONS")=="true" and any(adb("shell","getprop",k).strip()=="1" for k in ("ro.kernel.qemu","ro.boot.qemu")):
    first_model=next(n for n in private("ls","files/models").splitlines() if re.fullmatch(r"modele-[0-9a-f-]+[.]gguf",n))
    private("cp","files/models/"+first_model,"files/models/second.gguf")
    def switch_to(name):
        tap(wait_visible("Historique")["Historique"])
        tap(wait_visible(name)[name])
    def choose_gguf(current,choice):
        tap(wait_visible(current+" ▾")[current+" ▾"])
        sheet=wait_visible(choice,"Android · Image · GGUF sur cet appareil")
        assert "Ollama" not in sheet and "ComfyUI" not in sheet
        capture("19-selection-android")
        tap(sheet[choice])
        wait_visible(choice+" ▾")
    switch_to("Image")
    choose_gguf("SmolLM2-135M-Instruct","second.gguf")
    switch_to("Texte")
    wait_visible("SmolLM2-135M-Instruct ▾")
    switch_to("Image")
    wait_visible("second.gguf ▾")
    choose_gguf("second.gguf","SmolLM2-135M-Instruct")
    switch_to("Texte")
    wait_visible("SmolLM2-135M-Instruct ▾")
    private("rm","files/models/second.gguf")
    print("PASS : choix GGUF direct et indépendant entre Image et Texte",flush=True)
check_webui()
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
wait_visible("Aucun résultat")
adb("shell", "input", "keyevent", *(["67"] * len("introuvable")))
tap(wait_visible("Une mélodie au piano")["Une mélodie au piano"])
wait_visible("Exporter la création","Une mélodie au piano")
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


reset_frames()
for category, question in [("Texte", "Reply with OK"), ("Code", "Print 42 in Python")]:
    open_workshop(category)
    generate_reply(question)
    tap(view()["Historique"])
    expect_workshop(category)
    tap(wait_visible(question)[question])
    wait_visible(question)
    print("PASS : envoi et reprise", category, flush=True)

stream_log=adb("logcat","-d","-s","ClaudeNative:D","ClaudeUI:D")
assert "first response snapshot" in stream_log, "Native streaming callback missing"
assert "response displayed progressively" in stream_log, "UI never consumed a response snapshot"
# Earlier entries include the WebUI and media jobs. Inspect the two
# native replies just generated, with their own foreground cadence.
policies=re.findall(r"adaptive policy; threads=([1-3]) batch=2048 ubatch=(128|256) pool=(internal|external) poll=0 snapshot_ms=(\d+)",stream_log)
assert len(policies)>=2, "Native adaptive policy not observed for both workshops"
for threads,ubatch,pool,cadence in policies[-2:]:
    if cadence not in ("250","350"):
        assert (ubatch,pool,cadence)==(("128","internal","166") if threads=="1" else ("256","external","96")),policies[-2:]
assert "prefill finished;" in stream_log, "Native batched prefill not observed"
print("PASS : snapshots natifs affichés par l'interface")
for line in stream_log.splitlines():
    if "model cache" in line or "model load" in line:
        print(line)
# Report the emulator's real frame and memory observations, without
# pretending they establish 120 Hz on physical hardware.
record_phase("02-generation-texte-code")
(METRICS/"native-timings.txt").write_text(stream_log,encoding="utf-8")

enter_prompt("Brouillon mobile")
# A background process kill retains the task, like Android reclaiming memory.
adb("shell", "input", "keyevent", "3")
time.sleep(2)
# am kill is asynchronous and only kills background processes that are
# eligible for reclamation. Wait for the process to actually disappear.
# Preserve the task and the process-death assertion; never replace with
# force-stop (which has different task semantics).
deadline=time.monotonic()+25
while time.monotonic()<deadline:
    adb("shell", "am", "kill", PACKAGE)
    pid=subprocess.run(["adb", "shell", "pidof", PACKAGE],capture_output=True,text=True,timeout=10)
    if pid.returncode==1 and not pid.stdout.strip():
        break
    assert pid.returncode==0 and pid.stdout.strip(),pid
    time.sleep(1)
else:
    raise AssertionError("Android did not reclaim the background process: "+pid.stdout+"\n"+adb("shell","dumpsys","activity","processes")[-6000:])
adb("shell", "am", "start", "-W", "-a", "android.intent.action.MAIN",
    "-c", "android.intent.category.LAUNCHER", "-f", "0x10200000", "-n", f"{PACKAGE}/.MainActivity")
restored=wait_visible("Brouillon mobile","Print 42 in Python")
print("PASS : discussion et brouillon restaurés après arrêt du processus")

tap(view()["Historique"])
item=wait_visible("Print 42 in Python")["Print 42 in Python"]
left, top, right, bottom = map(int, re.findall(r"\d+", item["bounds"]))
x, y = str((left + right) // 2), str((top + bottom) // 2)
adb("shell", "input", "swipe", x, y, x, y, "800")
confirm_dialog("Supprimer")
wait_visible("Aucune discussion dans cet atelier")
print("PASS : suppression de la discussion de test")

# Dedicated synthetic legacy history test. This test runs ONLY on the
# fresh CI emulator, after the real end-to-end generation tests.
import sqlite3
import tempfile
assert adb("shell","getprop","ro.kernel.qemu").strip()=="1" or adb("shell","getprop","ro.boot.qemu").strip()=="1", "Fixture must never run on a physical device"
def start_fixture():
    with tempfile.TemporaryDirectory() as tmp:
        dbpath=Path(tmp)/"legacy.db"
        with sqlite3.connect(dbpath) as db:
            db.execute("PRAGMA user_version=1")
            db.execute("CREATE TABLE turns (id INTEGER PRIMARY KEY, category TEXT, thread TEXT, prompt TEXT, answer TEXT)")
            db.executemany("INSERT INTO turns(category,thread,prompt,answer) VALUES(?,?,?,?)",[
                ("Texte","ci-long-history",f"Message {i:03d}",f"Réponse {i:03d}") for i in range(1,54)
            ])
        db.close()
        private("mkdir","-p","databases")
        # Transfer directly to the debug app's private directory, avoiding
        # SELinux access to /data/local/tmp from the app's run-as context.
        subprocess.run(["adb","shell","-T",f"run-as {PACKAGE} sh -c 'cat > databases/discussions.db'"],
                       input=dbpath.read_bytes(),check=True,timeout=35)
        assert "discussions.db" in private("ls","databases")

    adb("logcat","-c")
    launch=adb("shell","am","start","-W","-n",f"{PACKAGE}/.MainActivity")
    assert "Status: ok" in launch,launch
    wait_visible("Claude","Historique")

def measure_gesture(name):
    # No UI hierarchy dumps, keyboard, model loading or drawer animation
    # inside the measurement window. Keep raw frame records for diagnosis.
    reset_frames()
    adb("shell","input","swipe","540","460","540","1650","1200")
    time.sleep(.20)
    record_phase(name)
    assert measurements[name]["frames"] and measurements[name]["frames"]>=5,measurements[name]


def measure_chat(prefix=""):
    # Same emulator, app and conversation at rest and under real model load.
    # Only replace the disposable test database, retaining the validated GGUF.
    adb("shell","am","force-stop",PACKAGE)
    private("rm","-f","databases/discussions.db","databases/discussions.db-wal",
            "databases/discussions.db-shm","databases/discussions.db-journal")
    start_fixture()
    tap(view()["Historique"])
    tap(wait_visible("Message 001")["Message 001"])
    wait_visible("Message 053","SmolLM2-135M-Instruct ▾")
    measure_gesture(prefix+"04-defilement-au-repos")
    tap(wait_visible("Dernier message")["Dernier message"])
    wait_visible("Message 053")
    enter_prompt("Write a long story about a trip to the moon")
    run_button=wait_visible("Générer localement")["Générer localement"]
    adb("logcat","-c")
    tap(run_button)
    deadline=time.monotonic()+80
    while time.monotonic()<deadline:
        if "prefill started;" in adb("logcat","-d","-s","ClaudeNative:D"):
            break
        time.sleep(.12)
    else:
        raise AssertionError("Inference did not start")
    measure_gesture(prefix+"05-defilement-pendant-calcul")
    log=adb("logcat","-d","-s","ClaudeNative:D","ClaudeUI:D")
    if not prefix:
        assert "Q4_K kernel: verified SIMD" in log,log
        assert "Q6_K kernel: verified SIMD" in log,log
        assert "Small blocks: Q5_0=1 Q8_0=1" in log,log
    assert "chat scrolled during inference" in log, log
    assert "generation finished;" not in log, "Model finished before the end of the swipe"
    # Scroll again during actual token delivery, separately from model prefill.
    jump=wait_visible("Dernier message")["Dernier message"]
    for attempt in (2,3):
        tap(jump)
        time.sleep(.45)
        measure_gesture(prefix+f"05-defilement-pendant-calcul-{attempt}")
    # Resolve the current button bounds after the fling. A stale coordinate
    # must not turn a missed tap into a five-minute wait for an offscreen reply.
    tap(wait_visible("Dernier message")["Dernier message"])
    assert "Dernier message" not in view(), "Jump did not hold after scrolling"
    deadline=time.monotonic()+300
    while time.monotonic()<deadline:
        log=adb("logcat","-d","-s","ClaudeNative:D","ClaudeUI:D")
        if "response displayed progressively" in log:
            break
        time.sleep(.5)
    else:
        raise AssertionError("Response never became visible")
    assert "generation finished;" not in log, log
    measure_gesture(prefix+"06-defilement-pendant-reponse")
    for attempt in (2,3):
        tap(jump)
        time.sleep(.45)
        measure_gesture(prefix+f"06-defilement-pendant-reponse-{attempt}")
    log=adb("logcat","-d","-s","ClaudeNative:D","ClaudeUI:D")
    assert log.count("chat scrolled during inference")>=6, log
    assert "generation finished;" not in log, "No overlap with token generation"
    # Wait for the response to continue off screen, then rejoin the live chat.
    time.sleep(1)
    reading=wait_visible("Dernier message","Arrêter")
    if not prefix:
        assert not any(n.get("class")=="android.widget.EditText" and "trip to the moon" in text
                       for text,n in reading.items()),"Sent question still in composer"
    tap(reading["Dernier message"])
    time.sleep(.6)
    reset_frames()
    time.sleep(4)
    record_phase(prefix+"07-reponse-sans-geste")
    assert measurements[prefix+"07-reponse-sans-geste"]["frames"]>=3, "Live text did not resume"
    capture(prefix+"18-redaction")
    # Keep the original text-only test above. Separately measure the default
    # animator scale on the CI emulator for both APKs, restoring it afterwards.
    if os.environ.get("GITHUB_ACTIONS")=="true" and any(adb("shell","getprop",k).strip()=="1" for k in ("ro.kernel.qemu","ro.boot.qemu")):
        scale=adb("shell","settings","get","global","animator_duration_scale").strip()
        try:
            adb("shell","settings","put","global","animator_duration_scale","1")
            time.sleep(.5)
            reset_frames()
            time.sleep(4)
            record_phase(prefix+"08-reponse-animations")
            assert measurements[prefix+"08-reponse-animations"]["frames"]>=3
            assert "generation finished;" not in adb("logcat","-d","-s","ClaudeNative:D"),"Short generation"
        finally:
            if scale=="null":adb("shell","settings","delete","global","animator_duration_scale")
            else:adb("shell","settings","put","global","animator_duration_scale",scale)
    # Check that scrolling up again sticks even after the final text replaces the preview.
    adb("shell","input","swipe","540","460","540","1650","800")
    deadline=time.monotonic()+300
    while time.monotonic()<deadline:
        log=adb("logcat","-d","-s","ClaudeNative:D","ClaudeUI:D")
        if "generation finished;" in log:
            break
        time.sleep(.5)
    else:
        raise AssertionError("Model did not recover after scrolling")
    (METRICS/(prefix+"scroll-timings.txt")).write_text(log,encoding="utf-8")
    initial=re.search(r"prefill finished; prompt_tokens=(\d+) elapsed_ms=(\d+)",log)
    first=re.search(r"first response snapshot; latency_ms=(\d+)",log)
    final=re.search(r"generation finished; tokens=(\d+) elapsed_ms=(\d+)",log)
    assert initial and first and final, "Missing generation timing"
    latency=int(first[1])
    elapsed=int(final[2])
    count=int(final[1])
    assert elapsed>latency>0 and count>1
    timing={"prompt_tokens":int(initial[1]),"prefill_ms":int(initial[2]),
            "first_ms":latency,"tokens":count,"elapsed_ms":elapsed,
            "decode_tokens_s":round(1000*(count-1)/(elapsed-latency),2)}
    measurements[prefix+"generation"]=timing
    print("GENERATION",prefix or "candidate",json.dumps(timing),flush=True)
    assert "response displayed progressively" in log,log
    nodes=wait_visible("Dernier message","Générer localement")
    tap(nodes["Dernier message"])
    wait_visible("Copier la réponse")
    assert "Dernier message" not in view(), "Failed to return to the bottom"
    print("PASS : défilement pendant le calcul, reprise du flux et retour à la réponse",flush=True)


def benchmark_reply():
    # The disposable emulator contains only start_fixture()'s synthetic chat.
    # After force-stop, copy its database and any WAL together to read the
    # exact answer independently of UI truncation, spans and screen size.
    adb("shell","am","force-stop",PACKAGE)
    with tempfile.TemporaryDirectory() as tmp:
        names=private("ls","databases").splitlines()
        for name in ("discussions.db","discussions.db-wal"):
            if name in names:
                data=subprocess.check_output(["adb","exec-out","run-as",PACKAGE,"cat","databases/"+name],timeout=30)
                (Path(tmp)/name).write_bytes(data)
        with sqlite3.connect(Path(tmp)/"discussions.db") as db:
            row=db.execute("SELECT answer FROM turns WHERE thread=? AND id>53 ORDER BY id LIMIT 1",
                           ("ci-long-history",)).fetchone()
            assert row and row[0], "Missing synthetic benchmark answer"
            return row[0]


def compare_release():
    # The disposable CI emulator is the only supported target for APK swaps.
    # Reuse the production upgrade fixture when available. The first paired
    # PR run uses the published 1.1.5 APK, pinned to its release digest.
    if os.environ.get("GITHUB_ACTIONS")!="true":return
    if not any(adb("shell","getprop",k).strip()=="1" for k in ("ro.kernel.qemu","ro.boot.qemu")):
        raise RuntimeError("Comparison requires the CI emulator")
    runner=Path(os.environ["RUNNER_TEMP"])
    previous=runner/"previous-claude"/"IA-Locale-Studio.apk"
    if not previous.exists():
        if Path("VERSION").read_text().strip()!="1.1.6":return
        previous=runner/"compare-1.1.5.apk"
        subprocess.run(["curl","-fsSL","--retry","2","--max-time","120",
            "https://github.com/anderson76389/IA-Locale-Studio/releases/download/v1.1.5/IA-Locale-Studio.apk",
            "-o",str(previous)],check=True)
        if hashlib.sha256(previous.read_bytes()).hexdigest()!="439c58d2844addd2f239c1dec20a5d96de8e4d2d2875591d22d601af0961086c":
            raise RuntimeError("Unexpected baseline APK")
    candidate_answer=benchmark_reply()
    # Transfer only the verified public GGUF. No copy of app preferences,
    # databases, credentials or user documents is needed.
    adb("shell","am","force-stop",PACKAGE)
    files=private("ls","files/models").splitlines()
    model=next(n for n in files if re.fullmatch(r"modele-[0-9a-f-]+[.]gguf",n.strip())).strip()
    weights=subprocess.check_output(["adb","exec-out","run-as",PACKAGE,"cat","files/models/"+model],timeout=120)
    if hashlib.sha256(weights).hexdigest()!="2e8040ceae7815abe0dcb3540b9995eaa1fa0d2ca9e797d0a635ae4433c68c2d":
        raise RuntimeError("Unexpected benchmark model")
    def put(path,data):
        subprocess.run(["adb","shell","-T",f"run-as {PACKAGE} sh -c 'cat > {path}'"],
                       input=data,check=True,timeout=120)
    adb("uninstall",PACKAGE)
    adb("install",str(previous))
    try:
        private("mkdir","-p","files/models","shared_prefs")
        put("files/models/benchmark.gguf",weights)
        put("shared_prefs/MainActivity.xml",b'<map><string name="model">benchmark.gguf</string>'
            b'<string name="name-benchmark.gguf">SmolLM2-135M-Instruct</string></map>')
        measure_chat("reference-")
        assert benchmark_reply()==candidate_answer, "Generated answers differ"
        assert measurements["generation"]["tokens"]==measurements["reference-generation"]["tokens"]
        print("PASS : réponse complète et nombre de tokens identiques",flush=True)
        assert measurements["generation"]["prompt_tokens"]==measurements["reference-generation"]["prompt_tokens"], "Different prompt sizes"
    finally:
        adb("uninstall",PACKAGE)
        adb("install",sys.argv[1])
    print("PASS : comparaison des deux APK sur le même émulateur",flush=True)


measure_chat()
# The long history leaves enough real prefill time to test cancellation.
question="Continue this story"
enter_prompt(question)
tap(wait_visible("Générer localement")["Générer localement"])
tap(wait_visible("Arrêter")["Arrêter"])
after=wait_visible("Génération annulée.","Générer localement")
assert after[question]["class"]=="android.widget.EditText", "Cancelled message was lost"
tap(after["Générer localement"])
wait_visible("Arrêter")
enter_prompt("Next draft")
tap(wait_visible("Arrêter")["Arrêter"])
after=wait_visible("Génération annulée.","Générer localement")
assert after["Next draft"]["class"]=="android.widget.EditText", "New draft was overwritten"
print("PASS : annulation avec restauration et protection du brouillon suivant",flush=True)
compare_release()

# Preserve the original migration and pagination test on a clean install.
adb("shell","am","force-stop",PACKAGE)
assert "Success" in adb("shell","pm","clear",PACKAGE), "Emulator test reset failed"
start_fixture()
reset_frames()
tap(view()["Historique"])
tap(wait_visible("Message 001")["Message 001"])
wait_visible("Message 053")
log=adb("logcat","-d","-s","ClaudeUI:D")
assert "history page size=24 older=true" in log, log

def scroll_to_previous():
    for _ in range(14):
        nodes=view()
        if "Afficher les messages précédents" in nodes:
            return nodes["Afficher les messages précédents"]
        adb("shell","input","swipe","540","400","540","1800","400")
        time.sleep(0.15)
    raise AssertionError("Previous messages control not found after scrolling")

tap(scroll_to_previous())
for _ in range(20):
    log=adb("logcat","-d","-s","ClaudeUI:D")
    if log.count("history page size=24 older=true")>=2:
        break
    time.sleep(0.25)
else:
    raise AssertionError("Second history page not loaded")
tap(scroll_to_previous())
for _ in range(20):
    log=adb("logcat","-d","-s","ClaudeUI:D")
    if "history page size=5 older=false" in log:
        break
    time.sleep(0.25)
else:
    raise AssertionError("Final legacy history page not loaded")
tap(wait_visible("Dernier message")["Dernier message"])
assert "Dernier message" not in wait_visible("Message 053")
print("PASS : retour au dernier message après pagination",flush=True)
record_phase("03-historique-53-messages")
print("PASS : migration SQLite v1, pagination 24+24+5 et accès aux anciens messages",flush=True)
