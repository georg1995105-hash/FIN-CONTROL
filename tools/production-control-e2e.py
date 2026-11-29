"""Exercise the existing signed APK against production; publish no private UI data."""
import json
import os
import pathlib
import re
import sys
import urllib.error
import urllib.request

import verify_phantom_control_device as device

SOURCE = '3e5c90d591aef6dc4bcf9f912ba95ee03bb2c52a'
DIGEST = 'b6a26375326e5968635d9b59a03ab35f604d360d82fbd69e19a001ccee493cbe'
OUT = pathlib.Path('control-production-evidence')
stage = 'artifact'


def visible(label, *, actionable=False, timeout=15):
    return device.wait_for(lambda root: device.find_node(root, label, actionable=actionable), timeout)


def scroll_to(label, *, actionable=False):
    for attempt in range(12):
        try:
            return visible(label, actionable=actionable, timeout=3)
        except RuntimeError:
            if attempt == 11:
                raise
            device.swipe_up()


def settings():
    device.tap('Меню')
    device.tap('Настройки')


def history():
    device.tap('Меню')
    device.tap('Быстрые действия')
    device.tap('Обновить список')
    scroll_to('Последние запуски')
    scroll_to('MONITOR — завершено')
    # One visible row is expected; the server independently checks every run ID.
    root = device.ET.fromstring(device.window_dump())
    assert sum(n.get('text') == 'MONITOR — завершено' for n in root.iter('node')) == 1


def main():
    global stage
    endpoint = os.environ['PC_ACCEPTANCE_ENDPOINT']
    assert endpoint == 'https://codex.veor.pro/phantom-control'
    code = os.environ.pop('PC_CONTROL_E2E_PAIR')
    assert re.fullmatch(r'[A-Za-z0-9_-]{43}', code)
    apk, metadata = device.verified_artifact(pathlib.Path('candidate'), SOURCE)
    assert metadata['apkSha256'] == DIGEST
    OUT.mkdir(exist_ok=True)
    # The imported launcher helper may capture an emulator launcher ANR. Keep
    # those diagnostics private; never include full authenticated screens.
    device.EVIDENCE = pathlib.Path(os.environ['RUNNER_TEMP']) / 'private-control-ui'
    device.EVIDENCE.mkdir(exist_ok=True)
    stage = 'public authorization'
    for path in ('/v1/actions', '/v1/actions/save', '/v1/actions/delete',
                 '/v1/actions/run', '/v1/actions/history'):
        request = urllib.request.Request(endpoint + path, data=None if path == '/v1/actions' else b'{}',
                                         headers={'Content-Type': 'application/json'})
        try:
            urllib.request.urlopen(request, timeout=15)
        except urllib.error.HTTPError as error:
            assert error.code == 401
        else:
            raise AssertionError('Unauthenticated quick action accepted')
    stage = 'install exact signed artifact'
    device.adb('shell', 'settings', 'put', 'secure', 'show_ime_with_hard_keyboard', '0')
    device.adb('shell', 'input', 'keyevent', '82')
    device.adb('install', '-r', str(apk), timeout=120)
    device.verify_installed_apk(metadata)
    stage = 'native HTTPS enrollment'
    device.start()
    device.enter('HTTPS-адрес', endpoint, visible=True)
    # No pairing code, token, raw UI dump, screenshot or logcat is published.
    device.enter('Одноразовый код', code, visible=False)
    del code
    device.tap('Подключить')
    visible('Сеанс активен. Срок действия до 12 часов.', timeout=45)
    stage = 'MONITOR from Home'
    device.tap('Главная')
    device.tap_node(scroll_to('MONITOR', actionable=True))
    scroll_to('Результат проверки')
    scroll_to('Состояние сервисов')
    description = device.wait_for(lambda root: next((n.get('text') for n in root.iter('node')
        if re.fullmatch(r'Наблюдение (актуально|устарело)\. Сервисов: \d+; ошибок: \d+; нестабильных: \d+\. Статус: .+\.', n.get('text', ''))), None))
    stage = 'history without duplicate'
    scroll_to('Последние запуски')
    scroll_to('MONITOR — завершено')
    history()
    stage = 'saved session after process restart'
    device.adb('shell', 'am', 'force-stop', device.PACKAGE)
    device.adb('shell', 'am', 'start', '-W', '-n', device.PACKAGE + '/.MainActivity')
    visible('Меню', actionable=True, timeout=45)
    settings()
    visible('Сеанс активен. Срок действия до 12 часов.')
    device.tap('Главная')
    scroll_to('MONITOR', actionable=True)
    history()
    stage = 'revoke test enrollment'
    settings()
    device.tap('Выйти')
    visible('Одноразовый код', timeout=45)
    result = {'passed': True, 'apkSourceSha': SOURCE, 'apkSha256': DIGEST,
              'workflowSha': os.environ['GITHUB_SHA'], 'versionName': '1.0.2', 'versionCode': 27,
              'publicUnauthorizedActions': 5, 'realHttpsEnrollment': True,
              'monitorFromHome': True, 'monitorDescription': description,
              'historyAfterRefreshAndRestart': True, 'visibleMonitorHistoryRows': 1,
              'testSessionRevoked': True, 'installedBytesVerified': True}
    (OUT / 'result.json').write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n')
    print('EXACT_SIGNED_APK_REAL_PRODUCTION_HTTPS_HOME_MONITOR_HISTORY_RESTART_LOGOUT_PASS')


if __name__ == '__main__':
    try:
        main()
    except Exception:
        OUT.mkdir(exist_ok=True)
        (OUT / 'failure.json').write_text(json.dumps({'passed': False, 'stage': stage}) + '\n')
        # Exception arguments can include input commands; never print them.
        print('PRODUCTION_ANDROID_ACCEPTANCE_FAILED_AT: ' + stage, file=sys.stderr)
        sys.exit(1)
