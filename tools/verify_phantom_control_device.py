"""Install the verified release candidate and exercise real HTTPS enrollment."""
import hashlib
import json
import os
import pathlib
import re
import subprocess
import sys
import time
import urllib.parse
import xml.etree.ElementTree as ET

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / 'control-qa'))
from device_rotation import png_dimensions, verify_both_orientations
from ui_nodes import find_node, focused_editor
from select_phantom_control_previous import valid_previous

PACKAGE = 'pro.veor.phantomcontrol'
EVIDENCE = pathlib.Path('control-signed-evidence')


def adb(*args, timeout=20):
    return subprocess.check_output(['adb', *args], stderr=subprocess.STDOUT, timeout=timeout)


def window_dump():
    adb('shell', 'uiautomator', 'dump', '/sdcard/control-signed.xml')
    return adb('shell', 'cat', '/sdcard/control-signed.xml')


def wait_for(accept, timeout=45):
    expires = time.monotonic() + timeout
    while time.monotonic() < expires:
        try:
            root = ET.fromstring(window_dump())
        except (subprocess.SubprocessError, ET.ParseError):
            time.sleep(.4)
            continue
        matched = accept(root)
        if matched is not None:
            return matched
        time.sleep(.4)
    raise RuntimeError('Android control did not reach the expected state')


def tap(label):
    tap_node(wait_for(lambda root: find_node(root, label, actionable=True)))


