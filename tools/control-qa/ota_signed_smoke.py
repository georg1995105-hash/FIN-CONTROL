"""Exact in-app upgrade flow on temporary release-signed APKs, synthetic HTTPS.

The CI runner injects a temporary trusted CA only into its lab release builds.
No private key, lab APK or certificate is distributed. Production client remains
strictly verified and unchanged.
"""
import hashlib
import json
import pathlib
import re
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET

from fixture import Fixture, Handler
from ui_nodes import find_node, focused_editor

PKG='pro.veor.phantomcontrol'
OUT=pathlib.Path('ota-qa-evidence')
OUT.mkdir(exist_ok=True)

def adb(*args,timeout=30):
    return subprocess.check_output(['adb',*args],stderr=subprocess.STDOUT,timeout=timeout)

def hierarchy():
    adb('shell','uiautomator','dump','/sdcard/control-ota.xml',timeout=25)
    return ET.fromstring(adb('shell','cat','/sdcard/control-ota.xml'))

def wait_for(predicate,limit=45):
    deadline=time.monotonic()+limit
    while time.monotonic()<deadline:
        try:
            root=hierarchy()
            result=predicate(root)
            if result is not None:return result
        except (subprocess.SubprocessError,ET.ParseError):pass
        time.sleep(.6)
    raise AssertionError('Expected Android UI state not reached')

launcher_recovery_count = 0

