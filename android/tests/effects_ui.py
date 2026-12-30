"""Check every Android setting and input by its real effect.

Runs the published APK on the disposable CI emulator: the evidence is what the
native engine logs, what the private files hold, what other Android apps
receive and the pixels on screen, never only that a page opens.

Usage: effects_ui.py APK [VOSK_MODEL_ZIP SPEECH_WAV]
"""
from collections import Counter
import json
from pathlib import Path
import re
import shlex
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from app_data import private, read_private
from personalization_ui import capture, scroll_find

PKG="fr.ialocale.mobile"
QUESTION="Reply with OK"
MODEL="SmolLM2-135M-Instruct"

def adb(*args,timeout=60):
    return subprocess.check_output(["adb",*args],encoding="utf-8",timeout=timeout)

def nodes(app=True):
    for _ in range(4):
        try:
            adb("shell","uiautomator","dump","/sdcard/claude-effects.xml")
            root=ET.fromstring(adb("shell","cat","/sdcard/claude-effects.xml"))
            break
        except (subprocess.CalledProcessError,ET.ParseError):time.sleep(.5)
    else:raise AssertionError("UI hierarchy unavailable")
    return [(x.get("text") or x.get("content-desc") or "",x.attrib) for x in root.iter("node") if not app or x.get("package")==PKG]

def box(entry):
    return tuple(map(int,re.findall(r"\d+",entry["bounds"])))

def find(match,timeout=35,app=True):
    test=match if callable(match) else lambda text:text==match
    end=time.monotonic()+timeout;rows=[]
    while time.monotonic()<end:
        rows=nodes(app)
        for text,entry in rows:
            l,t,r,b=box(entry)
            if text and test(text) and r>l and b>t:return text,entry
        time.sleep(.25)
    raise AssertionError(f"Introuvable : {match} ; présents : {[t for t,_ in rows if t]}")

