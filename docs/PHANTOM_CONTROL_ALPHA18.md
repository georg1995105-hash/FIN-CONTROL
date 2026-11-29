# PHANTOM CONTROL · alpha18 — исправление фона на планшете

## Причина
Независимая визуальная проверка **точных UI-скриншотов alpha17** обнаружила критический контрастный дефект на Pixel C: центр экрана `#303030`, несмотря на активную светлую тему с `background=#F0F2F4`. Большие части экрана выглядят тёмными, при этом текст остаётся чёрным. На телефоне экран окрашивает Scaffold; на планшете layout использовал Row + Body без фонового Surface.

## Исправление
Покрыть ControlScreen верхним Material 3 Surface с `colorScheme.background` и `fillMaxSize()`, не менять rail/navigation/business logic/данные. Добавлена **обязательная Android 15 tablet screenshot regression** с проверкой реального пикселя по центру сразу после cold start, а также два чистых stdlib теста raw screencap decoder. Прежняя UI-регрессия не обнаруживала контрастный дефект и не должна больше давать ложный успех.

## Release gate
Alpha18 — новый кандидат, требует exact-SHA assemble/unit/lint, phone/tablet HTTPS UI, signed upgrade alpha17→alpha18 и **осмотр нового screenshot evidence**, включая фон. Auto-ремонт, реальные быстрые действия production и in-app OTA остаются не приняты. APK не объявлять стабильным до полного release acceptance.
