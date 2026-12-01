"""Reject accidental changes to the three original logo resources."""
import hashlib
import json
from pathlib import Path

root = Path(__file__).resolve().parents[1]
locked = json.loads((root / "branding/locked-icons.json").read_text(encoding="utf-8"))
expected_paths = {
    "desktop/web/studio-icon.svg",
    "desktop/studio.ico",
    "android/app/src/main/res/drawable-nodpi/studio_icon.png",
}
assert set(locked) == expected_paths, "Incomplete logo lock"
for name, expected in locked.items():
    data = (root / name).read_bytes()
    blob = hashlib.sha1(f"blob {len(data)}\0".encode("ascii") + data).hexdigest()
    assert blob == expected, f"Original logo changed: {name}"
    print(f"OK {name}: {blob}")
