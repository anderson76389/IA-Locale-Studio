"""Only clean up published releases, never tags, branches or drafts."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile

REPO = "anderson76389/IA-Locale-Studio"
FILES = {"IA-Locale-Studio.exe", "IA-Locale-Studio-Linux", "IA-Locale-Studio.apk"}
KEEP = 4


def require(condition):
    if not condition:
        raise RuntimeError("État inattendu, nettoyage interrompu")


def api(path, *args):
    return subprocess.check_output(["gh", "api", "repos/" + REPO + "/" + path, *args])


def plan(rows, latest, tag):
    public = sorted((r for r in rows if not r["draft"]),
                    key=lambda r: (r["published_at"], r["id"]), reverse=True)
    require(public and public[0]["id"] == latest["id"] and public[0]["tag_name"] == tag)
    require(len({r["id"] for r in public}) == len(public))
    for r in public[:KEEP]:
        require(not r["prerelease"] and len(r["assets"]) == 4)
        require({a["name"] for a in r["assets"] if a["state"] == "uploaded"
                 and a["size"] > 0} == FILES | {"SHA256SUMS.txt"})
    return public[:KEEP], public[KEEP:]


def verify(folder):
    lines = (folder / "SHA256SUMS.txt").read_text().splitlines()
    sums = {name.lstrip("*"): digest for digest, name in (line.split() for line in lines)}
    require(len(lines) == len(FILES) and set(sums) == FILES)
    for name in FILES:
        with (folder / name).open("rb") as stream:
            require(hashlib.file_digest(stream, "sha256").hexdigest() == sums[name])


def inventory(tag):
    pages = json.loads(api("releases?per_page=100", "--paginate", "--slurp"))
    return plan([r for page in pages for r in page], json.loads(api("releases/latest")), tag)


def identity(rows):
    return [(r["id"], r["tag_name"], sorted(a["id"] for a in r["assets"])) for r in rows]


def clean(tag):
    keep, old = inventory(tag)
    for r in keep:
        with tempfile.TemporaryDirectory() as folder:
            subprocess.run(["gh", "release", "download", r["tag_name"], "--repo", REPO,
                            "--dir", folder], check=True)
            verify(Path(folder))
            print("Vérifiée", r["tag_name"], flush=True)
    for r in reversed(old):
        # Re-read after downloads and before each removal, including retries.
        current, candidates = inventory(tag)
        require(identity(current) == identity(keep) and identity([r])[0] in identity(candidates))
        require(json.loads(api("git/ref/heads/main"))["object"]["sha"] == os.environ["GITHUB_SHA"])
        api("releases/" + str(int(r["id"])), "--method", "DELETE")
        print("Publication retirée", r["tag_name"], flush=True)
    current, remaining = inventory(tag)
    require(identity(current) == identity(keep) and not remaining)
    print("Versions conservées", [r["tag_name"] for r in keep])


if __name__ == "__main__":
    require(os.environ["GITHUB_REPOSITORY"] == REPO and os.environ["GITHUB_REF"] == "refs/heads/main")
    clean("v" + os.environ["STUDIO_VERSION"])