def tap(target,app=True,timeout=35):
    entry=find(target,timeout,app)[1] if isinstance(target,str) or callable(target) else target
    l,t,r,b=box(entry)
    adb("shell","input","tap",str((l+r)//2),str((t+b)//2))

def present(label):
    return any(text==label for text,_ in nodes())

def confirm(label):
    end=time.monotonic()+15
    while time.monotonic()<end:
        for text,entry in nodes():
            if entry.get("resource-id")=="android:id/button1" and text.casefold()==label.casefold():
                return tap(entry)
        time.sleep(.25)
    raise AssertionError("Confirmation absente : "+label)

def write(entry,text):
    tap(entry);time.sleep(.4)
    adb("shell","input keyevent 123; input text "+shlex.quote(text.replace(" ","%s")))
    if "mInputShown=true" in adb("shell","dumpsys","input_method"):
        adb("shell","input","keyevent","4");time.sleep(.5)

def fields():
    return [e for _,e in nodes() if e["class"]=="android.widget.EditText"]

def composer():
    """Current draft; an empty field only exposes its hint."""
    end=time.monotonic()+20
    while time.monotonic()<end:
        rows=[(t,e) for t,e in nodes() if e["class"]=="android.widget.EditText"]
        if rows:return rows[-1]
        time.sleep(.3)
    raise AssertionError("Zone de saisie absente")

def log(tag="ClaudeNative:D"):
    return adb("logcat","-d","-s",tag)

def wait_log(text,timeout=120):
    end=time.monotonic()+timeout
    while time.monotonic()<end:
        content=log()
        if text in content:return content
        time.sleep(.3)
    raise AssertionError("Journal absent : "+text+"\n"+log()[-3000:])

def home():
    for _ in range(4):
        rows=[t for t,_ in nodes()]
        if "Historique" in rows and "Générer localement" in rows:return
        if "Retour" in rows:tap("Retour")
        else:adb("shell","input","keyevent","4")
        time.sleep(.4)
    find("Historique")

def page(*path):
    home();tap("Historique");tap("Paramètres");find("Retour")
    for name in path:
        tap(scroll_find(name));find(name)

def fresh():
    home();tap("Nouvelle discussion");time.sleep(.3)

def command(text,answer):
    """A local tool answers without loading the model."""
    fresh();adb("logcat","-c")
    write(composer()[1],text);tap("Générer localement")
    found=find(lambda t:answer in t and t!=text)
    assert "prefill started" not in log(),"Outil envoyé au modèle : "+text
    return found

def prompt_tokens():
    """Size of the real prompt that the native engine evaluates."""
    fresh();adb("logcat","-c")
    write(composer()[1],QUESTION);tap("Générer localement")
    content=wait_log("prefill started;")
    if present("Arrêter"):
        try:tap("Arrêter",timeout=2)
        except AssertionError:pass
    find("Générer localement",timeout=120)
    return int(re.search(r"prefill started; prompt_tokens=(\d+)",content)[1]),content

def switch(label,value):
    entry=scroll_find(label)
    if (entry.get("checked")=="true")!=value:
        tap(entry);time.sleep(.3)
    assert (scroll_find(label).get("checked")=="true")==value,label

def editor(name=None,content=None,enabled=None):
    find("Enregistrer") if present("Enregistrer") else scroll_find("Enregistrer")
    for index,value in enumerate((name,content)):
        if value is None:continue
        target=fields()[index]
        tap(target);time.sleep(.3)
        adb("shell","input keyevent 123; input keyevent "+" ".join(["67"]*60))
        write(fields()[index],value)
    if enabled is not None:switch("Activé",enabled)
    tap(scroll_find("Enregistrer"))
    find("Gestion") if present("Gestion") else time.sleep(.5)

def pick(name):
    """Choose a pushed file in Android's own document picker."""
    end=time.monotonic()+45;opened=False
    while time.monotonic()<end:
        rows=nodes(False)
        labels=[t for t,_ in rows]
        if any(e["package"].endswith("documentsui") for _,e in rows):
            hit=[e for t,e in rows if t==name and e["class"]!="android.widget.EditText"]
            if hit:
                tap(hit[0]);time.sleep(1);return
            roots=next((e for t,e in rows if t=="Show roots"),None)
            downloads=[e for t,e in rows if t=="Downloads"]
            if not opened and roots:
                tap(roots);time.sleep(.8)
                entries=[e for t,e in nodes(False) if t=="Downloads"]
                if entries:tap(entries[-1]);opened=True
            elif opened:
                size=re.findall(r"(\d+)x(\d+)",adb("shell","wm","size"))[-1];w,h=map(int,size)
                adb("shell","input","swipe",str(w//2),str(int(h*.8)),str(w//2),str(int(h*.4)),"300")
        time.sleep(.8)
    raise AssertionError(f"Fichier absent du sélecteur : {name} ; {labels}")

def push(name,data,folder="Download"):
    local=Path("/tmp")/name;local.write_bytes(data)
    adb("push",str(local),f"/sdcard/{folder}/{name}",timeout=180)
    subprocess.run(["adb","shell","content","call","--method","scan_volume","--uri","content://media","--arg","external_primary"],capture_output=True,timeout=60)

def sheet(choice):
    home();tap("Joindre un document, une image ou un audio")
    find("Ajouter à la discussion")
    if choice:tap(choice)

def screen():
    raw=subprocess.check_output(["adb","exec-out","screencap"],timeout=40)
    width,height=struct.unpack("<II",raw[:8])
    pixels=raw[len(raw)-width*height*4:]
    return width,height,pixels

def main_colour():
    width,height,pixels=screen()
    return Counter(pixels[i:i+3].hex() for i in range(0,len(pixels),4*97)).most_common(1)[0][0]

def clipboard_overlay_gone():
    end=time.monotonic()+20
    while time.monotonic()<end and "ClipboardOverlay" in adb("shell","dumpsys","window","windows"):time.sleep(.5)

def passed(text):print("PASS effet :",text,flush=True)

# ---------------------------------------------------------------------------
def prepare(apk):
    assert adb("shell","getprop","ro.kernel.qemu").strip()=="1" or adb("shell","getprop","ro.boot.qemu").strip()=="1","Émulateur jetable uniquement"
    subprocess.run(["adb","uninstall",PKG],capture_output=True)
    adb("install",apk,timeout=180);adb("logcat","-c")
    adb("shell","am","start","-W","-n",PKG+"/.MainActivity")
    find("Historique",timeout=60)
    tap("Choisir un modèle ▾");tap("Bibliothèque Hugging Face")
    tap(lambda t:t.startswith(MODEL));confirm("Télécharger")
    find(MODEL+" ▾",timeout=300)

def attachments_layout():
    sheet(None)
    rows={}
    for text,entry in nodes():rows.setdefault(text,entry) # the control, before its inner label
    tiles=[box(rows[n]) for n in ("Caméra","Photos","Fichiers")]
    assert len({t[1] for t in tiles})==1 and len({t[3] for t in tiles})==1,tiles
    widths=[t[2]-t[0] for t in tiles];assert max(widths)-min(widths)<=2,tiles
    card=box(rows["Audio et vidéo"])
    assert abs(card[0]-tiles[0][0])<=2 and abs(card[2]-tiles[2][2])<=2,(card,tiles)
    capture("20-panneau-ajouter")
    passed("trois tuiles identiques, alignées avec les cartes")

def tools():
    command("/texte un deux trois","3 mot(s) · 13 caractère(s)")
    command("/date",adb("shell","date","+%Y").strip())
    command("/calcul (2+3)*4-1","19")
    for label,text in (("Calculatrice · /calcul 2+3*4","/calcul 1+1"),("Date locale · /date","/date"),("Statistiques · /texte un texte","/texte un")):
        page("Plugins");switch(label,False);command(text,"Ce plugin est désactivé.")
        page("Plugins");switch(label,True)
    command("/calcul 1+1","2")
    page("Plugins");tap(scroll_find("Créer un plugin"));editor("maj","upper")
    command("/maj bonjour","BONJOUR")
    page("Plugins");tap(scroll_find("/maj"));editor(None,"reverse")
    command("/maj bonjour","ruojnob")
    page("Plugins");switch("Activer les plugins",False)
    command("/maj bonjour","Les plugins sont désactivés.")
    page("Plugins");switch("Activer les plugins",True)
    push("retourne.json",b'{"command":"minus","operation":"lower"}')
    page("Plugins");tap(scroll_find("Importer un plugin JSON"));pick("retourne.json")
    find("Plugins");scroll_find("/minus")
    command("/minus ABC","Ce plugin est désactivé.")
    page("Plugins");tap(scroll_find("/minus"));editor(enabled=True)
    command("/minus ABC","abc")
    page("Plugins");tap(scroll_find("/minus"));tap(scroll_find("Supprimer définitivement"));confirm("Supprimer")
    find("Plugins");assert "minus" not in private("cat","shared_prefs/claude-assistant.xml")
    passed("trois outils, plugin créé, modifié, importé, activé puis supprimé, interrupteurs réels")

def memory_and_skills():
    base,_=prompt_tokens()
    page("Mémoire de l’IA");tap(scroll_find("Ajouter une mémoire"))
    editor("Boisson","The user prefers strong black coffee every single morning")
    more,_=prompt_tokens();assert more>base+8,(base,more)
    page("Mémoire de l’IA");switch("Utiliser la mémoire",False)
    off,_=prompt_tokens();assert off==base,(base,off)
    command("/memoriser rien","La mémoire est désactivée")
    page("Mémoire de l’IA");switch("Utiliser la mémoire",True)
    tap(scroll_find("Boisson"));editor(enabled=False)
    off,_=prompt_tokens();assert off==base,(base,off)
    page("Mémoire de l’IA");tap(scroll_find("Tout supprimer"));confirm("Supprimer")
    push("rimes.md",b"# Rimes\nAlways answer with rhymes and keep every sentence short")
    page("Compétences");tap(scroll_find("Importer un fichier Markdown"));pick("rimes.md")
    find("Compétences");scroll_find("Rimes")
    off,_=prompt_tokens();assert off==base,"Une compétence importée doit attendre la validation"
    page("Compétences");tap(scroll_find("Rimes"));editor(enabled=True)
    more,_=prompt_tokens();assert more>base+8,(base,more)
    page("Compétences");switch("Utiliser les compétences",False)
    off,_=prompt_tokens();assert off==base,(base,off)
    page("Compétences");switch("Utiliser les compétences",True)
    tap(scroll_find("Tout supprimer"));confirm("Supprimer")
    off,_=prompt_tokens();assert off==base,(base,off)
    passed(f"mémoire et compétences dans la vraie demande : {base} jetons sans, {more} avec")

def performance():
    found={}
    for label,cadences in (("Économie — moins de consommation",("250",)),("Automatique — équilibre",("96","166")),("Rapide — priorité au calcul",("64",))):
        page("Performances");tap("Mode de calcul");tap(label);find("Mode de calcul")
        _,content=prompt_tokens()
        policy=re.findall(r"adaptive policy; threads=(\d+) batch=\d+ ubatch=(\d+) .*?snapshot_ms=(\d+)",content)[-1]
        assert policy[2] in cadences,(label,policy)
        found[label.split(" ")[0]]=policy
    assert int(found["Économie"][0])<=int(found["Rapide"][0]),found
    # A single thread keeps its own micro-batch size, whatever the mode.
    if found["Rapide"][0]!="1":assert found["Économie"][1]=="128" and found["Rapide"][1]=="256",found
    adb("logcat","-c")
    page("Performances");tap("Tester hors ligne")
    wait_log("generation finished;",300);wait_log("model cached",10)
    find("Test local réussi.",timeout=20)
    page("Performances")
    assert "model cache released" not in log(),"Cache déjà expiré avant le geste"
    tap("Libérer le modèle de la mémoire");wait_log("model cache released",6)
    page("Performances");tap("Mode de calcul");tap("Automatique — équilibre");find("Mode de calcul")
    passed("modes de calcul dans le moteur "+json.dumps(found,ensure_ascii=False)+", test hors ligne et libération du modèle")

def appearance():
    colours={}
    for label,wanted in (("Clair","ffffff"),("Sombre OLED","000000"),("Sombre","212121")):
        page("Apparence");tap(label);time.sleep(1.5);find("Sombre OLED");home();time.sleep(.6)
        colours[label]=main_colour()
        assert colours[label]==wanted,colours
    answer="2 mot(s) · 9 caractère(s)"
    command("/texte deux mots",answer);heights=[]
    for size in ("Compacte","Normale","Grande"):
        page("Apparence");tap(scroll_find("Taille des messages"));tap(size);time.sleep(.6);home()
        l,t,r,b=box(find(answer)[1]);heights.append(b-t)
    assert heights[0]<heights[1]<heights[2],heights
    page("Apparence");tap(scroll_find("Taille des messages"));tap("Normale")
    passed(f"couleurs affichées {colours} et hauteur des messages {heights}")

def messages():
    command("/texte presse papiers","2 mot(s)")
    tap("Copier la réponse");time.sleep(1);clipboard_overlay_gone()
    sheet("Coller du texte");assert "2 mot(s) · 14 caractère(s)" in composer()[0],composer()
    fresh();command("/texte a modifier","2 mot(s)")
    tap("Modifier");time.sleep(.6)
    if "mInputShown=true" in adb("shell","dumpsys","input_method"):adb("shell","input","keyevent","4")
    assert composer()[0]=="/texte a modifier",composer()
    fresh();adb("logcat","-c");write(composer()[1],QUESTION);tap("Générer localement")
    wait_log("generation finished;",300);find("Régénérer");adb("logcat","-c")
    tap("Régénérer");confirm("Régénérer");wait_log("generation finished;",300);find("Régénérer")
    passed("copier, coller, modifier et régénérer")

def webui():
    page("WebUI");tap("Démarrer WebUI");tap("Copier le lien sécurisé");time.sleep(1);clipboard_overlay_gone()
    home();page("Apparence");tap("Clair");find("Arrêtez WebUI avant de changer de thème.")
    adb("shell","input","keyevent","4");home()
    fresh();sheet("Coller du texte")
    assert re.search(r"http://127\.0\.0\.1:1420/#[0-9a-f]{64}",composer()[0]),composer()[0]
    page("WebUI");tap(scroll_find("Arrêter WebUI"));find("Démarrer WebUI")
    passed("lien WebUI réellement copié et thème protégé pendant la session")

def files():
    push("note-claude.txt",b"Le code secret est 4271")
    fresh();sheet("Fichiers");pick("note-claude.txt")
    find("Pièce jointe intégrée.");assert "4271" in composer()[0],composer()
    fresh();page();capture("21-parametres-couleurs")
    picture=subprocess.check_output(["adb","exec-out","screencap","-p"],timeout=40)
    home();push("claude-ocr.png",picture,"Pictures");time.sleep(2)
    sheet("Photos")
    end=time.monotonic()+45
    while time.monotonic()<end:
        rows=nodes(False)
        photo=next((e for t,e in rows if re.match(r"(Photo|Image|Media) taken|claude-ocr",t)),None)
        if photo:tap(photo);break
        time.sleep(.8)
    else:raise AssertionError(f"Aucune photo proposée : {[t for t,_ in rows if t]}")
    time.sleep(1.5)
    done=next((e for t,e in nodes(False) if t in ("Done","Add","Add (1)") and e["package"]!=PKG),None)
    if done:tap(done)
    find("Pièce jointe intégrée.",timeout=60)
    text=composer()[0];assert "Performances" in text and "Personnalisation" in text,text
    passed("document texte lu et texte d’une photo reconnu sur l’appareil")

def camera():
    fresh();before=private("sh","-c","find cache -name 'capture-*' | wc -l").strip()
    sheet("Caméra");end=time.monotonic()+30
    while time.monotonic()<end:
        focus=next((l for l in adb("shell","dumpsys","window").splitlines() if "mCurrentFocus=" in l),"")
        if "amera" in focus or "ermission" in focus:break
        time.sleep(.5)
    else:raise AssertionError("Appareil photo non ouvert : "+focus)
    for _ in range(5):
        if any(t=="Historique" for t,_ in nodes()):break
        adb("shell","input","keyevent","4");time.sleep(1)
    find("Historique")
    assert private("sh","-c","find cache -name 'capture-*' | wc -l").strip()==before,"Photo temporaire conservée après annulation"
    passed("appareil photo ouvert par Claude, annulation sans fichier restant")

def speech():
    archive,recording=sys.argv[2:4]
    fresh();sheet("Audio et vidéo");find(lambda t:t.casefold()=="importer le modèle")
    push("vosk-essai.zip",Path(archive).read_bytes());push("voix-essai.wav",Path(recording).read_bytes())
    tap(lambda t:t.casefold()=="importer le modèle");pick("vosk-essai.zip")
    find("Modèle vocal installé.",timeout=180)
    fresh();sheet("Audio et vidéo");pick("voix-essai.wav")
    find("Pièce jointe intégrée.",timeout=180)
    text=composer()[0].lower();heard=[w for w in ("one","two","three","four","five","six","seven") if w in text]
    assert len(heard)>=4,text
    page("Modèles et stockage");tap(scroll_find("Modèle de transcription Vosk"));confirm("Supprimer")
    time.sleep(2);assert "speech-model" not in private("ls","files")
    passed("modèle vocal installé, voix transcrite hors ligne « "+text.strip()+" », modèle supprimé")

def model_files():
    folder="files/models/"
    first=private("ls","files/models").split()
    weights=read_private(folder+next(n for n in first if n.endswith(".gguf")))
    # Different length: an identical file is recognised instead of stored twice.
    push("essai.gguf",weights+bytes(32));push("casse.gguf",b"pas un modele")
    page("Modèles et stockage");tap(scroll_find("Importer un modèle GGUF"));pick("casse.gguf")
    find(lambda t:t.startswith("Import · "),timeout=60);assert private("ls","files/models").split()==first
    page("Modèles et stockage");tap(scroll_find("Importer un modèle GGUF"));pick("essai.gguf")
    find("Modèle importé et sélectionné.",timeout=180)
    assert len([n for n in private("ls","files/models").split() if n.endswith(".gguf")])==2
    page("Modèles et stockage");tap("Modèles installés");tap(scroll_find("essai.gguf"))
    tap(scroll_find("Supprimer définitivement"));confirm("Supprimer")
    end=time.monotonic()+30
    while time.monotonic()<end and private("ls","files/models").split()!=first:time.sleep(.5)
    assert private("ls","files/models").split()==first
    home();tap(next(e for _,e in nodes() if e.get("content-desc")=="Modèles locaux"));tap(MODEL);find(MODEL+" ▾")
    adb("shell","rm","-f","/sdcard/Download/essai.gguf","/sdcard/Download/casse.gguf")
    passed("import GGUF depuis les fichiers, fichier invalide refusé, modèle supprimé du stockage")

def export():
    home();tap("Historique");tap("Image")
    model=next(e for _,e in nodes() if e.get("content-desc")=="Modèles locaux")
    if MODEL+" ▾" not in [t for t,_ in nodes()]:tap(model);tap(MODEL);find(MODEL+" ▾")
    tap(next(e for _,e in nodes() if e.get("content-desc")=="Modèles locaux"));tap("Tester hors ligne")
    find(lambda t:t.startswith("Création enregistrée"),timeout=300)
    source=read_private(private("find","files/creations","-name","creation.png").split()[0])
    # The button sits under the picture; a small screen needs the chat's own
    # jump control, since a generic swipe would start inside the composer.
    time.sleep(2)
    if not present("Exporter la création"):tap("Dernier message")
    tap("Exporter la création")
    end=time.monotonic()+40;done=False
    while time.monotonic()<end and not done:
        rows=nodes(False)
        save=next((e for t,e in rows if t.casefold()=="save" and e["class"].endswith("Button")),None)
        if save and save.get("enabled")=="true":
            tap(save);done=True
        else:
            roots=next((e for t,e in rows if t=="Show roots"),None)
            if roots:
                tap(roots);time.sleep(.8)
                entries=[e for t,e in nodes(False) if t=="Downloads"]
                if entries:tap(entries[-1])
        time.sleep(.8)
    assert done,"Enregistrement Android indisponible"
    find("Création exportée.",timeout=40)
    copies=adb("shell","find /sdcard/Download /sdcard/Documents /sdcard/Pictures -name 'Image-*.png' 2>/dev/null").split()
    assert copies,"Export introuvable"
    assert subprocess.check_output(["adb","exec-out","cat",copies[0]],timeout=60)==source,"Export différent de la création"
    home();tap("Historique");tap("Texte")
    passed(f"création exportée à l’identique ({len(source)} octets)")

def updates_and_privacy():
    def checked():
        found=re.search(r'name="update-cache-time" value="(\d+)"',private("cat","shared_prefs/MainActivity.xml"))
        return int(found[1]) if found else 0
    page("Mises à jour");tap("Rechercher une mise à jour")
    find(lambda t:" · à jour" in t or "Recherche indisponible" in t or t.endswith(" disponible"),timeout=70)
    switch("Recherche automatique",False);time.sleep(1);before=checked()
    adb("shell","am","force-stop",PKG);adb("shell","am","start","-W","-n",PKG+"/.MainActivity")
    find("Historique");time.sleep(8)
    assert checked()==before,"Recherche lancée malgré le réglage désactivé"
    if before:
        page("Mises à jour");switch("Recherche automatique",True)
        end=time.monotonic()+60
        while time.monotonic()<end and checked()==before:time.sleep(1)
        assert checked()>before,"Recherche automatique non relancée"
    else:print("NOTE : GitHub indisponible pendant l’essai, relance automatique non observée",flush=True)
    page("Confidentialité et données")
    shown=[t for t,_ in nodes()]
    size=next((int(t[:-4]) for t in shown if re.fullmatch(r"\d+ Mio",t)),None)
    free=int(adb("shell","df -k /data | tail -1").split()[3])//1024
    if size is not None:assert abs(size-free)<free*.15+300,(size,free)
    home();passed(f"recherche automatique coupée puis reprise, espace libre affiché {size} Mio (système {free})")

def failure(kind,value,trace):
    try:capture("00-echec-effets")
    except Exception:pass
    try:
        print("DIAGNOSTIC écran :",[(t,e["package"].rsplit(".",1)[-1],e["bounds"]) for t,e in nodes(False) if t],flush=True)
        print("DIAGNOSTIC journal :",adb("logcat","-d","-s","ClaudeNative:D","ClaudeUI:D","AndroidRuntime:E")[-5000:],flush=True)
    except Exception as error:print("Diagnostic indisponible",error,flush=True)
    sys.__excepthook__(kind,value,trace)

if __name__=="__main__":
    sys.excepthook=failure
    prepare(sys.argv[1])
    steps=[export,attachments_layout,tools,memory_and_skills,performance,appearance,messages,webui,files,camera]
    if len(sys.argv)>3:steps.append(speech)
    steps+=[model_files,updates_and_privacy]
    failed=[]
    for step in steps:
        started=time.monotonic()
        try:step()
        except Exception:
            # Report every independent problem in a single emulator run.
            import traceback
            name=step.__name__;failed.append(name)
            traceback.print_exc()
            print("ÉCHEC effet :",name,flush=True)
            try:
                capture("00-echec-"+name)
                print("DIAGNOSTIC écran :",[(t,e["package"].rsplit(".",1)[-1],e["bounds"]) for t,e in nodes(False) if t],flush=True)
                print("DIAGNOSTIC journal :",adb("logcat","-d","-s","ClaudeNative:D","AndroidRuntime:E")[-1500:],flush=True)
                adb("shell","am","force-stop",PKG);adb("shell","am","start","-W","-n",PKG+"/.MainActivity");time.sleep(3)
            except Exception as error:print("Diagnostic indisponible",error,flush=True)
        print(f"DURÉE {step.__name__} {time.monotonic()-started:.0f} s",flush=True)
    subprocess.run(["adb","uninstall",PKG],capture_output=True)
    assert not failed,"Effets non prouvés : "+", ".join(failed)
