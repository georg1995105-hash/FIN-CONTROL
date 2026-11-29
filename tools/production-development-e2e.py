"""Native signed-APK production acceptance of the owner development lane.

This test uses the real Android UI and the original one-time owner enrollment.
It never prints pairing credentials, tokens, private screens or raw response bodies.
It never merges or releases the generated GitHub change.
"""
import json
import os
import pathlib
import re
import sys
import time
import xml.etree.ElementTree as ET

import verify_phantom_control_device as device

SOURCE = "3e5c90d591aef6dc4bcf9f912ba95ee03bb2c52a"
APK_SHA256 = "b6a26375326e5968635d9b59a03ab35f604d360d82fbd69e19a001ccee493cbe"
ENDPOINT = "https://codex.veor.pro/phantom-control"
PROJECT = "PHANTOM CONTROL · Android"
PROFILE = "gpt-6.2-sol/low"
OLD_ID_PREFIX = "97490e6c"
REQUEST = (
    "Add one clear KDoc sentence to needsProgressPolling explaining why a prepared "
    "candidate must keep polling until its draft pull request and independent "
    "GitHub Actions results arrive. Change comments only and preserve all logic."
)
OUT = pathlib.Path("control-development-evidence")
stage = "artifact"


def all_texts():
    return [node.get("text", "") for node in ET.fromstring(device.window_dump()).iter("node")
            if node.get("text")]


def scroll_to(label, *, actionable=False):
    for attempt in range(16):
        try:
            return device.wait_for(
                lambda root: device.find_node(root, label, actionable=actionable), timeout=3
            )
        except RuntimeError:
            if attempt == 15:
                raise
            device.swipe_up()


def select_model():
    labels = all_texts()
    current = next((t for t in labels if re.fullmatch(r"[a-zA-Z0-9_.-]+/(low|medium|high|xhigh)", t)), None)
    if current == PROFILE:
        return
    if current:
        device.tap_node(scroll_to(current, actionable=True))
    else:
        device.tap_node(scroll_to("Выбрать Codex", actionable=True))
    device.tap_node(scroll_to(PROFILE, actionable=True))


def project_screen():
    device.tap("Меню")
    device.tap("Проекты")
    device.wait_for(lambda root: device.find_node(root, "Репозитории"), timeout=45)
    device.tap_node(scroll_to(PROJECT, actionable=True))
    device.wait_for(lambda root: device.find_node(root, "Самостоятельная разработка"), timeout=45)


def write_request():
    device.tap_node(scroll_to("Что необходимо разработать или исправить", actionable=True))
    device.wait_for(device.focused_editor)
    device.adb("shell", "input", "text", REQUEST.replace(" ", "%s"))
    device.wait_for(lambda root: device.focused_editor(root, REQUEST), timeout=40)
    if b"mInputShown=true" in device.adb("shell", "dumpsys", "input_method"):
        device.adb("shell", "input", "keyevent", "4")


def new_id(root):
    values = [n.get("text", "") for n in root.iter("node")]
    return next((value for value in values if re.fullmatch(r"[0-9a-f]{8}", value)
                 and value != OLD_ID_PREFIX), None)


def await_verified_result(prefix, timeout=1600):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        labels = all_texts()
        if "GitHub Actions: проверка точного коммита пройдена. PR ожидает ревью" in labels:
            return "passed"
        if "GitHub Actions: проверка не пройдена — выпуск запрещён" in labels:
            raise RuntimeError("Independent CI failed")
        if "Публикация требует проверки — автоматическое слияние запрещено" in labels:
            # The prior quarantined request is expected, but the new one is not.
            ids = [t for t in labels if re.fullmatch(r"[0-9a-f]{8}", t)]
            if prefix in ids and (not ids or ids.index(prefix) < ids.index(OLD_ID_PREFIX)
                                  if OLD_ID_PREFIX in ids else True):
                raise RuntimeError("New development candidate entered quarantine")
        try:
            device.tap_node(scroll_to("Обновить ход разработки", actionable=True))
            time.sleep(8)
        except RuntimeError:
            time.sleep(12)
    raise RuntimeError("Timed out before actual Draft PR and exact Actions result")