def tap_node(node):
    x1, y1, x2, y2 = map(int, re.findall(r'\d+', node.get('bounds')))
    adb('shell', 'input', 'tap', str((x1 + x2) // 2), str((y1 + y2) // 2))


def enter(label, value, *, visible):
    tap(label)
    wait_for(focused_editor)
    adb('shell', 'input', 'text', value)
    if visible:
        wait_for(lambda root: focused_editor(root, value))
    if b'mInputShown=true' in adb('shell', 'dumpsys', 'input_method'):
        adb('shell', 'input', 'keyevent', '4')


def verified_artifact(directory, source=None):
    apk = directory / 'phantom-control.apk'
    metadata = json.loads((directory / 'verification.json').read_text())
    if source and (directory / 'source-sha.txt').read_text().strip() != source:
        raise ValueError('Candidate source revision mismatch')
    with apk.open('rb') as file:
        if hashlib.file_digest(file, 'sha256').hexdigest() != metadata['apkSha256']:
            raise ValueError('Candidate digest mismatch')
    return apk, metadata


def start():
    def inspect(root):
        system_messages = [n.get('text', '') for n in root.iter('node') if n.get('package') == 'android']
        failures = [message for message in system_messages
                    if "isn't responding" in message or "keeps stopping" in message]
        if failures:
            if failures != ["Quickstep isn't responding"]:
                raise RuntimeError('Unexpected Android application ANR or crash')
            close = find_node(root, 'Close app', actionable=True)
            if close is None or close.get('package') != 'android':
                raise RuntimeError('Launcher ANR has no Android recovery control')
            return 'launcher', close
        for label in ('Подключение', 'Меню'):
            control = find_node(root, label, actionable=True)
            if control is not None and control.get('package') == PACKAGE:
                return label, control

    adb('shell', 'am', 'start', '-W', '-n', PACKAGE + '/.MainActivity')
    route, button = wait_for(inspect)
    if route == 'launcher':
        (EVIDENCE / 'launcher-anr.png').write_bytes(adb('exec-out', 'screencap', '-p'))
        tap_node(button)
        time.sleep(1)
        adb('shell', 'am', 'start', '-W', '-n', PACKAGE + '/.MainActivity')
        route, button = wait_for(inspect)
        if route == 'launcher':
            raise RuntimeError('Android emulator launcher ANR recurred after recovery')
    tap_node(button)
    if route == 'Меню':
        tap('Настройки')


def selected_graphite(root):
    node = find_node(root, 'Графит', actionable=True)
    if node is not None and 'true' in (node.get('selected'), node.get('checked')):
        return node
    return None


def swipe_up():
    width, height = png_dimensions(adb('exec-out', 'screencap', '-p'))
    x=width//2
    adb('shell','input','swipe',str(x),str(int(height*.76)),str(x),str(int(height*.3)),'350')


def wait_for_selected_graphite():
    for attempt in range(5):
        try:
            return wait_for(selected_graphite, timeout=6)
        except RuntimeError:
            if attempt==4:raise
            swipe_up()
    raise RuntimeError('Theme setting is not reachable')


def verify_installed_apk(metadata):
    paths = adb('shell', 'pm', 'path', PACKAGE).decode().splitlines()
    if len(paths) != 1 or not re.fullmatch(r'package:/data/app/[A-Za-z0-9_./=+~-]+/base\.apk', paths[0]):
        raise RuntimeError('Expected the single installed PHANTOM CONTROL APK')
    digest = adb('shell', 'sha256sum', paths[0].removeprefix('package:')).decode().split()[0]
    if digest != metadata['apkSha256']:
        raise RuntimeError('Installed APK bytes differ from the signed artifact')
    package = adb('shell', 'dumpsys', 'package', PACKAGE).decode()
    code = re.search(r'^\s*versionCode=(\d+)\b', package, re.M)
    name = re.search(r'^\s*versionName=(\S+)\s*$', package, re.M)
    if code is None or name is None or (int(code[1]), name[1]) != (metadata['versionCode'], metadata['versionName']):
        raise RuntimeError('Installed Android version differs from the artifact')


def observe_settings(orientation):
    wait_for_selected_graphite()
    (EVIDENCE / f'settings-{orientation}.png').write_bytes(adb('exec-out', 'screencap', '-p'))


def main(candidate):
    endpoint = os.environ['PC_ACCEPTANCE_ENDPOINT']
    url = urllib.parse.urlsplit(endpoint)
    if (url.scheme, url.path) != ('https', '/phantom-control') or not url.hostname:
        raise ValueError('An explicit HTTPS deployment endpoint is required')
    apk, metadata = verified_artifact(candidate, os.environ['GITHUB_SHA'])
    previous = candidate.with_name('previous')
    prior_apk, prior = verified_artifact(previous)
    if not valid_previous(metadata, prior):
        raise ValueError('Previous signed version is not adjacent')
    EVIDENCE.mkdir(exist_ok=True)
    adb('shell', 'settings', 'put', 'secure', 'show_ime_with_hard_keyboard', '0')
    adb('shell', 'input', 'keyevent', '82')
    adb('install', '-r', str(prior_apk), timeout=120)
    verify_installed_apk(prior)
    start()
    tap('Графит')
    wait_for_selected_graphite()
    adb('shell', 'am', 'force-stop', PACKAGE)
    adb('install', '-r', str(apk), timeout=120)
    verify_installed_apk(metadata)
    start()
    verify_both_orientations(adb, observe_settings)
    print('SIGNED_UPGRADE_OVER_PREVIOUS_PRESERVED_SETTINGS_IN_BOTH_ORIENTATIONS')
    adb('shell', 'am', 'force-stop', PACKAGE)
    start()
    enter('HTTPS-адрес', endpoint, visible=True)
    enter('Одноразовый код', 'A' * 43, visible=False)
    tap('Подключить')
    wait_for(lambda root: find_node(root, 'Код недействителен, использован или истёк. Получите новый код.'))
    print('SIGNED_APK_INSTALLED; REAL_PUBLIC_HTTPS; INVALID_PAIRING_REJECTED')
    (EVIDENCE / 'result.json').write_text(json.dumps({
        'current': {**metadata, 'sourceSha': os.environ['GITHUB_SHA']},
        'previous': {**prior, 'sourceSha': (previous / 'source-sha.txt').read_text().strip()},
        'tested': ['installed bytes and version', 'settings preserved', 'both orientations',
                   'invalid pairing rejected via public HTTPS'],
    }, sort_keys=True, indent=2) + '\n')


if __name__ == '__main__':
    try:
        main(pathlib.Path(sys.argv[1]))
    except Exception:
        if EVIDENCE.is_dir():
            try:
                (EVIDENCE / 'failure.png').write_bytes(adb('exec-out', 'screencap', '-p'))
                (EVIDENCE / 'failure.xml').write_bytes(window_dump())
            except subprocess.SubprocessError:
                pass
        raise
