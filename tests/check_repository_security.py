"""Lightweight guard over tracked files and CI invariants, not a full secret audit.

Never print matched values. The checks run on a read-only checkout on every
PR and on main. Historical copies, account access and repository settings
must be audited separately by the owner.
"""
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
CERT = "4736ddc8df4586cd8010c69d44384e6a469d11990271a26bd3a46c6d5f2dc19b"
KEY_EXTENSIONS = {".jks", ".keystore", ".p12", ".pfx", ".pem", ".key",
                  ".pkcs12", ".jceks", ".kdbx"}
PRIVATE_NAMES = {"id_rsa", "id_ed25519", "password.txt", "credentials.json",
                 "secrets.json", "service-account.json"}
PATTERNS = [
    ("private key", re.compile(rb"-----BEGIN (?:[A-Z0-9 ]+ )?PRIVATE KEY-----")),
    ("GitHub token", re.compile(rb"\bgh[pousr]_[A-Za-z0-9]{36,255}\b")),
    ("GitHub fine-grained token", re.compile(rb"\bgithub_pat_[A-Za-z0-9_]{50,255}\b")),
    ("AWS access key", re.compile(rb"\b(?:AKIA|ASIA)[A-Z0-9]{16}\b")),
    ("Slack token", re.compile(rb"\bxox[baprs]-[A-Za-z0-9-]{20,}\b")),
    ("Hugging Face token", re.compile(rb"\bhf_[A-Za-z0-9]{30,}\b")),
]

def private_path(name):
    p = Path(name)
    leaf = p.name.lower()
    return (p.suffix.lower() in KEY_EXTENSIONS or leaf in PRIVATE_NAMES
            or (leaf.startswith(".env") and leaf not in {".env.example", ".env.sample"})
            or any(part.lower() == "claude-signing" for part in p.parts)
            or name.startswith(("desktop/data/", "desktop/backups/", "data/", "backups/")))

def secret_kind(data):
    return next((kind for kind, pattern in PATTERNS if pattern.search(data)), None)

def workflows_errors():
    errors = []
    folder = ROOT / ".github" / "workflows"
    for path in sorted(folder.glob("*.y*ml")):
        name = path.name
        src = path.read_text(encoding="utf-8")
        if re.search(r"(?m)^\s*pull_request_target\s*:", src):
            errors.append(name + ": pull_request_target forbidden")
        if re.search(r"(?m)^\s*secrets\s*:\s*inherit\s*(?:#.*)?$", src):
            errors.append(name + ": unrestricted secrets inheritance")
        if re.search(r"(?m)^\s*permissions\s*:\s*write-all", src):
            errors.append(name + ": write-all forbidden")
        for line in src.splitlines():
            m = re.match(r"\s*(?:-\s*)?uses:\s*([^\s#]+)", line)
            if not m:
                continue
            action = m[1]
            if action.startswith("./"):
                continue
            if not re.fullmatch(r"[^@\s]+@[0-9a-f]{40}", action):
                errors.append(name + ": unpinned action " + action)
        for checkout in re.finditer(r"(?m)^\s*-\s*uses:\s*actions/checkout@[a-f0-9]{40}[^\n]*\n([^\n]*\n[^\n]*)", src):
            if "persist-credentials: false" not in checkout[1]:
                errors.append(name + ": checkout credentials must not persist")
        if name != "desktop.yml" and re.search(r"(?m)^\s*contents:\s*write", src):
            errors.append(name + ": publication permission outside publisher")
    desktop = (folder / "desktop.yml").read_text(encoding="utf-8")
    android = (folder / "android.yml").read_text(encoding="utf-8")
    if len(re.findall(r"(?m)^\s*contents:\s*write\s*$", desktop)) != 1:
        errors.append("desktop.yml: only one job may write contents")
    publisher = desktop.split("\n  release:\n", 1)[-1]
    if "actions/checkout@" in publisher:
        errors.append("desktop.yml: publisher must not check out source")
    if "artifacts/IA-Locale-Studio-Linux-x64/IA-Locale-Studio-Linux --version" in publisher:
        errors.append("desktop.yml: publisher must not execute a build artifact")
    if CERT not in publisher or '[[ "$mode" == production ]]' not in publisher:
        errors.append("desktop.yml: production certificate lock missing")
    if CERT not in android:
        errors.append("android.yml: production certificate lock missing")
    return errors

def main():
    # Synthetic test values assembled at runtime so no real credentials
    # are ever added to the repository.
    assert private_path("nested/.env.production")
    assert private_path("signing/release.p12")
    assert not private_path(".env.example")
    assert secret_kind(b"gh" + b"p_" + b"A" * 36) == "GitHub token"
    assert secret_kind(b"-----BEGIN " + b"PRIVATE KEY-----") == "private key"
    assert secret_kind(b"secrets.IA_ANDROID_KEYSTORE_B64") is None
    tracked = subprocess.check_output(["git", "ls-files", "-z"], cwd=ROOT)
    errors = []
    count = 0
    for raw in tracked.split(b"\0"):
        if not raw:
            continue
        name = raw.decode("utf-8", errors="surrogateescape")
        if private_path(name):
            errors.append("Sensitive tracked path: " + name)
            continue
        path = ROOT / name
        if not path.is_file() or path.is_symlink():
            continue
        count += 1
        # The repository contains source and small branding images only.
        # Fail explicitly instead of silently skipping a large tracked file.
        if path.stat().st_size > 16 * 1024 * 1024:
            errors.append("Tracked file exceeds scan limit: " + name)
            continue
        match = secret_kind(path.read_bytes())
        if match:
            errors.append("Possible " + match + " in " + name)
    errors.extend(workflows_errors())
    if errors:
        print("\n".join(errors), file=sys.stderr)
        return 1
    print(f"PASS: {count} tracked files checked; CI pins, credentials and signing guard")
    return 0

if __name__ == "__main__":
    sys.exit(main())