def main():
    global stage
    if os.environ.get("PC_ACCEPTANCE_ENDPOINT") != ENDPOINT:
        raise RuntimeError("Unexpected production endpoint")
    code = os.environ.pop("PC_CONTROL_E2E_PAIR")
    if not re.fullmatch(r"[A-Za-z0-9_-]{43}", code):
        raise RuntimeError("Owner enrollment unavailable")
    apk, meta = device.verified_artifact(pathlib.Path("candidate"), SOURCE)
    if meta["apkSha256"] != APK_SHA256 or meta["versionCode"] != 27:
        raise RuntimeError("Exact signed code27 artifact mismatch")
    OUT.mkdir(exist_ok=True)
    device.EVIDENCE = pathlib.Path(os.environ["RUNNER_TEMP"]) / "private-development-ui"
    device.EVIDENCE.mkdir(exist_ok=True)
    stage = "install exact signed Android artifact"
    device.adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "0")
    device.adb("install", "-r", str(apk), timeout=120)
    device.verify_installed_apk(meta)
    stage = "native owner enrollment"
    device.start()
    device.enter("HTTPS-адрес", ENDPOINT, visible=True)
    device.enter("Одноразовый код", code, visible=False)
    del code
    device.tap("Подключить")
    device.wait_for(lambda root: device.find_node(
        root, "Сеанс активен. Срок действия до 12 часов."), timeout=50)
    stage = "native development form and file allowlist"
    project_screen()
    device.tap_node(scroll_to("Область изменений", actionable=True))
    device.tap_node(scroll_to("build.gradle.kts", actionable=True))
    select_model()
    write_request()
    stage = "one native development submission"
    device.tap_node(scroll_to("Поручить разработку", actionable=True))
    prefix = device.wait_for(new_id, timeout=110)
    stage = "encrypted session restore and status persistence"
    device.adb("shell", "am", "force-stop", device.PACKAGE)
    device.adb("shell", "am", "start", "-W", "-n", device.PACKAGE + "/.MainActivity")
    device.wait_for(lambda root: device.find_node(root, "Меню", actionable=True), timeout=50)
    project_screen()
    device.wait_for(lambda root: prefix if prefix in
                    [n.get("text") for n in root.iter("node")] else None, timeout=75)
    stage = "real publisher Draft PR and independent exact GitHub CI projected into Android"
    verdict = await_verified_result(prefix)
    stage = "revoke temporary Android owner session"
    device.tap("Меню")
    device.tap("Настройки")
    device.tap("Выйти")
    device.wait_for(lambda root: device.find_node(root, "Одноразовый код"), timeout=50)
    result = {
        "passed": True, "apkSourceSha": SOURCE, "apkSha256": APK_SHA256,
        "packageName": device.PACKAGE, "versionCode": 27,
        "workflowSha": os.environ["GITHUB_SHA"], "newRequestPrefix": prefix,
        "nativeEnrollment": True, "singleNativeSubmission": True,
        "fileScope": "ProjectDevelopment.kt", "offlineStateRestoredAfterForceStop": True,
        "nativeDraftPrExactCiStatus": verdict, "testSessionRevoked": True,
        "installedBytesVerified": True
    }
    (OUT / "result.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
    print("NATIVE_ANDROID_TO_REAL_CODEX_TO_DRAFT_PR_TO_EXACT_CI_PASS")


if __name__ == "__main__":
    try:
        main()
    except Exception:
        OUT.mkdir(exist_ok=True)
        (OUT / "failure.json").write_text(json.dumps({"passed": False, "stage": stage}) + "\n")
        print("PRODUCTION_DEVELOPMENT_E2E_FAILED_AT: " + stage, file=sys.stderr)
        sys.exit(1)
