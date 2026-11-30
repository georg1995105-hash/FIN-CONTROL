"""Drive actual Compose screens on Android. All data and CA are synthetic."""
import pathlib
import json
import os
import re
import subprocess
import sys
import threading
import time
import uuid
import xml.etree.ElementTree as ET
from fixture import Fixture
from device_rotation import verify_both_orientations
from ui_nodes import find_node, focused_editor, selected_destination, scroll_gesture, keyboard_input_visible
from screen_pixels import tablet_light_colors

PKG='pro.veor.phantomcontrol'
OUT=pathlib.Path('control-qa-evidence')
OUT.mkdir(exist_ok=True)

def adb(*args,timeout=25):
    p=subprocess.run(['adb',*args],capture_output=True,timeout=timeout,check=True)
    return p.stdout

def screen_metrics():
    # Physical Android emulator metrics; no static phone-coordinate assumptions.
    sizes=re.findall(r'(\d+)x(\d+)',adb('shell','wm','size').decode())
    densities=re.findall(r'(\d+)',adb('shell','wm','density').decode())
    assert sizes and densities, 'Cannot establish Android screen metrics'
    width,height=map(int,sizes[-1])
    density=int(densities[-1])
    assert width>0 and height>0 and density>0
    return width,height,density

def swipe_up():
    width,height,_=screen_metrics()
    adb('shell','input','swipe',*map(str,scroll_gesture(dump(),width,height)),'400')

def swipe_down():
    width,height,_=screen_metrics()
    adb('shell','input','swipe',*map(str,scroll_gesture(dump(),width,height,reverse=True)),'300')

def dump():
    adb('shell','uiautomator','dump','/sdcard/control-qa.xml',timeout=20)
    return ET.fromstring(adb('shell','cat','/sdcard/control-qa.xml'))

def node(text,limit=35,enabled=False,contains=False):
    deadline=time.monotonic()+limit
    while time.monotonic()<deadline:
        try:
            n=find_node(dump(),text,actionable=enabled,contains=contains)
            if n is not None:return n
        except (subprocess.SubprocessError,ET.ParseError):pass
        time.sleep(.5)
    raise AssertionError('Visible element not found: '+text)

