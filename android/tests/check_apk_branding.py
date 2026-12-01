"""Verify the installed name, original icon and launchable activity.

aapt badging can leave activity label/icon fields empty when they are
resolved from application metadata. Verify the app's resolved values and
the launcher declaration, rather than demanding duplicate values.
"""
import re
import sys
import zipfile
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "fr.ialocale.mobile"
ACTIVITY = PACKAGE + ".MainActivity"
ANDROID = "{http://schemas.android.com/apk/res/android}"
MANIFEST = Path(__file__).resolve().parents[1] / "app/src/main/AndroidManifest.xml"
STRINGS = MANIFEST.parent / "res/values/strings.xml"


def check_badging(badging):
    def fields(prefix):
        line = next((x for x in badging.splitlines() if x.startswith(prefix)), "")
        assert line, f"Missing {prefix} in APK metadata"
        return dict(re.findall(r"([\w-]+)='([^']*)'", line))

    package = fields("package:")
    assert package.get("name") == PACKAGE, f"Unexpected application ID: {package}"
    assert "application-label:'Claude'" in badging.splitlines(), "Wrong application label"
    app = fields("application:")
    assert app.get("label") == "Claude", f"Wrong application label: {app}"
    icon = app.get("icon", "")
    assert icon.startswith("res/") and icon.endswith("/studio_icon.png"), f"Wrong application icon: {icon}"
    launcher = fields("launchable-activity:")
    assert launcher.get("name") == ACTIVITY, f"Unexpected launcher: {launcher}"
    assert launcher.get("label", "") in ("", "Claude"), f"Wrong launcher label: {launcher}"
    launcher_icon = launcher.get("icon", "")
    assert not launcher_icon or launcher_icon == icon, f"Wrong launcher icon: {launcher}"
    return icon


def check_manifest():
    manifest = ET.parse(MANIFEST).getroot()
    app = manifest.find("application")
    assert app is not None
    launcher = next((x for x in app.findall("activity") if x.get(ANDROID + "name") in (".MainActivity", ACTIVITY)), None)
    assert launcher is not None and launcher.get(ANDROID + "exported") == "true"
    for node in (app, launcher):
        assert node.get(ANDROID + "label") == "@string/app_name"
        assert node.get(ANDROID + "icon") == "@drawable/studio_icon"
    assert app.get(ANDROID + "roundIcon") == "@drawable/studio_icon"
    assert any(
        item.find(f"action[@{ANDROID}name='android.intent.action.MAIN']") is not None
        and item.find(f"category[@{ANDROID}name='android.intent.category.LAUNCHER']") is not None
        for item in launcher.findall("intent-filter")
    ), "Launcher intent filter missing"
    label = ET.parse(STRINGS).getroot().find("string[@name='app_name']")
    assert label is not None and label.text == "Claude"


def self_test():
    icon = "res/drawable-nodpi-v4/studio_icon.png"
    base = f"package: name='{PACKAGE}' versionCode='1'\napplication-label:'Claude'\napplication: label='Claude' icon='{icon}'\n"
    explicit = f"launchable-activity: name='{ACTIVITY}' label='Claude' icon='{icon}'\n"
    inherited = f"launchable-activity: name='{ACTIVITY}' label='' icon=''\n"
    assert check_badging(base + explicit) == icon
    assert check_badging(base + inherited) == icon
    for invalid in (
        (base + inherited).replace("application-label:'Claude'", "application-label:'Other'"),
        (base + inherited).replace("studio_icon.png", "other.png"),
        (base + inherited).replace(ACTIVITY, PACKAGE + ".Other"),
        base + inherited.replace("label=''", "label='Other'"),
        base + inherited.replace("icon=''", "icon='res/drawable/other.png'"),
        base,
    ):
        try:
            check_badging(invalid)
        except AssertionError:
            continue
        raise AssertionError("Invalid metadata accepted")
    check_manifest()
    print("PASS: explicit/inherited launcher values; wrong names/icons/activities rejected")


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        self_test()
    else:
        check_manifest()
        icon = check_badging(Path(sys.argv[1]).read_text(encoding="utf-8"))
        with zipfile.ZipFile(sys.argv[2]) as apk:
            assert icon in apk.namelist(), "Resolved icon missing from APK"
        print("PASS: Claude, original launcher icon and application ID")
