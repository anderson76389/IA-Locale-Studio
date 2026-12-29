"""Run one built-in Studio media preset through ComfyUI with its real weights.

Studio builds the workflow itself, exactly as for a user in simple mode.
The CPU replaces a graphics card: this proves the result, not the speed.
"""
import argparse, hashlib, json, pathlib, subprocess, sys, tempfile, time
import urllib.request

HF="https://huggingface.co/"
WAN="Comfy-Org/Wan-2.1/resolve/ddc3310a3aea914622253a6ef0f14b114ef62f3d/split_files/"
WEIGHTS={
    "image":[(HF+"Comfy-Org/stable-diffusion-1.5/resolve/9cfd069101959ca3828bf9c04a4419870832b74f/v1-5-pruned-emaonly-fp16.safetensors",
              "checkpoints","e9476a13728cd75d8279f6ec8bad753a66a1957ca375a1464dc63b37db6e3916")],
    "video":[(HF+WAN+"diffusion_models/wan2.1_t2v_1.3B_fp16.safetensors","diffusion_models",
              "be531024cd9018cb5b48c40cfbb6a6191645b1c792eb8bf4f8c1c6e10f924dc5"),
             (HF+WAN+"text_encoders/umt5_xxl_fp8_e4m3fn_scaled.safetensors","text_encoders",
              "c3355d30191f1f066b26d93fba017ae9809dce6c627dda5f6a66eaa651204f68"),
             (HF+WAN+"vae/wan_2.1_vae.safetensors","vae",
              "2fc39d31359a4b0a64f55876d8ff7fa8d780956ae2cb13463b0223e15148976b")],
    "musique":[(HF+"Comfy-Org/ACE-Step/resolve/ea4f3d349e84d5c098cc8e8b904a30fde59fc99a/all_in_one/ace_step_v1_3.5b.safetensors",
                "checkpoints","f07cad74c4adce52ca14ca1bdf74cf3c14cbafb0823b95eca4459467fa369f40")],
}
PROMPTS={"image":"a lighthouse beside the sea at sunset, detailed photograph",
         "video":"waves rolling onto a sandy beach under a blue sky",
         "musique":"calm piano, soft, instrumental, 80 bpm"}

def download(kind,comfy):
    for url,folder,digest in WEIGHTS[kind]:
        target=comfy/"models"/folder/url.rsplit("/",1)[1]
        subprocess.run(["curl","-fsSL","--retry","3",url,"-o",str(target)],check=True)
        with target.open("rb") as stream:
            assert hashlib.file_digest(stream,"sha256").hexdigest()==digest,f"Unexpected weights: {target.name}"
        print("Modèle vérifié :",target.name,target.stat().st_size,"octets",flush=True)

opener=urllib.request.build_opener(urllib.request.ProxyHandler({}))
def request(url,body=None,token=None):
    headers={"Content-Type":"application/json"}
    if token:headers["X-Studio-Token"]=token
    data=None if body is None else json.dumps(body).encode()
    with opener.open(urllib.request.Request(url,data,headers),timeout=90) as r:return json.load(r)

def ready(url,process):
    for _ in range(180):
        if process.poll() is not None:raise RuntimeError(f"Process exited {process.returncode}: {url}")
        try:return request(url)
        except (OSError,ValueError):time.sleep(1)
    raise TimeoutError(url)

def workflow(api,token,kind):
    if kind=="image":
        name=request(api+"comfy/checkpoints",token=token)
        name=name["checkpoints"] if isinstance(name,dict) else name
        return request(api+"comfy/image-workflow",{"checkpoint":name[0],"size":512,"shape":"square"},token)
    found=request(api+"comfy/media-inventory?kind="+kind,token=token)
    assert not found["missing"],found
    q={"model":found["model"][0],"seconds":2 if kind=="video" else 10}
    if kind=="video":q.update(clip=found["clip"][0],vae=found["vae"][0],size=480,fps=12)
    return request(api+"comfy/media-workflow?kind="+kind,q,token)