def tap(text):
    if text=='Задачи':
        section('Новое поручение')
        return
    n=node(text,enabled=True)
    x1,y1,x2,y2=map(int,re.findall(r'\d+',n.get('bounds')))
    adb('shell','input','tap',str((x1+x2)//2),str((y1+y2)//2))
    time.sleep(.4)

def section(label):
    # The same four tabs on phone and tablet; a second tap opens the menu root
    # when returning to its preserved nested stack.
    tap('Меню')
    target=label
    if find_node(dump(),target,actionable=True) is None:
        tap('Меню')
    node_scrolling(target,enabled=True)
    tap(target)


def node_scrolling(text, max_swipes=5, *, reverse=False, enabled=False,contains=False):
    for attempt in range(max_swipes+1):
        try:return node(text,limit=5,enabled=enabled,contains=contains)
        except AssertionError:
            if attempt==max_swipes:raise
            if reverse:swipe_down()
            else:swipe_up()
    raise AssertionError('Cannot reach element: '+text)

def tap_task_events():
    # The single diagnostic card can move below the viewport when the offline
    # status/error banner appears. Keep the actual button and event assertions.
    for attempt in range(5):
        try:
            node('Этапы',4,enabled=True)
            tap('Этапы')
            return
        except AssertionError:
            if attempt==4:raise
            swipe_up()
            time.sleep(.4)

def wait_editor(value=None,limit=15):
    deadline=time.monotonic()+limit
    while time.monotonic()<deadline:
        try:
            editor=focused_editor(dump(),value)
            if editor is not None:return editor
        except (subprocess.SubprocessError,ET.ParseError):pass
        time.sleep(.4)
    raise AssertionError('Expected focused editor/input not found')

def enter(label,value):
    tap(label)
    wait_editor()
    if len(value)>4000:
        # A single shell input emits thousands of asynchronous key events and
        # can overrun the emulator/Compose input connection. Pace the producer
        # against the actual editor; never repair or silently accept lost text.
        for end in range(0,len(value),64):
            adb('shell','input','text',value[end:end+64])
            wait_editor(value[:end+64])
    else:
        adb('shell','input','text',value)
    # Verify the real editor, not another text label or a disabled button's child.
    if label!='Одноразовый код':wait_editor(value)
    info=adb('shell','dumpsys','input_method').decode(errors='replace')
    if 'mInputShown=true' in info:
        adb('shell','input','keyevent','4')
    time.sleep(.4)

def wait_task(title,limit=30):
    deadline=time.monotonic()+limit
    while time.monotonic()<deadline:
        with server.lock:
            matches=[dict(t) for t in server.tasks.values() if t['title']==title]
        if matches:
            assert len(matches)==1, 'Duplicate synthetic submission: '+title
            return matches[0]
        time.sleep(.3)
    raise AssertionError('Fixture never received: '+title)

def capture_frame_observation(name):
    # Native HWUI counters from this uninterrupted process window. Emulator
    # scheduling is not a physical-device performance or release acceptance.
    raw=adb('shell','dumpsys','gfxinfo',PKG).decode(errors='replace')
    (OUT/(name+'.txt')).write_text(raw)
    frames=re.search(r'^Total frames rendered: (\d+)\s*$',raw,re.M)
    janky=re.search(r'^Janky frames: (\d+) \(([0-9.]+)%\)',raw,re.M)
    assert frames is not None and int(frames[1])>0, 'Native rendering counters unavailable'
    assert janky is not None, 'Native jank counters unavailable'
    (OUT/(name+'.json')).write_text(json.dumps({
        'source_sha':os.environ.get('GITHUB_SHA'),'package':PKG,
        'scope':'Android emulator: chat input, polling, conversation and model selection',
        'total_frames':int(frames[1]),'janky_frames':int(janky[1]),'janky_percent':float(janky[2]),
        'physical_device_acceptance':False,'performance_threshold_passed':None,
        'notes':'Native counters only; no invented frame timings or physical-device claim.'},indent=2))

def screenshot(name):
    (OUT/(name+'.png')).write_bytes(adb('exec-out','screencap','-p'))
    print('QA_CHECKPOINT '+name,flush=True)


def verify_settings(orientation):
    node('Сеанс активен. Срок действия до 12 часов.')
    screenshot('15-settings-'+orientation)


def select_theme(label):
    node_scrolling(label, enabled=True)
    tap(label)
    deadline=time.monotonic()+10
    while time.monotonic()<deadline:
        option=find_node(dump(),label,actionable=True)
        if option is not None and 'true' in (option.get('selected'),option.get('checked')):
            return
        time.sleep(.4)
    raise AssertionError('Theme did not become selected: '+label)


def keyboard_visible():
    return b'mInputShown=true' in adb('shell','dumpsys','input_method')


def verify_chat_keyboard():
    tap('Чат')
    tap('Сообщение')
    wait_editor()
    # The headless emulator may still advertise a QWERTY input device.
    # Soft input is enabled before the IME's first editor connection.
    deadline=time.monotonic()+12
    while not keyboard_input_visible(adb('shell','dumpsys','input_method')) and time.monotonic()<deadline:
        time.sleep(.3)
    # Service intent alone is not proof that the actual IME surface was
    # drawn. Retain the native window/insets evidence for visual review.
    time.sleep(1)
    method=adb('shell','dumpsys','input_method')
    (OUT/'17-chat-input-method.txt').write_bytes(method)
    (OUT/'17-chat-ime-windows.txt').write_bytes(adb('shell','dumpsys','window','windows'))
    (OUT/'17-chat-keyboard-setting.txt').write_bytes(adb('shell','settings','get','secure','show_ime_with_hard_keyboard'))
    screenshot('17-chat-keyboard')
    assert keyboard_input_visible(method), 'Android IME input view did not open for the chat editor'
    adb('shell','input','keyevent','4')
    deadline=time.monotonic()+8
    while keyboard_visible() and time.monotonic()<deadline:
        time.sleep(.3)
    assert not keyboard_visible(), 'Android keyboard did not close after Back'

def open_development_files():
    for attempt in range(6):
        root=dump()
        if find_node(root,'Скрыть файлы',actionable=True) is not None:return
        if find_node(root,'Область изменений',actionable=True) is not None:
            tap('Область изменений')
            return
        if attempt<5:swipe_up()
    raise AssertionError('Development file chooser was not reachable')


def verify_poll_layout():
    tap('Главная')
    anchor='Состояние CONTROL'
    node(anchor)
    before=find_node(dump(),anchor).get('bounds')
    started,released,finished=threading.Event(),threading.Event(),threading.Event()
    with server.lock:
        request_count=len(server.requests)
        server.status_hold=(started,released,finished)
    try:
        assert started.wait(25), 'Foreground status polling did not start'
        during=find_node(dump(),anchor).get('bounds')
        screenshot('46-home-during-status-poll')
        assert not finished.is_set(), 'Status response was no longer held during layout inspection'
        assert during==before, f'Background poll moved visible content: {before} -> {during}'
    finally:
        with server.lock:server.status_hold=None
        released.set()
    deadline=time.monotonic()+12
    while time.monotonic()<deadline:
        with server.lock:
            completed=any(row['path']=='/v1/status' and row['status']==200
                          for row in server.requests[request_count:])
        if completed:break
        time.sleep(.2)
    assert completed, 'Held status poll did not complete'
    time.sleep(1)
    after=find_node(dump(),anchor).get('bounds')
    assert after==before, f'Completed status poll moved visible content: {before} -> {after}'
    (OUT/'46-poll-layout.json').write_text(json.dumps({'before':before,'during':during,'after':after}))

launcher_recoveries=0
def start():
    """Wait for actual app UI; recover only the unrelated emulator launcher ANR."""
    global launcher_recoveries
    adb('shell','am','start','-W','-n',PKG+'/.MainActivity')
    deadline=time.monotonic()+45
    while time.monotonic()<deadline:
        try:root=dump()
        except (subprocess.SubprocessError,ET.ParseError):
            time.sleep(.5);continue
        system_text=[n.get('text','') for n in root.iter('node') if n.get('package')=='android']
        anrs=[label for label in system_text if "isn't responding" in label or "keeps stopping" in label]
        if anrs:
            if anrs!=["Quickstep isn't responding"] or launcher_recoveries>=2:
                raise AssertionError('Unexpected or repeated system ANR/crash: '+str(anrs))
            launcher_recoveries+=1
            label='emulator-launcher-anr-'+str(launcher_recoveries)
            screenshot(label)
            (OUT/(label+'.xml')).write_bytes(ET.tostring(root,encoding='utf-8'))
            button=find_node(root,'Close app',actionable=True)
            assert button is not None and button.get('package')=='android', 'Missing system launcher ANR control'
            x1,y1,x2,y2=map(int,re.findall(r'\d+',button.get('bounds')))
            adb('shell','input','tap',str((x1+x2)//2),str((y1+y2)//2))
            time.sleep(1)
            adb('shell','am','start','-W','-n',PKG+'/.MainActivity')
            continue
        if any(n.get('package')==PKG for n in root.iter('node')):
            return
        time.sleep(.5)
    raise AssertionError('PHANTOM CONTROL did not reach a visible foreground UI')

server=Fixture(sys.argv[1],sys.argv[2],prefix='/phantom-control')
thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
original_ime_setting=adb('shell','settings','get','secure','show_ime_with_hard_keyboard').decode().strip()
try:
    # Configure the fresh lab before its first IME binding, not after tapping.
    adb('shell','settings','put','secure','show_ime_with_hard_keyboard','1')
    assert adb('shell','settings','get','secure','show_ime_with_hard_keyboard').strip()==b'1'
    adb('install','-r',sys.argv[3],timeout=120)
    adb('shell','input','keyevent','82')
    start()
    width,height,density=screen_metrics()
    width_dp=min(width,height)*160/density
    form_factor=os.environ.get('CONTROL_QA_FORM_FACTOR','phone')
    assert form_factor in ('phone','tablet'), 'Unsupported QA form factor'
    assert (width_dp>=700)==(form_factor=='tablet'), (
        f'Wrong emulator display: {form_factor}, {width}x{height}, dpi={density}, minDp={width_dp:.1f}')
    (OUT/'screen-metrics.txt').write_text(
        f'{form_factor}: {width}x{height}, dpi={density}, minDp={width_dp:.1f}\n')
    screenshot('00-'+form_factor)
    if form_factor=='tablet':
        # Regression gate: missing root Surface previously showed the dark
        # Android window behind a light MaterialTheme, making text unreadable.
        heading=node('Состояние CONTROL')
        _,panel_top,_,panel_bottom=map(int,re.findall(r'\d+',heading.get('bounds')))
        gutter,panel=tablet_light_colors(adb('exec-out','screencap',timeout=40),width=width,height=height,
            panel_y=(panel_top+panel_bottom)//2)
        assert gutter=={(247,248,250)} and panel=={(233,235,239)}, (
            f'Wrong tablet palette in light auto theme, gutter {gutter}, first panel {panel}')
        (OUT/'tablet-background.txt').write_text(f'light auto: gutter {gutter}, first panel {panel}\n')
    node('Подключите персональный сервер, чтобы увидеть задачи, квоты и сервисы.')
    tap('Подключение')
    enter('HTTPS-адрес','https://10.0.2.2:38443/phantom-control/')
    enter('Одноразовый код','A'*43)
    tap('Подключить')
    node('Код недействителен, использован или истёк. Получите новый код.')
    enter('Одноразовый код',server.issue())
    tap('Подключить')
    node('Сеанс активен. Срок действия до 12 часов.')
    verify_both_orientations(adb,verify_settings)
    for label,key in (('Авто','auto'),('Светлая','light'),('Графит','graphite'),('Тёмно-синяя','navy')):
        select_theme(label)
        screenshot('16-theme-'+key)
    node_scrolling('Авто',reverse=True,enabled=True)
    select_theme('Авто')
    verify_chat_keyboard()
    verify_poll_layout()
    section('Лимиты и использование')
    node('Квоты ChatGPT');node('Обычное использование приостановлено');node('5 часов · использовано 54%')
    screenshot('12-usage')
    section('Проекты');tap('Тестовый проект');node('История решений');node('Записей пока нет.')
    tap('Новое решение')
    enter('Решение','qa_decision')
    enter('Обоснование','qa_reason')
    with server.lock:server.fail_decision_history_once=True
    tap('Записать решение')
    node('Решение сохранено сервером. История пока недоступна. Нажмите «Последние записи».')
    with server.lock:assert len(server.decisions)==1
    node('Последние записи',enabled=True);tap('Последние записи')
    node('qa_decision');node('qa_reason')
    with server.lock:
        assert len(server.decisions)==1
    screenshot('13-project-memory')
    section('Быстрые действия')
    node('Создать',enabled=True)
    tap('Создать')
    enter('Название','qa_health')
    tap('Состояние сервисов')
    with server.lock:
        server.fail_save_ack_once=True
    tap('Сохранить')
    node('Сохранение не подтверждено. Повторите попытку без создания дубликата.')
    node('qa_health')  # Editor remains visible after an uncertain response.
    with server.lock:
        assert len(server.quick_actions)==1
        assert len(server.quick_save_ids)==1
    # The server saved the definition and the app did not receive its reply.
    # Relaunch a new process, verify the durable editor, and retry the same intent.
    adb('shell','am','force-stop',PKG);start()
    if find_node(dump(),'Новое быстрое действие') is not None:
        tap('Отмена')
    section('Быстрые действия')
    tap('Создать')
    node('qa_health')  # Name and selected operation survive process death.
    with server.lock:
        server.fail_catalog_after_save_once=True
    tap('Сохранить')
    node('Быстрое действие сохранено, но список не обновился. Нажмите «Обновить список».')
    with server.lock:
        assert len(server.quick_actions)==1
        assert len(server.quick_save_ids)==2
        assert server.quick_save_ids[0]==server.quick_save_ids[1]
    node_scrolling('Обновить список',reverse=True,enabled=True);tap('Обновить список')
    node('qa_health')
    # The saved shortcut on Home must execute the real authenticated read-only
    # action and open its result, not just navigate to an empty section.
    tap('Главная')
    node_scrolling('qa_health',enabled=True)
    with server.lock:
        server.fail_history_after_run_once=True
    tap('qa_health')
    node_scrolling('Результат проверки')
    assert selected_destination(dump(),'Главная'), 'Quick action navigated away from Home'
    node_scrolling('Ответ по запуску получен, но историю обновить не удалось. Нажмите «Обновить список».',reverse=True)
    node_scrolling('Наблюдение актуально. Сервисов: 1; ошибок: 1; нестабильных: 0. Статус: есть отказы.')
    with server.lock:
        assert len(server.quick_runs)==1
        assert next(iter(server.quick_runs.values()))['state']=='succeeded'
    # Home history refresh follows the report; catalog refresh is above its list.
    node_scrolling('Обновить список',enabled=True);tap('Обновить список')
    node_scrolling('Последние запуски')
    screenshot('14-quick-actions')
    with server.lock:
        saved_run_id, saved_run = next(iter(server.quick_runs.items()))
        saved_run = dict(saved_run)
        saved_action_id = next(iter(server.quick_actions))
    section('Быстрые действия')
    node_scrolling('Изменить',reverse=True,enabled=True)
    tap('Изменить')
    node('Изменить действие')
    tap('Проверка VPN')
    tap('Сохранить')
    node_scrolling('Состояние сервисов · Проверка VPN',reverse=True)
    with server.lock:
        assert server.quick_actions[saved_action_id]['steps']==['health','vpn']
        assert server.quick_actions[saved_action_id]['revision']==1
        assert server.quick_runs=={saved_run_id:saved_run}
    node_scrolling('Удалить',reverse=True,enabled=True)
    tap('Удалить')
    node('Удалить действие?')
    tap('Удалить')
    node_scrolling('Сохранённых действий пока нет.',reverse=True)
    node_scrolling('Удалённое действие — завершено')
    with server.lock:
        assert not server.quick_actions, 'Deleted action is still in the server catalog'
        assert server.quick_runs == {saved_run_id: saved_run}, 'Deleting an action changed its server history'
    screenshot('18-action-deleted-history-retained')
    tap('Главная')
    node_scrolling('Тест платежей');node('Ошибка')
    screenshot('01-home-failure')
    section('Инфраструктура')
    node('Автопилот: Выключен')
    node('Есть подтверждённые отказы')
    node('Нужно установить причину отказа')
    screenshot('07-assessment')
    tap('Задачи')
    node('Штатная диагностика')
    enter('Поручение','qa_readonly')
    node('Черновик сохранён')
    adb('shell','am','force-stop',PKG);start()
    tap('Задачи');node('qa_readonly');node('Черновик сохранён')
    with server.lock:assert not server.tasks
    tap('Запустить')
    node_scrolling('qa_readonly');node_scrolling('Завершено')
    node_scrolling('Диагностика выполнена без изменений')
    with server.lock:
        completed=[t for t in server.tasks.values() if t['title']=='qa_readonly']
        assert len(completed)==1 and completed[0]['state']=='succeeded'
    screenshot('02-task-result')
    tap_task_events();node('Этапы выполнения')
    node('Вызов исполнителя начат')
    node('Завершено')
    screenshot('08-task-events')
    tap('Закрыть')
    adb('shell','input','keyevent','3');time.sleep(2);start()
    node('qa_readonly')
    with server.lock:
        assert len(server.tasks)==1
    section('Настройки');tap('Выйти')
    node('Одноразовый код')
    with server.lock:
        assert server.token is None and len(server.tasks)==1
    enter('Одноразовый код',server.issue());tap('Подключить')
    node('Сеанс активен. Срок действия до 12 часов.')
    tap('Задачи');node_scrolling('qa_readonly')
    # Fetch a verified event page after re-enrollment, then prove encrypted offline persistence.
    tap_task_events();node('Вызов исполнителя начат');tap('Закрыть')
    with server.lock:server.online=False
    adb('shell','am','force-stop',PKG);start()
    tap('Задачи');node('Нет актуальных данных сервера');node_scrolling('qa_readonly')
    tap_task_events();node('Сохранённые этапы — нет связи с сервером.');node('Вызов исполнителя начат')
    screenshot('11-offline-events');tap('Закрыть')
    with server.lock:server.work_enabled=True

    with server.lock:server.online=True
    node_scrolling('Обновить',reverse=True,enabled=True);tap('Обновить')
    node_scrolling('qa_readonly')
    tap('Главная')
    node_scrolling('Результат и доказательства',enabled=True)
    assert selected_destination(dump(),'Главная')
    tap('Результат и доказательства')
    node_scrolling('Источник: поручение владельца')
    screenshot('21-unified-work-evidence')
    # A quota-denied Codex task must stay queued; no synthetic inference is dispatched.
    tap('Чат');node('Без предыдущего контекста')
    node_scrolling('Квота Codex приостановлена')
    node_scrolling('Другой исполнитель чата не подключён.')
    node_scrolling('Сообщение',enabled=True);enter('Сообщение','qa_quota_wait')
    node_scrolling('Сохранить в очередь',enabled=True);tap('Сохранить в очередь')
    assert wait_task('qa_quota_wait')['state']=='queued'
    node_scrolling('Ожидает квоту Codex',reverse=True)
    time.sleep(3)
    with server.lock:
        waiting=next(t for t in server.tasks.values() if t['title']=='qa_quota_wait')
        assert waiting['state']=='queued' and not any(e['state']=='dispatch_started' for e in waiting['events'])
    screenshot('19-chat-quota-wait')
    node_scrolling('Отменить',enabled=True);tap('Отменить')
    node_scrolling('Отменено')
    with server.lock:
        assert waiting['state']=='cancelled'
    # Existing read-only diagnostics can be reached directly from chat without inference.
    node_scrolling('Диагностика без ИИ',reverse=True,enabled=True);tap('Диагностика без ИИ')
    node('Штатная диагностика')
    with server.lock:server.codex_allowed=True
    tap('Чат');node('Без предыдущего контекста')
    node_scrolling('Обновить',reverse=True,enabled=True);tap('Обновить')
    node_scrolling('Отправить')
    # Real Android client, synthetic provider only: independent threads and selected context.
    node_scrolling('Выбрать модель',reverse=True,enabled=True)
    tap('Выбрать модель');tap('codex:fixture-01');tap('codex:fixture-01/ultra')
    enter('Сообщение','qa_chat_one');node('Черновик сохранён')
    # Opening and dismissing the handoff must not submit or clear a chat draft.
    node_scrolling('Открыть обычный ChatGPT',enabled=True);tap('Открыть обычный ChatGPT')
    node('Передача в ChatGPT');node('qa_chat_one');node('Скопировать сообщение',enabled=True)
    tap('Закрыть')
    node_scrolling('qa_chat_one',reverse=True)
    with server.lock:assert not any(t['title']=='qa_chat_one' for t in server.tasks.values())
    adb('shell','am','force-stop',PKG);start()
    tap('Чат');node('qa_chat_one');node('Черновик сохранён');node('codex:fixture-01/ultra')
    with server.lock:assert not any(t['title']=='qa_chat_one' for t in server.tasks.values())
    tap('Отправить')
    assert wait_task('qa_chat_one')['parent_id'] is None
    assert wait_task('qa_chat_one')['model']=='codex:fixture-01/ultra'
    node('Продолжение: qa_chat_one',55)
    enter('Сообщение','qa_follow_up');node('Черновик сохранён')
    adb('shell','am','force-stop',PKG);start()
    tap('Чат');node('Продолжение: qa_chat_one');node('qa_follow_up');node('Черновик сохранён')
    adb('shell','dumpsys','gfxinfo',PKG,'reset')
    tap('Отправить')
    assert wait_task('qa_follow_up')['parent_id']==wait_task('qa_chat_one')['id']
    assert wait_task('qa_follow_up')['model']=='codex:fixture-01/ultra'
    node('Продолжение: qa_follow_up',55)
    with server.lock:
        first=next(t for t in server.tasks.values() if t['title']=='qa_chat_one')
        second=next(t for t in server.tasks.values() if t['title']=='qa_follow_up')
        assert first['parent_id'] is None and second['parent_id']==first['id']
    # The server advertises a separately configured fixture provider; explicit
    # switching preserves the completed conversation and exact selected model.
    with server.lock:
        server.codex_allowed=False
        server.chat_models.append('gpt-fixture/high')
    node_scrolling('Обновить',reverse=True,enabled=True);tap('Обновить')
    node_scrolling('Можно выбрать другого подключённого исполнителя.')
    node_scrolling('Выбрать модель',reverse=True,enabled=True);tap('Выбрать модель')
    # Independent provider must be directly visible, not hidden below Codex profiles.
    node('gpt-fixture',enabled=True);tap('gpt-fixture');tap('gpt-fixture/high')
    node_scrolling('Отдельный API: возможна отдельная оплата.')
    node_scrolling('Сообщение',enabled=True);enter('Сообщение','qa_alternate')
    node_scrolling('Отправить',enabled=True);tap('Отправить')
    alternate=wait_task('qa_alternate')
    assert alternate['model']=='gpt-fixture/high' and alternate['parent_id']==second['id']
    node_scrolling('Продолжение: qa_alternate',reverse=True)
    screenshot('20-chat-alternate-provider')
    with server.lock:server.codex_allowed=True
    node_scrolling('Обновить',reverse=True,enabled=True);tap('Обновить')
    tap('Новый диалог');node('Без предыдущего контекста')
    tap('Выбрать модель');tap('codex:fixture-01');tap('codex:fixture-01/ultra')
    enter('Сообщение','qa_unrelated');tap('Отправить')
    independent=wait_task('qa_unrelated')
    assert independent['parent_id'] is None and independent['model']=='codex:fixture-01/ultra'
    node('Продолжение: qa_unrelated',55)
    with server.lock:
        independent=next(t for t in server.tasks.values() if t['title']=='qa_unrelated')
        assert independent['parent_id'] is None and independent['model']=='codex:fixture-01/ultra'
    screenshot('04-chat-continuation')
    node_scrolling('Формат ответа')
    node_scrolling('Копировать',enabled=True)
    screenshot('21-chat-markdown')
    capture_frame_observation('frames-chat-model-poll')
    # Negotiate indexed conversation metadata after the legacy continuation scenario.
    with server.lock:server.dialogs_enabled=True
    node_scrolling('Обновить',reverse=True,enabled=True);tap('Обновить')
    node_scrolling('История',reverse=True,enabled=True);tap('История')
    node('Поиск по диалогам');node_scrolling('Найти диалоги',enabled=True)
    enter('Поиск по диалогам','qa_unrelated');tap('Найти диалоги')
    for attempt in range(2):
        node_scrolling('Переименовать',enabled=True);tap('Переименовать')
        tap('Новое название');wait_editor('qa_unrelated')
        adb('shell','input','keyevent','KEYCODE_MOVE_END')
        adb('shell','input','keyevent',*(['KEYCODE_DEL']*len('qa_unrelated')))
        adb('shell','input','text','qa_dialog_named');wait_editor('qa_dialog_named')
        adb('shell','input','keyevent','4')
        if attempt==0:
            with server.lock:server.fail_dialog_ack_once=True
        tap('Сохранить название')
        if attempt==0:node('Сервер отклонил запрос (HTTP 503).')
    node_scrolling('qa_dialog_named')
    with server.lock:
        assert len(server.dialog_changes)==1
        assert len(server.dialog_change_ids)==2 and len(set(server.dialog_change_ids))==1
    node_scrolling('Поиск по диалогам',reverse=True,enabled=True);tap('Поиск по диалогам')
    wait_editor('qa_unrelated');adb('shell','input','keyevent','KEYCODE_MOVE_END')
    adb('shell','input','keyevent',*(['KEYCODE_DEL']*len('qa_unrelated')))
    adb('shell','input','text','qa_dialog_named');wait_editor('qa_dialog_named');adb('shell','input','keyevent','4')
    tap('Найти диалоги');node_scrolling('qa_dialog_named')
    node_scrolling('Сообщения диалога',enabled=True);tap('Сообщения диалога')
    node_scrolling('qa_unrelated');screenshot('27-dialog-metadata')
    adb('shell','am','force-stop',PKG);start()
    node_scrolling('qa_dialog_named')
    node_scrolling('Удалить из списка',enabled=True);tap('Удалить из списка');node('Удалить из списка?')
    tap('Удалить из списка');node('Диалогов по этому запросу нет')
    with server.lock:assert independent['id'] in server.tasks and len(server.dialog_changes)==2
    tap('Задачи')
    enter('Поручение','qa_cancel');tap('Запустить')
    # Scroll to the queued card when it is below the composer.
    for _ in range(4):
        try:node('Отменить',4);break
        except AssertionError:
            swipe_up()
    for _ in range(3):
        try:node('Приостановить',4);break
        except AssertionError:swipe_up()
    tap('Приостановить');node('Приостановлено')
    with server.lock:
        assert next(t for t in server.tasks.values() if t['title']=='qa_cancel')['state']=='paused'
    tap('Возобновить')
    node('Приостановить',enabled=True)
    with server.lock:
        assert next(t for t in server.tasks.values() if t['title']=='qa_cancel')['state']=='queued'
    # State text can move above the viewport as buttons appear/disappear.
    for _ in range(3):
        try:node('В очереди',4);break
        except AssertionError:swipe_down()
    else:raise AssertionError('Resumed state label not visible')
    for _ in range(3):
        try:node('Отменить',4,enabled=True);break
        except AssertionError:swipe_up()
    tap('Отменить');node('Отменено')
    with server.lock:
        assert next(t for t in server.tasks.values() if t['title']=='qa_cancel')['state']=='cancelled'
    screenshot('05-queued-cancel')
    # Save a real local request while HTTPS is unavailable; recover after process death.
    tap('Главная')
    with server.lock:server.online=False
    tap('Обновить');node('Нет актуальных данных сервера')
    tap('Задачи')
    enter('Поручение','qa_offline');tap('Сохранить поручение')
    node_scrolling('qa_offline');node_scrolling('Ожидает связи')
    with server.lock:assert not any(t['title']=='qa_offline' for t in server.tasks.values())
    adb('shell','am','force-stop',PKG);start()
    node('Нет актуальных данных сервера')
    tap('Задачи');node_scrolling('qa_offline');node_scrolling('Ожидает связи')
    tap('Главная')
    with server.lock:server.online=True;server.drop_once=True
    tap('Обновить')
    # The fixture has accepted the UUID even though response is a 503.
    deadline=time.monotonic()+70
    while time.monotonic()<deadline:
        with server.lock:
            if any(t['title']=='qa_offline' for t in server.tasks.values()):break
        time.sleep(.5)
    else:raise AssertionError('Durable outbox never reached server')
    tap('Обновить');tap('Задачи')
    # A recovered task must appear in real UI, even if the viewport is short.
    for _ in range(5):
        try:node('qa_offline',5);break
        except AssertionError:swipe_up()
    else:raise AssertionError('Recovered task missing from visible history')
    # The local pending record alone does not establish a successful round trip.
    recovered=wait_task('qa_offline')
    # Task identity remains on the server; the compact UI intentionally hides raw UUIDs.
    assert recovered['id'] in server.tasks
    node_scrolling('Диагностика выполнена без изменений')
    deadline=time.monotonic()+45
    while time.monotonic()<deadline:
        with server.lock:
            completed=server.tasks[recovered['id']]
            if completed['state']=='succeeded':
                assert completed['result']=='Диагностика выполнена без изменений'
                break
        time.sleep(.5)
    else:raise AssertionError('Recovered task never completed on fixture')
    with server.lock:assert sum(t['title']=='qa_offline' for t in server.tasks.values())==1
    screenshot('06-offline-recovery')
    # Older server history, beyond the recent list, and its encrypted offline page.
    with server.lock:
        for i in range(45):
            ident=str(uuid.uuid4())
            server.tasks[ident]=dict(id=ident,kind='chat',model='codex:fixture-01/ultra',parent_id=None,state='succeeded',title='history_%02d'%i,result='Old synthetic result',due=0,updated=-i,events=[])
    tap('Чат')
    if find_node(dump(),'Диалоги') is not None:tap('Чат')
    for _ in range(5):
        try:node('Вся история',5,enabled=True);break
        except AssertionError:swipe_up()
    tap('Вся история');node('Серверная история');node('Записей на странице: 40',45)
    # Five terminal chat requests precede the 45 historical records (including
    # the cancelled quota wait and the independent-provider response).
    with server.lock:
        chats=[t for t in server.tasks.values() if t['kind']=='chat']
        assert len(chats)==50
        assert {t['title'] for t in chats if not t['title'].startswith('history_')}=={
            'qa_quota_wait','qa_chat_one','qa_follow_up','qa_alternate','qa_unrelated'}
        assert all(t['state'] in ('succeeded','cancelled') for t in chats)
    tap('Далее');node('history_35',45);node('Записей на странице: 10')
    screenshot('09-server-history')
    tap('Закрыть')
    with server.lock:server.online=False
    adb('shell','am','force-stop',PKG);start()
    tap('Чат')
    for _ in range(5):
        try:node('Вся история',5,enabled=True);break
        except AssertionError:swipe_up()
    tap('Вся история');node('Сохранённая страница — нет связи с сервером.')
    node('history_35');node('Записей на странице: 10')
    screenshot('10-offline-history')
    tap('Закрыть')
    with server.lock:server.online=True
    tap('Главная')
    # Upgrade the negotiated catalog without replacing the working v2 contract.
    with server.lock:server.advanced_quick=True
    tap('Обновить');section('Быстрые действия');node_scrolling('Обновить список',reverse=True,enabled=True);tap('Обновить список')
    node_scrolling('Создать',reverse=True,enabled=True);tap('Создать')
    enter('Название','qa_scope');enter('Что нужно сделать','Explain_VPN_evidence')
    node_scrolling('VPN',enabled=True);tap('VPN')
    node_scrolling('Интеллектуальный анализ',enabled=True);tap('Интеллектуальный анализ')
    node_scrolling('codex:fixture-01/ultra',enabled=True);tap('codex:fixture-01/ultra')
    node_scrolling('Проверка VPN',enabled=True);tap('Проверка VPN')
    node_scrolling('Сохранить',enabled=True);tap('Сохранить')
    node_scrolling('qa_scope',reverse=True)
    with server.lock:
        scoped_id=next(k for k,v in server.quick_actions.items() if v['title']=='qa_scope')
        assert server.quick_actions[scoped_id]['settings']['scope']=='vpn'
        assert server.quick_actions[scoped_id]['settings']['mode']=='analysis'
    node_scrolling('Выполнить',enabled=True);tap('Выполнить')
    node_scrolling('Codex · анализ: Завершено',max_swipes=8)
    with server.lock:
        scoped_runs=[(k,v) for k,v in server.quick_runs.items() if v['action_id']==scoped_id]
        assert len(scoped_runs)==1
        scoped_run_id=scoped_runs[0][0]
        assert len([t for t in server.tasks.values() if t['title']=='Анализ: qa_scope'])==1
    screenshot('28-scoped-quick-analysis')
    node_scrolling('Открыть результат',enabled=True);tap('Открыть результат')
    node('Отчёт действия');node_scrolling('По отчёту PROBE: HTTPS 16/16',contains=True);node_scrolling('Тестовый ответ')
    assert selected_destination(dump(),'Меню'), 'Report changed its source tab'
    # The report itself, not just its launcher, survives a cold offline process.
    with server.lock:server.online=False
    adb('shell','am','force-stop',PKG);start()
    node('Отчёт действия');node_scrolling('Тестовый ответ');screenshot('29-offline-quick-report')
    node_scrolling('Закрыть отчёт',reverse=True,enabled=True);tap('Закрыть отчёт')
    node_scrolling('Ваши проверки',reverse=True)
    node_scrolling('Открыть результат',enabled=True);tap('Открыть результат')
    node('Отчёт действия');node_scrolling('Тестовый ответ')
    node_scrolling('Закрыть отчёт',reverse=True,enabled=True);tap('Закрыть отчёт')
    with server.lock:server.online=True
    tap('Главная');node_scrolling('Обновить',reverse=True,enabled=True);tap('Обновить')
    # Negotiate v4 only after preserving the earlier v2/v3 scenarios.
    with server.lock:server.panel_feature=True
    tap('Обновить');section('Быстрые действия');node_scrolling('Обновить список',reverse=True,enabled=True);tap('Обновить список')
    node_scrolling('Создать',reverse=True,enabled=True);tap('Создать')
    enter('Название','qa_panel')
    node_scrolling('Панель',enabled=True);tap('Панель')
    node_scrolling('Анализ панели',enabled=True);tap('Анализ панели')
    node_scrolling('Сохранить',enabled=True);tap('Сохранить')
    node('Создать',45,enabled=True)  # Save acknowledgement and modal dismissal precede inspection.
    with server.lock:
        panel_id=next(k for k,v in server.quick_actions.items() if v['title']=='qa_panel')
        assert server.quick_actions[panel_id]['steps']==['panel']
        assert server.quick_actions[panel_id]['settings']['scope']=='panel'
    tap('Главная');node_scrolling('qa_panel',enabled=True);tap('qa_panel')
    node_scrolling('Remnawave 2.8.1.',contains=True)
    node_scrolling('Открыть отчёт',enabled=True);tap('Открыть отчёт')
    node('Отчёт действия');node_scrolling('Нет утверждённой базы',contains=True)
    node_scrolling('не проверены.',contains=True);node_scrolling('Правила ссылаются на отсутствующие выходы: 1',contains=True);screenshot('30-panel-read-evidence')
    with server.lock:
        assert len([v for v in server.quick_runs.values() if v['action_id']==panel_id])==1
    node_scrolling('Закрыть отчёт',reverse=True,enabled=True);tap('Закрыть отчёт')
    # The owner switch is durable and journal-bound. Fixture repairs no services.
    with server.lock:
        server.autopilot_feature=True;server.fail_autopilot_ack_once=True
    node_scrolling('Обновить',reverse=True,enabled=True);tap('Обновить');section('Автопилот')
    node('Автопилот выключен');tap('Переключить автопилот')
    node('Повторить запрос автопилота')
    with server.lock:
        assert server.autopilot_enabled and server.autopilot_revision==1
        first_autopilot_id=next(iter(server.autopilot_changes))
    adb('shell','am','force-stop',PKG);start()
    node('Повторить запрос автопилота');tap('Повторить запрос автопилота')
    node('Автопилот включён')
    with server.lock:
        assert len(server.autopilot_changes)==1 and next(iter(server.autopilot_changes))==first_autopilot_id
    tap('Переключить автопилот');node('Автопилот выключен')
    node_scrolling('Начало журнала',enabled=True);tap('Начало журнала')
    node_scrolling('Включён владельцем',reverse=True);node_scrolling('Выключен')
    screenshot('30-autopilot-durable-switch')
    with server.lock:
        assert not server.autopilot_enabled and server.autopilot_revision==2 and len(server.autopilot_events)==2
        server.online=False
    adb('shell','am','force-stop',PKG);start()
    node_scrolling('Автопилот: состояние не подтверждено',reverse=True)
    node_scrolling('Сохранённая страница · актуальность не подтверждена')
    screenshot('31-autopilot-offline-journal')
    with server.lock:server.online=True
    tap('Главная');node_scrolling('Обновить',reverse=True,enabled=True);tap('Обновить')
    # A larger composer draft survives process death before one synthetic submission.
    with server.lock:server.long_inputs_enabled=True
    tap('Обновить');tap('Чат')
    if find_node(dump(),'Диалоги') is not None:tap('Чат')
    node_scrolling('Новый диалог',reverse=True,enabled=True);tap('Новый диалог')
    large_draft='qa_large_input_'+('x'*7000)
    node_scrolling('Сообщение',enabled=True);enter('Сообщение',large_draft)
    node('Черновик сохранён')
    adb('shell','am','force-stop',PKG);start()
    node('Черновик сохранён')
    node_scrolling('Сообщение',enabled=True);tap('Сообщение');wait_editor(large_draft)
    if keyboard_visible():adb('shell','input','keyevent','4')
    node_scrolling('Отправить',enabled=True);tap('Отправить')
    large_task=wait_task(large_draft)
    with server.lock:
        assert server.tasks[large_task['id']]['title']==large_draft
        assert len([t for t in server.tasks.values() if t['title']==large_draft])==1
    node('Новый диалог',55,enabled=True)
    screenshot('32-large-input-preserved')
    # A complete long answer must survive actual Compose rendering and cold cache.
    tap('Чат')
    if find_node(dump(),'Диалоги') is not None:tap('Чат')
    node_scrolling('Новый диалог',reverse=True,enabled=True);tap('Новый диалог')
    node_scrolling('Сообщение',enabled=True);enter('Сообщение','qa_long_answer')
    node_scrolling('Отправить',enabled=True);tap('Отправить')
    long_task=wait_task('qa_long_answer')
    node('Новый диалог',55,enabled=True)  # Admission alone is not completion; wait for the client to reconcile it.
    with server.lock:
        expected='LONG_START '+('я'*6000)+' LONG_END'
        assert server.tasks[long_task['id']]['result']==expected
        assert server.tasks[long_task['id']]['parent_id'] is None
    node_scrolling('LONG_END',contains=True);screenshot('32-complete-long-answer')
    with server.lock:server.online=False
    adb('shell','am','force-stop',PKG);start()
    node_scrolling('LONG_END',contains=True)
    with server.lock:server.online=True
    tap('Главная');node_scrolling('Обновить',reverse=True,enabled=True);tap('Обновить')
    # Native handoff of the entire long answer into the registered development
    # form, durable restart, all approved files, one synthetic admission and CI.
    with server.lock:server.development_enabled=True
    tap('Обновить');tap('Чат')
    if find_node(dump(),'Диалоги') is not None:tap('Чат')
    node_scrolling('Передать в Codex',enabled=True);tap('Передать в Codex')
    node_scrolling('Тестовый проект',reverse=True,enabled=True);tap('Тестовый проект')
    expected_development='Предыдущий вопрос:\nqa_long_answer\n\nПредыдущий ответ:\n'+expected
    node_scrolling('Что необходимо разработать или исправить',enabled=True)
    tap('Что необходимо разработать или исправить');wait_editor(expected_development)
    if keyboard_visible():adb('shell','input','keyevent','4')
    # Codex has the same two-stage model/effort selector as Chat. Selecting a
    # different advertised profile must survive process death and reach the
    # actual authenticated admission, without silently reverting to a default.
    node_scrolling('Выбрать модель',enabled=True);tap('Выбрать модель')
    tap('codex:fixture-02');tap('codex:fixture-02/high')
    time.sleep(1)  # Allow the encrypted draft write to settle before process death.
    adb('shell','am','force-stop',PKG);start()
    node_scrolling('Тестовый проект',reverse=True,enabled=True);tap('Тестовый проект')
    node_scrolling('Что необходимо разработать или исправить',enabled=True)
    tap('Что необходимо разработать или исправить');wait_editor(expected_development)
    if keyboard_visible():adb('shell','input','keyevent','4')
    node_scrolling('codex:fixture-02/high')
    node_scrolling('Поручить разработку',enabled=True);tap('Поручить разработку')
    node_scrolling('GitHub Actions: проверка точного коммита пройдена. PR ожидает ревью')
    with server.lock:
        assert len(server.development_requests)==1
        admission=next(iter(server.development_requests.values()))
        assert admission['request']==expected_development
        assert admission['profile']=='codex:fixture-02/high'
        assert admission['paths']==['src/file'+str(n)+'.kt' for n in range(7)]
    screenshot('37-development-long-handoff')
    # A refused workflow must be shown as not started, without submitting a
    # replacement development request or claiming a source-code failure.
    with server.lock:
        publication=server.development_jobs[admission['request_id']]['publication']
        publication.update(ci='failed',ci_failure='not_started')
    node_scrolling('Обновить ход разработки',reverse=True,enabled=True);tap('Обновить ход разработки')
    node_scrolling('GitHub Actions: проверка не запустилась — требуется доступ к CI; выпуск запрещён')
    with server.lock:assert len(server.development_requests)==1
    screenshot('41-development-ci-not-started')
    section('История поручений')
    enter('Поиск поручений','qa_long_answer')
    node_scrolling('GitHub Actions: проверка не запустилась — требуется доступ к CI; выпуск запрещён')
    screenshot('42-development-ci-unified-history')
    tap('Codex')
    node_scrolling('Тестовый проект',reverse=True,enabled=True);tap('Тестовый проект')
    node_scrolling('Остановить автодоработку',enabled=True);tap('Остановить автодоработку')
    node_scrolling('Автодоработка остановлена; существующий PR сохранён.')
    with server.lock:
        assert server.development_ci_stops==[admission['request_id']]
        assert server.development_jobs[admission['request_id']]['state']=='prepared'
        assert server.development_jobs[admission['request_id']]['publication']['state']=='draft_pr'
        assert len(server.development_requests)==1
    screenshot('43-development-ci-stop-preserves-pr')
    # A legacy server limit blocks a new send while retaining the complete draft.
    with server.lock:server.development_extended=False
    node_scrolling('Обновить ход разработки',reverse=True,enabled=True);tap('Обновить ход разработки')
    node_scrolling('Этот сервер принимает до 4000 символов и 32 КиБ. Полный черновик сохранён.',reverse=True)
    assert find_node(dump(),'Поручить разработку',actionable=True) is None
    node_scrolling('Что необходимо разработать или исправить',reverse=True,enabled=True)
    tap('Что необходимо разработать или исправить');wait_editor(expected_development)
    if keyboard_visible():adb('shell','input','keyevent','4')
    screenshot('38-development-legacy-limit')
    with server.lock:assert len(server.development_requests)==1
    # Search a path beyond the old30-entry catalog, without another admission.
    with server.lock:server.large_source_catalog=True
    node_scrolling('Обновить ход разработки',reverse=True,enabled=True);tap('Обновить ход разработки')
    open_development_files()
    node_scrolling('Найти файл по пути',enabled=True);enter('Найти файл по пути','nested/file36.kt')
    node_scrolling('src/nested/file36.kt',enabled=True);tap('src/nested/file36.kt')
    assert selected_destination(dump(),'src/nested/file36.kt'), 'Selected registered tail path was lost'
    screenshot('47-development-large-catalog-search')
    time.sleep(1)
    adb('shell','am','force-stop',PKG);start()
    node_scrolling('Тестовый проект',reverse=True,enabled=True);tap('Тестовый проект')
    open_development_files()
    node_scrolling('Найти файл по пути',enabled=True);enter('Найти файл по пути','nested/file36.kt')
    node_scrolling('src/nested/file36.kt',enabled=True)
    assert selected_destination(dump(),'src/nested/file36.kt'), 'Cold restart lost the registered file selection'
    node_scrolling('Скрыть файлы',reverse=True,enabled=True);tap('Скрыть файлы')
    with server.lock:
        assert len(server.development_requests)==1
        server.large_source_catalog=False
    node_scrolling('Обновить ход разработки',reverse=True,enabled=True);tap('Обновить ход разработки')
    # A separate synthetic queued job tests real native cancel and cold restore.
    # The earlier long request and its exact single admission remain intact.
    with server.lock:
        cancel_id=str(uuid.uuid4())
        server.development_requests[cancel_id]={**admission,'request_id':cancel_id,'request':'qa_queued_development_cancel'}
        server.development_jobs[cancel_id]={'id':cancel_id,'state':'queued','commit':None,'cancel_requested':False}
        before_cancel_tasks=len(server.tasks)
    node_scrolling('Обновить ход разработки',reverse=True,enabled=True);tap('Обновить ход разработки')
    node_scrolling('Отменить поручение Codex',enabled=True);tap('Отменить поручение Codex')
    node_scrolling('Поручение отменено — дальнейшие вызовы и публикации не запланированы')
    with server.lock:
        assert server.development_cancels==[cancel_id]
        assert server.development_jobs[cancel_id]['state']=='cancelled'
        assert len(server.tasks)==before_cancel_tasks
        assert len(server.development_requests)==2
    screenshot('39-development-cancel-confirmed')
    adb('shell','am','force-stop',PKG);start()
    node_scrolling('Тестовый проект',reverse=True,enabled=True);tap('Тестовый проект')
    node_scrolling('Поручение отменено — дальнейшие вызовы и публикации не запланированы')
    with server.lock:assert server.development_cancels==[cancel_id]
    screenshot('40-development-cancel-after-restart')
    tap('Главная');node_scrolling('Обновить',reverse=True,enabled=True);tap('Обновить')
    with server.lock:
        server.builtins_enabled=True
        native_task_count=len(server.tasks)
    tap('Обновить')
    node_scrolling('Центр управления',reverse=True)
    screenshot('44-connected-home')
    node_scrolling('Быстрые действия')
    screenshot('45-home-native-shortcuts')
    section('Быстрые действия')
    node_scrolling('Штатные действия',reverse=True)
    node('MONITOR',enabled=True)
    assert find_node(dump(),'Исправить всё',actionable=True) is None, 'Unqualified repair became executable'
    tap('MONITOR')
    node_scrolling('MONITOR — завершено')
    with server.lock:
        monitor_id=str(uuid.uuid5(uuid.NAMESPACE_URL,'phantom-control:builtin:v1:monitor'))
        native_runs=[run for run in server.quick_runs.values() if run['action_id']==monitor_id]
        assert len(native_runs)==1 and len(server.tasks)==native_task_count
        assert native_runs[0].get('analysis') is None
    screenshot('35-native-builtins')
    with server.lock:server.online=False
    adb('shell','am','force-stop',PKG);start()
    node_scrolling('Штатные действия',reverse=True)
    assert find_node(dump(),'MONITOR',actionable=True) is None, 'Offline builtin could start'
    screenshot('36-native-builtins-offline')
    with server.lock:server.online=True
    tap('Главная');node_scrolling('Обновить',reverse=True,enabled=True);tap('Обновить')
    # Finish the prior refresh before revocation. Capture the actual enabled
    # control once; a foreground poll may lock it before a second lookup.
    refresh_control=node('Обновить',enabled=True)
    with server.lock:
        revoke_request_start=len(server.requests)
        server.token=None
    x1,y1,x2,y2=map(int,re.findall(r'\d+',refresh_control.get('bounds')))
    adb('shell','input','tap',str((x1+x2)//2),str((y1+y2)//2))
    # Either the native tap or an earlier foreground poll must observe the
    # real401 and lock the UI. Never wait for the locked control to re-enable.
    node('Сеанс истёк или отозван. Подключитесь снова.')
    with server.lock:
        assert any(row['method']=='GET' and row['path']=='/v1/status' and row['status']==401
                   for row in server.requests[revoke_request_start:]), 'Revocation was not observed by actual API request'
    section('Настройки');node('Одноразовый код')
    screenshot('03-revoked')
    adb('shell','am','force-stop',PKG);start()
    node('Подключите персональный сервер, чтобы увидеть задачи, квоты и сервисы.')
    (OUT/'result.txt').write_text('PASS: actual Android UI; phone/tablet navigation, both orientations, four themes, chat keyboard, authenticated quick actions with retained history after deletion, invalid code, HTTPS enrollment, failed service state, task execution contract, background return, logout/re-enrollment, preserved task, selected conversation context, independent dialog, model selection, quota deferral without dispatch, explicit provider switching with context, local diagnostic shortcut, queued cancellation, remote revocation, encrypted offline queue and process restart, uncertain submission deduplicated.\n')
    print((OUT/'result.txt').read_text())
except Exception:
    screenshot('failure')
    try:
        # Capture only the app/emulator failure diagnostics in this synthetic lab.
        (OUT/'failure-logcat.txt').write_bytes(adb('logcat','-d','-t','1500','*:W'))
    except Exception:pass
    try:
        dump()
        (OUT/'failure-ui.xml').write_bytes(adb('shell','cat','/sdcard/control-qa.xml'))
    except Exception:pass
    # Synthetic fixture data only; never export tokens, codes or TLS private keys.
    with server.lock:
        (OUT/'failure-fixture.json').write_text(json.dumps(list(server.tasks.values()),ensure_ascii=False,indent=2))
        (OUT/'failure-requests.json').write_text(json.dumps(server.requests,indent=2))
    raise
finally:
    server.shutdown();thread.join();server.server_close()
    if original_ime_setting=='null':
        adb('shell','settings','delete','secure','show_ime_with_hard_keyboard')
    else:
        adb('shell','settings','put','secure','show_ime_with_hard_keyboard',original_ime_setting)
