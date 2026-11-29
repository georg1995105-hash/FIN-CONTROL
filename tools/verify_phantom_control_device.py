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
from ui_nodes import find_node, focused_editor
from select_phantom_control_previous import valid_previous


def adb(*args, timeout=20):
    return subprocess.check_output(['adb', *args], stderr=subprocess.STDOUT, timeout=timeout)


def wait_for(accept, timeout=45):
    expires = time.monotonic() + timeout
    while time.monotonic() < expires:
        try:
            adb('shell', 'uiautomator', 'dump', '/sdcard/control-signed.xml')
            root = ET.fromstring(adb('shell', 'cat', '/sdcard/control-signed.xml'))
        except (subprocess.SubprocessError, ET.ParseError):
            time.sleep(.4)
            continue
        matched = accept(root)
        if matched is not None:
            return matched
        time.sleep(.4)
    raise RuntimeError('Android control did not reach the expected state')


def tap(label):
    node = wait_for(lambda root: find_node(root, label, actionable=True))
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
    adb('shell', 'settings', 'put', 'secure', 'show_ime_with_hard_keyboard', '0')
    adb('shell', 'input', 'keyevent', '82')
    adb('shell', 'am', 'start', '-W', '-n', 'pro.veor.phantomcontrol/.MainActivity')
    tap('Подключение')


def selected_graphite(root):
    node = find_node(root, 'Графит', actionable=True)
    if node is not None and 'true' in (node.get('selected'), node.get('checked')):
        return node
    return None


def swipe_up():
    size = adb('shell', 'wm', 'size').decode()
    match = re.findall(r'(\\d+)x(\\d+)', size)
    if not match:
        raise RuntimeError('Cannot determine Android display dimensions')
    width,height=map(int,match[-1])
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

def main(candidate):
    endpoint = os.environ['PC_ACCEPTANCE_ENDPOINT']
    url = urllib.parse.urlsplit(endpoint)
    if (url.scheme, url.path) != ('https', '/phantom-control') or not url.hostname:
        raise ValueError('An explicit HTTPS deployment endpoint is required')
    apk, metadata = verified_artifact(candidate, os.environ['GITHUB_SHA'])
    previous = candidate.with_name('previous')
    upgrade = previous.is_dir()
    if upgrade:
        prior_apk, prior = verified_artifact(previous)
        if not valid_previous(metadata, prior):
            raise ValueError('Previous signed version is not adjacent')
        adb('install', '-r', str(prior_apk), timeout=120)
        start()
        tap('Графит')
        wait_for_selected_graphite()
        adb('shell', 'am', 'force-stop', 'pro.veor.phantomcontrol')
    adb('install', '-r', str(apk), timeout=120)
    start()
    if upgrade:
        wait_for_selected_graphite()
        print('SIGNED_UPGRADE_OVER_PREVIOUS_PRESERVED_SETTINGS')
    enter('HTTPS-адрес', endpoint, visible=True)
    enter('Одноразовый код', 'A' * 43, visible=False)
    tap('Подключить')
    wait_for(lambda root: find_node(root, 'Код недействителен, использован или истёк. Получите новый код.'))
    print('SIGNED_APK_INSTALLED; REAL_PUBLIC_HTTPS; INVALID_PAIRING_REJECTED')


if __name__ == '__main__':
    main(pathlib.Path(sys.argv[1]))
