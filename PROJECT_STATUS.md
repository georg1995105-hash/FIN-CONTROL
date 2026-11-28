# PHANTOM CONTROL — состояние 28.11.2026

Владелец заменил назначение FIN CONTROL на персональное управление инфраструктурой и разработкой. Старые финансовые наработки остаются в main/истории; File Manager+ отдельная ветка, не трогаем. Новый package pro.veor.phantomcontrol. Не публиковать внутреннюю конфигурацию/секреты в публичный Git.

- Alpha02: Android APK build, unit, lint, manifest/digest success на e4113ce5ffad69fbf359b1307e5172eb81264dec: https://github.com/georg1995105-hash/FIN-CONTROL/actions/runs/46182140592 .
- Android 15 (API 35, x86_64) synthetic HTTPS UI contract success на 3ba2e12b464ba36f6f6afdcdb8fefa7d463bd8cd: https://github.com/georg1995105-hash/FIN-CONTROL/actions/runs/46182422893 . Evidence artifact 15277489300. Это проверка фактического Android-клиента с тестовым HTTPS backend, не полный production E2E.
- Отдельная серверная разработка в закрытом репозитории; постоянная очередь, одноразовое подключение, отзыв сеанса, строгая обработка устаревших наблюдений, unprivileged listener. Проверен официальный текстовый API adapter с synthetic transport, реальные модели/ключи и стоимость не проверены, выключено по умолчанию. CLODEX исключён из новой архитектуры.
- Следующие gates: полный Android + настоящий private backend E2E; mapping текущих проверок мониторинга, безопасный ingress/enrollment; доверенная официальная авторизация моделей и бюджет, многошаговый чат, Codex в изолированных рабочих средах, тесты отказов и независимый контроль перед внедрением. Production repair disabled.
- Не считать debug APK готовым приложением. Не выпускать без реальной интеграции и отдельной подписи/OTA.

Требования нового продукта: docs/PHANTOM_CONTROL.md. История первоначальной цели сохранена в main и прежних коммитах.

- Alpha03: связанный диалог, отдельный черновик чата, продолжение выбранного ответа, отмена только очереди. Серверные 33 теста и два smoke PASS, сборка Android ожидается. Не выпускать как production.

## Подтверждённое состояние alpha03
- Exact Android SHA e73795059df11d61929bd1ee8eea1429411293f0: сборка, unit, lint, manifest/digest и расширенный Android 15 (API35 x86_64) synthetic HTTPS UI contract SUCCESS. Runs https://github.com/georg1995105-hash/FIN-CONTROL/actions/runs/46184218905 и https://github.com/georg1995105-hash/FIN-CONTROL/actions/runs/46184218920 . APK artifact 15278548900, UI evidence 15278863628. Тестовые данные; физическое устройство и связка с настоящим backend ещё не проверены.
- В закрытой серверной ветке добавлен изолированный канал к Codex: проверка UID обоих процессов, отдельный запуск, разрешённые модели/effort, очереди, история, квоты и отказ при неизвестном результате. 33/33 теста и 4 отдельные smoke-проверки PASS, включая настоящий backend и отдельные процессы с синтетическим CLI. Реальная модель не вызывалась, production не затронут.
- Следующий gate: штатная авторизация Codex в отдельной изолированной среде и реальный ограниченный запрос, проверка фактического backend с Android, защищённый доступ, затем только разрешённые сценарии автоматизации. Не копировать root-auth; не включать ремонт, не публиковать до приёмки.

## Alpha04 device gate completed; alpha05 in progress
Android HTTPS device contract succeeded at 0ac988009028b417499d20aded1e60fd19c24391 (run 46190115728), app source unchanged from regular CI 46189146338. Alpha05 adds authenticated read-only assessment and task events, no production repair. New exact-SHA device and regular checks required. Real backend and official provider authorization remain pending.
