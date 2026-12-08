"""UI and real authenticated loopback tests on the disposable CI emulator."""
import json
import re
import subprocess
import time
from pathlib import Path
import urllib.request
import urllib.error
import xml.etree.ElementTree as ET

PKG="fr.ialocale.mobile"
def adb(*args,timeout=45):
    return subprocess.check_output(["adb",*args],encoding="utf-8",timeout=timeout)

def nodes():
    adb("shell","uiautomator","dump","/sdcard/claude-personalization.xml")
    root=ET.fromstring(adb("shell","cat","/sdcard/claude-personalization.xml"))
    return [(x.get("text") or x.get("content-desc") or "",x.attrib) for x in root.iter("node") if x.get("package")==PKG]

def visible(label):
    for text,entry in nodes():
        if text==label:
            l,t,r,b=map(int,re.findall(r"\d+",entry["bounds"]))
            if r>l and b-t>=12:return entry
    return None

def wait(label,timeout=35):
    end=time.monotonic()+timeout
    while time.monotonic()<end:
        entry=visible(label)
        if entry:return entry
        time.sleep(.2)
    raise AssertionError("Control not visible: "+label)

def scroll_find(label):
    size=adb("shell","wm","size")
    dims=re.findall(r"(\d+)x(\d+)",size)
    width,height=map(int,dims[-1])
    for direction in (1,-1):
        for _ in range(8):
            item=visible(label)
            if item:return item
            a,b=(int(height*.80),int(height*.35)) if direction==1 else (int(height*.35),int(height*.80))
            adb("shell","input","swipe",str(width//2),str(a),str(width//2),str(b),"350")
            time.sleep(.2)
    raise AssertionError("Settings control not found: "+label)

def tap(entry):
    if isinstance(entry,str):entry=wait(entry)
    l,t,r,b=map(int,re.findall(r"\d+",entry["bounds"]))
    adb("shell","input","tap",str((l+r)//2),str((t+b)//2))

def settings():
    tap("Historique")
    tap("Paramètres")
    wait("Paramètres")

def capture(name):
    folder=Path("android-ui-screenshots");folder.mkdir(exist_ok=True)
    pixels=subprocess.check_output(["adb","exec-out","screencap","-p"],timeout=35)
    assert pixels.startswith(b"\x89PNG\r\n\x1a\n")
    (folder/(name+".png")).write_bytes(pixels)

def verify_theme(theme):
    end=time.monotonic()+15
    while time.monotonic()<end:
        files=adb("shell","run-as",PKG,"ls","shared_prefs").splitlines()
        for f in files:
            if not f.endswith(".xml"):continue
            xml=adb("shell","run-as",PKG,"cat","shared_prefs/"+f.strip())
            try:root=ET.fromstring(xml)
            except ET.ParseError:continue
            value=root.find("string[@name='theme']")
            if value is not None and value.text==theme:return
        time.sleep(.2)
    raise AssertionError("Theme preference not saved: "+theme)

def check_themes():
    settings();tap(scroll_find("Apparence"))
    for name,value in [("Clair","light"),("Sombre OLED","oled"),("Sombre","dark")]:
        tap(wait(name));verify_theme(value)
        wait("Apparence");wait("Sombre OLED")
        capture("13-theme-"+value)
    tap("Retour");tap("Retour")
    wait("Historique")
    print("PASS : trois thèmes natifs persistants et recréation de l’interface",flush=True)

def check_webui():
    settings();tap(scroll_find("WebUI"))
    tap("Démarrer WebUI");wait("Ouvrir WebUI")
    tap("Afficher le lien sécurisé")
    end=time.monotonic()+25
    secret=None
    while time.monotonic()<end:
        for text,entry in nodes():
            m=re.search(r"http://127\.0\.0\.1:1420/#([0-9a-f]{64})",text)
            if m:secret=m.group(1);break
        if secret:break
        time.sleep(.2)
    assert secret,"WebUI session token unavailable"
    adb("shell","input","keyevent","4")
    port=adb("forward","tcp:0","tcp:1420").strip()
    assert port.isdigit()
    base="http://127.0.0.1:"+port
    opener=urllib.request.build_opener(urllib.request.ProxyHandler({}))
    def req(path,body=None,authenticated=True,host="127.0.0.1:1420",origin=None):
        headers={"Host":host}
        if authenticated:headers["X-Claude-Token"]=secret
        if origin is not None:headers["Origin"]=origin
        data=None
        if body is not None:data=json.dumps(body).encode();headers["Content-Type"]="application/json"
        request=urllib.request.Request(base+path,data=data,headers=headers)
        try:
            with opener.open(request,timeout=15) as result:
                raw=result.read();return result.status,raw,result.headers
        except urllib.error.HTTPError as error:return error.code,error.read(),error.headers
    def job(prompt,kind="Texte",limit=300,max_tokens=None):
        payload={"kind":kind,"prompt":prompt}
        if max_tokens is not None:
            payload["max_tokens"]=max_tokens
        code,raw,_=req("/api/generate",payload)
        assert code==200,raw.decode()
        started=json.loads(raw)
        job_id=started["id"]
        assert job_id and started["state"] in ("running","done"), started
        deadline=time.monotonic()+limit
        status=started
        while time.monotonic()<deadline:
            code,raw,_=req("/api/status");assert code==200
            status=json.loads(raw)
            assert status["id"]==job_id, "Unexpected WebUI job"
            if status["state"]=="done":return status
            if status["state"]=="error":raise AssertionError(status["message"])
            time.sleep(.7)
        print("WebUI timeout:",status.get("state"),status.get("message"),flush=True)
        print(adb("logcat","-d","-s","ClaudeNative:D","AndroidRuntime:E")[-12000:],flush=True)
        if status.get("webBusy"):
            req("/api/stop",{})
        raise AssertionError("WebUI job timeout")
    try:
        assert req("/api/status",authenticated=False)[0]==403
        assert req("/api/status",host="evil.example:1420")[0]==403
        assert req("/api/status",origin="https://evil.example")[0]==403
        code,page,headers=req("/",authenticated=False)
        assert code==200 and b"WebUI" in page and "Content-Security-Policy" in headers
        assert req("/app.js",authenticated=False)[0]==200
        assert req("/style.css",authenticated=False)[0]==200
        assert req("/api/generate",{"kind":"Inconnu","prompt":"test"})[0]==400
        assert job("/calcul 2+3*4",limit=20)["answer"]=="14"
        assert "Information" in job("/memoriser Je prefere le the",limit=20)["answer"]
        # Validate the optional budget and keep actual GGUF inference in CI.
        # A tiny answer should not consume the default 384-token budget on
        # CPU-only emulators. The production default is unchanged.
        for invalid in (0,15,385,1.5,"32"):
            assert req("/api/generate",{"kind":"Texte","prompt":"test","max_tokens":invalid})[0]==400
        assert req("/api/generate",{"kind":"Image","prompt":"test","max_tokens":32})[0]==400
        # First reproduce the previously published, short real inference.
        # This fails immediately if the native scheduler is stuck; it does
        # not rely solely on a very expensive prefill on a 2-vCPU emulator.
        response=job("Reply with OK",max_tokens=32)
        assert response["answer"].strip()
        log=adb("logcat","-d","-s","ClaudeNative:D")
        assert "prefill finished;" in log
        assert re.search(r"adaptive policy; threads=[1-3] batch=2048 ubatch=(128|256) pool=(internal|external)",log)
        # Exercise additional prompt context without turning a UI smoke
        # test into a 560-token prefill benchmark on a single-thread CPU.
        response=job((" test"*80)+"\nReply with OK",max_tokens=16)
        assert response["answer"].strip()
        log=adb("logcat","-d","-s","ClaudeNative:D")
        timings=re.findall(r"prefill finished; prompt_tokens=(\d+) elapsed_ms=(\d+)",log)
        assert any(int(tokens)>80 for tokens,_ in timings), "Additional prompt context was not evaluated"
        print("PASS : deux inférences GGUF réelles et mesure du préremplissage",flush=True)
        Path("android-ui-metrics","webui-prefill-timings.txt").write_text(log,encoding="utf-8")
        assert req("/api/new",{"kind":"Texte"})[0]==200
        print("PASS : WebUI HTTP authentifié, calculatrice, mémoire et inférence GGUF locale",flush=True)
        capture("14-webui-parametres")
        tap(scroll_find("Arrêter WebUI"))
        wait("Démarrer WebUI")
        try:req("/api/status")
        except (OSError,urllib.error.URLError):pass
        else:raise AssertionError("WebUI server still listening after stop")
    finally:
        adb("forward","--remove","tcp:"+port)
    tap("Retour")
    tap(scroll_find("Mémoire de l’IA"))
    wait("Je prefere le the")
    enabled=wait("Utiliser la mémoire")
    assert enabled.get("checked")=="true"
    tap(enabled)
    assert wait("Utiliser la mémoire").get("checked")=="false"
    tap(scroll_find("Tout supprimer"))
    # Native confirmation is localized; match its positive button.
    for text,node in nodes():
        if node.get("resource-id")=="android:id/button1" and text.casefold()=="supprimer":
            tap(node);break
    else:raise AssertionError("Memory deletion confirmation missing")
    wait("Utiliser la mémoire")
    assert not visible("Je prefere le the")
    tap("Retour");tap("Retour")
    wait("Historique")
    print("PASS : mémoire consultable, désactivation et suppression",flush=True)
