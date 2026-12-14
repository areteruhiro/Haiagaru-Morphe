"""Check the native Haiagaru entry on an isolated APK, using Frida and ADB."""
import re
import subprocess
import sys
import time
from pathlib import Path
from xml.etree import ElementTree as ET

import frida

serial, version = sys.argv[1:]
if version not in {"191", "226", "242"}:
    raise SystemExit("Expected 191, 226, or 242")
package = f"jp.co.airfront.android.a2chMate.haiagaru.settingsdirectreview{version}"
stock = "jp.syoboi.a2chMate.activity.SettingActivity"
haiagaru = "app.morphe.extension.chmate.HaiagaruSettingsActivity"
dump_path = "/sdcard/haiagaru-settings-direct-review.xml"


def adb(*args):
    return subprocess.check_output(["adb", "-s", serial, *args], timeout=25)


def wait_for_activity(activity):
    for _ in range(20):
        state = adb("shell", "dumpsys", "activity", "activities").decode(errors="replace")
        if any("ResumedActivity" in line and f"{package}/{activity}" in line for line in state.splitlines()):
            return
        time.sleep(0.3)
    raise RuntimeError(f"{activity} did not resume")


def read_settings():
    adb("shell", "uiautomator", "dump", dump_path)
    return ET.fromstring(adb("exec-out", "cat", dump_path))


def tap_entry():
    for _ in range(3):
        tree = read_settings()
        for node in tree.iter("node"):
            if node.get("text") not in {"Haiagaru設定", "Haiagaru settings"}:
                continue
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "")))
            if x1 < x2 and y1 < y2:
                adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
                return
    raise RuntimeError("Haiagaru settings entry not found")


adb("shell", "am", "start", "-W", "-n", f"{package}/jp.syoboi.a2chMate.activity.HomeActivity")
pid = int(adb("shell", "pidof", package).split()[0])
session = frida.get_device_manager().get_device(serial, timeout=15).attach(pid)
script = None
try:
    # Generate this bundle with prepare-frida-verification.ps1 -Checks frida-settings-ui-route.
    bundle = Path("build/frida-verification/frida-settings-ui-route.bundle.js")
    script = session.create_script(bundle.read_text(encoding="utf-8"))
    script.load()
    script.exports_sync.open("haiagaru")
    wait_for_activity(stock)
    tap_entry()
    wait_for_activity(haiagaru)
    print(version, "direct route:", script.exports_sync.assertdirect())
    adb("shell", "input", "keyevent", "4")
    wait_for_activity(stock)
    script.exports_sync.stock()
    script.exports_sync.clear()
    tap_entry()
    for _ in range(3):
        if any(node.get("text") in {"Haiagaru更新履歴", "Haiagaru update history"}
               for node in read_settings().iter("node")):
            break
    else:
        raise RuntimeError("ChMate UI preference page did not open")
    print(version, "stock route:", script.exports_sync.assertstock())
finally:
    try:
        if script is not None:
            script.exports_sync.dispose()
    finally:
        session.detach()