def check(kind,out):
    import av
    import numpy as np
    from PIL import Image
    if kind=="image":
        pixels=np.asarray(Image.open(out).convert("RGB"),dtype=float)
        assert pixels.shape==(512,512,3) and pixels.std()>10,(pixels.shape,pixels.std())
        return f"512 x 512, contraste {pixels.std():.1f}"
    with av.open(str(out)) as f:
        if kind=="video":
            frames=[x.to_ndarray(format="rgb24").astype(float) for x in f.decode(video=0)]
            motion=abs(frames[0]-frames[-1]).mean()
            assert len(frames)==25 and frames[0].shape==(480,480,3),(len(frames),frames[0].shape)
            assert frames[0].std()>10 and motion>1,(frames[0].std(),motion)
            return f"{len(frames)} images de 480 x 480, mouvement {motion:.1f}"
        rate=f.streams.audio[0].rate
        audio=np.concatenate([x.to_ndarray().reshape(-1) for x in f.decode(audio=0)]).astype(float)
        channels=f.streams.audio[0].channels
    seconds=len(audio)/rate/channels
    level=audio.std()/max(1e-9,abs(audio).max())
    assert 9<seconds<11 and level>.01,(seconds,level)
    return f"{seconds:.1f} s à {rate} Hz, niveau relatif {level:.2f}"

def main():
    p=argparse.ArgumentParser()
    p.add_argument("kind",choices=WEIGHTS)
    for name in ("studio","comfy","results"):p.add_argument("--"+name,type=pathlib.Path,required=True)
    a=p.parse_args()
    comfy,results=a.comfy.resolve(),a.results.resolve()
    results.mkdir(parents=True,exist_ok=True)
    download(a.kind,comfy)
    processes=[]
    with tempfile.TemporaryDirectory() as tmp,open(results/"comfy.log","w") as log:
        try:
            processes.append(subprocess.Popen([sys.executable,str(comfy/"main.py"),"--cpu","--listen","127.0.0.1","--port","8188"],stdout=log,stderr=subprocess.STDOUT))
            ready("http://127.0.0.1:8188/system_stats",processes[-1])
            processes.append(subprocess.Popen([str(a.studio.resolve()),"-no-browser","-root",tmp,"-port","14442"],stdout=subprocess.DEVNULL))
            api="http://127.0.0.1:14442/api/"
            token=ready(api+"session",processes[-1])["token"]
            graph=workflow(api,token,a.kind)
            if a.kind=="video":
                # A 4-core CPU needs 7 minutes per step: 30 steps exceed the
                # Studio limit of two hours. Only the step count changes.
                sampler=next(n for n in graph.values() if n["class_type"]=="KSampler")
                print(f"Vidéo : 8 étapes au lieu de {sampler['inputs']['steps']} sur processeur",flush=True)
                sampler["inputs"]["steps"]=8
            start=time.monotonic()
            request(api+"generate",{"kind":a.kind,"prompt":PROMPTS[a.kind],"workflow":graph,"trusted":True},token)
            # Studio itself stops a generation after two hours.
            while (job:=request(api+"job",token=token))["state"]=="running":
                assert processes[0].poll() is None,"ComfyUI stopped"
                time.sleep(5)
            assert job["state"]=="done",job
            out=pathlib.Path(tmp)/"data"/"outputs"/job["id"]/job["files"][0]
            (results/out.name).write_bytes(out.read_bytes())
            print(f"PASS {a.kind} avec les vrais modèles : {check(a.kind,out)}, {time.monotonic()-start:.0f} s de calcul CPU",flush=True)
        finally:
            for process in reversed(processes):
                process.terminate()
                try:process.wait(10)
                except subprocess.TimeoutExpired:process.kill();process.wait()

if __name__=="__main__":main()