def recover_emulator_launcher(root):
    """Only recover a known Android launcher ANR; app ANRs and repeated failures fail."""
    global launcher_recovery_count
    system = [n.get('text', '') for n in root.iter('node') if n.get('package') == 'android']
    anrs = [message for message in system
            if "isn't responding" in message or "keeps stopping" in message]
    if not anrs:
        return False
    if anrs != ["Quickstep isn't responding"] or launcher_recovery_count:
        raise AssertionError('Unexpected or repeated system ANR')
    close = find_node(root, 'Close app', actionable=True)
    if close is None or close.get('package') != 'android':
        raise AssertionError('Launcher cannot be recovered safely')
    launcher_recovery_count += 1
    x1,y1,x2,y2 = map(int,re.findall(r'\d+',close.get('bounds')))
    adb('shell','input','tap',str((x1+x2)//2),str((y1+y2)//2))
    time.sleep(1)
    adb('shell','am','start','-W','-n',PKG+'/.MainActivity')
    return True

def locate(text,actionable=True,limit=45,scroll=True):
    end=time.monotonic()+limit
    while time.monotonic()<end:
        try:
            root=hierarchy()
            if recover_emulator_launcher(root):continue
            node=find_node(root,text,actionable=actionable)
            if node is not None:return node
        except (subprocess.SubprocessError,ET.ParseError):pass
        if scroll:
            size=adb('shell','wm','size').decode()
            numbers=re.findall(r'(\d+)x(\d+)',size)
            if numbers:
                w,h=map(int,numbers[-1])
                adb('shell','input','swipe',str(int(w*.7)),str(int(h*.8)),
                    str(int(w*.7)),str(int(h*.3)),'400')
        time.sleep(.6)
    raise AssertionError('Missing control: '+text)

def tap(label,scroll=True):
    item=locate(label,scroll=scroll)
    x1,y1,x2,y2=map(int,re.findall(r'\d+',item.get('bounds')))
    adb('shell','input','tap',str((x1+x2)//2),str((y1+y2)//2))
    time.sleep(.6)

def enter(label,value):
    tap(label,scroll=False)
    wait_for(lambda root: focused_editor(root))
    adb('shell','input','text',value)
    # The Android password field masks its content; confirm successful
    # authentication with the real TLS fixture rather than reading a secret.
    if label!='Одноразовый код':
        wait_for(lambda root: focused_editor(root,value))
    if b'mInputShown=true' in adb('shell','dumpsys','input_method'):
        adb('shell','input','keyevent','4')

def ensure_settings():
    # Initial pairing is already on Settings, while system OPEN after OTA
    # returns to Home. Settings is nested inside the actual Menu navigation.
    root = hierarchy()
    if find_node(root, 'Графит', actionable=True) is not None:
        return
    if find_node(root, 'Меню', actionable=True) is not None:
        tap('Меню', scroll=False)
    tap('Настройки', scroll=False)
    locate('Графит', actionable=True, scroll=False)

def selected_graphite(root):
    item=find_node(root,'Графит',actionable=True)
    if item is not None and 'true' in (item.get('selected'),item.get('checked')):
        return item
    return None

def screenshot(name):
    (OUT/(name+'.png')).write_bytes(adb('exec-out','screencap','-p'))

class OtaHandler(Handler):
    def respond(self,status,payload):
        if self.path=='/v1/status' and status==200:
            payload={**payload,'features':[ *payload['features'], 'ota_candidate_v1']}
        return super().respond(status,payload)
    def do_GET(self):
        if self.path not in ('/v1/updates/manifest','/v1/updates/apk'):
            return super().do_GET()
        with self.server.lock:
            if not self.server.online:return self.respond(503,{})
            if not self.authorized():return self.respond(401,{'error':'Unauthorized'})
            if self.path.endswith('/manifest'):
                return self.respond(200,self.server.update_manifest)
            payload=self.server.update_data
            self.send_response(200)
            self.send_header('Content-Type','application/vnd.android.package-archive')
            self.send_header('Content-Length',str(len(payload)))
            self.send_header('Cache-Control','no-store')
            self.end_headers()
            self.wfile.write(payload)

def system_installer_button(root):
    # Package Installer presents upper-case labels on Android 15 (e.g. UPDATE).
    # Never click arbitrary application content matching an install-like word.
    matches = [
        node for node in root.iter('node')
        if node.get('package') in ('com.android.packageinstaller',
                                   'com.google.android.packageinstaller')
        and node.get('clickable') == 'true'
        and (node.get('text') or '').strip().casefold()
            in ('update','install','обновить','установить')
    ]
    if len(matches) > 1:
        raise AssertionError('Ambiguous Android package installer confirmation')
    return matches[0] if matches else None

def installed_dialog_open(root):
    # The system installer shows an App installed dialog above the launcher.
    # Do not assume am start can remove that system-owned modal.
    package='com.android.packageinstaller'
    labels=[(n.get('text') or '').strip() for n in root.iter('node')
            if n.get('package')==package]
    if 'App installed.' not in labels:
        return None
    buttons=[n for n in root.iter('node') if n.get('package')==package and
             n.get('clickable')=='true' and
             (n.get('text') or '').strip().casefold()=='open']
    if len(buttons)!=1:
        raise AssertionError('Expected exactly one system OPEN control')
    return buttons[0]

def installed_version(code,limit=65):
    deadline=time.monotonic()+limit
    while time.monotonic()<deadline:
        info=adb('shell','dumpsys','package',PKG).decode(errors='replace')
        if re.search(r'\bversionCode='+str(code)+r'\b',info):
            return True
        time.sleep(.75)
    return False

def main(cert,key,older,current,manifest):
    release=json.loads(pathlib.Path(manifest).read_text())
    prior=pathlib.Path(older)
    next_apk=pathlib.Path(current)
    data=next_apk.read_bytes()
    assert len(data)==release['bytes'] and hashlib.sha256(data).hexdigest()==release['apkSha256']
    assert release['channel']=='candidate' and release['versionCode'] >= 2
    previous_code = release['previousVersionCode']
    assert previous_code == release['versionCode'] - 1
    service=Fixture(cert,key,prefix='/phantom-control')
    service.RequestHandlerClass=OtaHandler
    service.update_manifest=release
    service.update_data=data
    thread=threading.Thread(target=service.serve_forever,daemon=True);thread.start()
    try:
        adb('install','-r',str(prior),timeout=140)
        assert installed_version(previous_code,15), 'Initial signed release has the wrong version'
        # Deliberately deny the permission: the user must pass through the real
        # Android unknown-sources screen, not an already-granted app-op.
        adb('shell','appops','set',PKG,'REQUEST_INSTALL_PACKAGES','ignore')
        adb('shell','am','start','-W','-n',PKG+'/.MainActivity')
        locate('Подключите персональный сервер, чтобы увидеть задачи, квоты и сервисы.',actionable=False,scroll=False)
        tap('Подключение',scroll=False)
        enter('HTTPS-адрес','https://10.0.2.2:38443/phantom-control/')
        enter('Одноразовый код',service.issue())
        tap('Подключить',scroll=False)
        locate('Сеанс активен. Срок действия до 12 часов.',actionable=False,scroll=False)
        ensure_settings()
        tap('Графит')
        wait_for(selected_graphite)
        screenshot('01-prior-version-theme')
        tap('Проверить обновления')
        locate('Доступен кандидат '+release['versionName'],actionable=False)
        screenshot('02-update-offered')
        tap('Загрузить и установить')
        # This must open the real Android permission screen. Grant permission
        # while it is visible and take the backend offline before returning.
        wait_for(lambda root: root if any(
            node.get('package') == 'com.android.settings'
            for node in root.iter()) else None,limit=60)
        screenshot('03-unknown-sources-settings')
        adb('shell','appops','set',PKG,'REQUEST_INSTALL_PACKAGES','allow')
        with service.lock:
            service.online = False
        adb('shell','input','keyevent','4')
        # Callback resumes installation with the locally verified APK,
        # without requiring a network/session round-trip.
        button=wait_for(system_installer_button,limit=60)
        x1,y1,x2,y2=map(int,re.findall(r'\d+',button.get('bounds')))
        screenshot('03-system-installer')
        adb('shell','input','tap',str((x1+x2)//2),str((y1+y2)//2))
        assert installed_version(release['versionCode'],100), 'Android did not install the new APK'
        # The installed modal stays in the foreground on Android 15. Click
        # only its official OPEN button, then verify the app actually resumed.
        launch=wait_for(installed_dialog_open,limit=40)
        x1,y1,x2,y2=map(int,re.findall(r'\d+',launch.get('bounds')))
        adb('shell','input','tap',str((x1+x2)//2),str((y1+y2)//2))
        locate('Меню',actionable=True,scroll=False,limit=45)
        ensure_settings()
        locate('Графит')
        wait_for(selected_graphite)
        screenshot('04-upgraded-app')
        (OUT/'result.txt').write_text(
            f'SIGNED_LAB_OTA_UPGRADE_{previous_code}_TO_{release["versionCode"]}_PASS; '
            'SYSTEM_INSTALLER_CONFIRMED; PERMISSION_CALLBACK; OFFLINE_INSTALL; SETTINGS_PRESERVED\n')
        print((OUT/'result.txt').read_text())
    except BaseException:
        screenshot('failure')
        (OUT/'failure-ui.xml').write_bytes(ET.tostring(hierarchy(),encoding='utf-8'))
        raise
    finally:
        service.shutdown();thread.join(timeout=10);service.server_close()

if __name__=='__main__':
    main(*sys.argv[1:])
