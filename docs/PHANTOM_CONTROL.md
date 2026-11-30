# PHANTOM CONTROL — initial implementation

New owner-only product, distinct Android package pro.veor.phantomcontrol. FIN CONTROL and other branches are preserved. No production service, credentials, internal endpoint or infrastructure topology is included in this public client.

Protocol v1: explicit HTTPS origin, authenticated GET /v1/status and GET /v1/tasks, POST /v1/tasks with request_id, kind, model, title. Status includes version=1, observed_at, services (name/state/detail), capabilities (kind/models), autopilot. Tasks include id/kind/state/title/result. Capabilities come from the server; missing executors cannot be launched. A retry of an uncertain submission of identical content uses its existing request UUID within the session. Tokens are held in memory only. TLS verification remains platform default, redirects disabled.

First acceptance: unit tests, APK build and lint, actual client/server integration in isolation, safe authentication, durable task journal, recovery and no false green statuses. Server-side orchestration, official model adapters, permission policies, production rollout, verified model switching, auto-remediation and release signing are distinct next steps. No CLODEX. No new monitoring, production changes, paid services or release authorization from this branch alone. Do not treat debug build as complete product.

## Build and UI follow-up
First CI #46181026921 failed before Kotlin compilation: Maven Central HTTP 429 resolving AGP transitive dependencies. Use the already deployed Phantom project's Google-hosted Central mirror first, no versions or security checks changed. Refresh while the app is in foreground, back off on connection errors, clear unauthorized sessions; no background monitor added. Labels distinguish read-only diagnostics and missing observations.

## Alpha02 owner enrollment
Replace permanent bearer entry with one-use 256-bit enrollment code exchanged at /v1/session; session expiry 12h; revoke via POST /v1/session/revoke. Codes never persisted in client, bearer remains in ViewModel memory only. If initial response is lost request a new code. A 401 clears the session, a failed logout warns if remote revocation is unconfirmed. Server-side jobs remain independent of UI. No automatic repair. Private service PR 1455. Android runtime TLS testing still required.

## Device acceptance of alpha02
Android 15 x86_64 synthetic HTTPS UI contract CI SUCCESS: https://github.com/georg1995105-hash/FIN-CONTROL/actions/runs/46182422893 (head 3ba2e12b464ba36f6f6afdcdb8fefa7d463bd8cd). Evidence artifact 15277489300. Regular APK build CI 46182140592 SUCCESS. No physical device or actual private backend E2E yet.

## Alpha03 conversation continuation
Explicit new conversation or follow-up to a completed turn, six previous turn pairs maximum, separate task/chat drafts, model selection, automatic selection of successful pending response, queued-only cancel, feature negotiation for older server. Server history is currently limited to the latest 40 entries returned to app. Server changes have 33/33 local tests and both process smoke tests passed. No live model or production deployment. Android build and device checks pending.

## Подтверждённое состояние alpha03
- Exact Android SHA e73795059df11d61929bd1ee8eea1429411293f0: сборка, unit, lint, manifest/digest и расширенный Android 15 (API35 x86_64) synthetic HTTPS UI contract SUCCESS. Runs https://github.com/georg1995105-hash/FIN-CONTROL/actions/runs/46184218905 и https://github.com/georg1995105-hash/FIN-CONTROL/actions/runs/46184218920 . APK artifact 15278548900, UI evidence 15278863628. Тестовые данные; физическое устройство и связка с настоящим backend ещё не проверены.
- В закрытой серверной ветке добавлен изолированный канал к Codex: проверка UID обоих процессов, отдельный запуск, разрешённые модели/effort, очереди, история, квоты и отказ при неизвестном результате. 33/33 теста и 4 отдельные smoke-проверки PASS, включая настоящий backend и отдельные процессы с синтетическим CLI. Реальная модель не вызывалась, production не затронут.
- Следующий gate: штатная авторизация Codex в отдельной изолированной среде и реальный ограниченный запрос, проверка фактического backend с Android, защищённый доступ, затем только разрешённые сценарии автоматизации. Не копировать root-auth; не включать ремонт, не публиковать до приёмки.

## Alpha05 — read-only assessment and execution history
Adds a separate Autopilot screen showing authenticated assessment_v1 from the existing server evidence, explicit incomplete coverage and no repair activation. Old servers show unavailable rather than a green state; stale data cannot display a current assessment. Assessment is cached inside the existing encrypted record with backward-compatible decoding. Task event history requests the journal-bound task_events_v1 endpoint, verifies cursor/order/identity, shows server timestamps and uses bounded pages. It is fetched on demand; offline event pages are not yet persisted. The device fixture is synthetic. No production service, real inference, automatic repair, signing or OTA is authorized by this change.

## Alpha06 — durable composer
Task and chat draft text, selected conversation identity and outstanding chat request ID are stored in the existing encrypted record. Admission clears the corresponding draft in the same atomic record update as outbox insertion. Unsent drafts autosave after a short debounce and on backgrounding; abrupt process termination before the visible saved indicator is not guaranteed. Missing historical chat parent requires explicit new dialog or selection. Existing records decode without composer fields. Logout clears local drafts with other local data. Actual device regression includes force-stop/restart of both drafts and a selected conversation; not yet accepted. No live backend, real models, repair, signing or OTA claimed.

Alpha06 follow-up persists separate selected task kind/model and chat model, alongside draft text. If a previously selected profile disappears, show it as unavailable and require explicit selection; no implicit downgrade/fallback. Device workflow now triggers on app source/config changes as well as QA changes. The device scenario selects the non-default chat model, restarts both before initial and follow-up submission, and verifies the actual model received by the synthetic HTTPS fixture.

## Alpha07 — complete server-side terminal history via pagination
Authenticated task_history_v1 exposes bounded pages (40 records) with journal-bound cursors; phone/tablet can load older completed tasks and dialogs, cache the last page per kind in the encrypted record, and select an older completed chat as context. Active tasks remain in the recent list; no full local unbounded download. On revocation cached pages are hidden. The QA fixture seeds 45 older chats to verify second-page retrieval and offline restart. Actual CI and backend integration pending.

## Alpha08 profile catalog and durable conversation lookup
Large catalogs group exact server profile IDs by model; the user explicitly selects the full profile, including any server-supplied effort. Small catalogs retain direct selection. No model is invented or enabled by the client. Acknowledged chat requests remain tracked after outbox removal; lookup batches stay within the server limit of 20 even when 20 other requests are pending. Synthetic device fixture expanded to 10 models/58 profiles; selects ultra and verifies persisted choice after process restart. Pending CI; not a live model or production release.

## Alpha09 offline task event evidence
The most recently read event page for up to 12 task IDs is retained in the same encrypted journal-bound record, with its requested cursor; invalid identities/cursors are rejected. Offline view explicitly marks cached evidence; revoked/replaced journal locks cache. No new server endpoints or repair capability. Device fixture exercises reading events after force-stop with network unavailable. Model group labels are single accessible controls, with scroll reset on group change. Pending CI.

## Signed candidate verification

Use Android Build Tools 35 after the GitHub build. Keep the dedicated PHANTOM CONTROL signing key in protected storage. Take the certificate fingerprint from the trusted release record and the expected APK digest from the immutable signing output. Verify the exact signed bytes before qualifying an upgrade or making the candidate available for OTA.

```sh
python3 -B tools/verify_phantom_control_release.py candidate.apk \
  --build-tools "$ANDROID_HOME/build-tools/35.0.0" \
  --expected-sha256 "$EXPECTED_APK_SHA256" \
  --certificate-sha256 "$PHANTOM_CONTROL_CERT_SHA256" \
  --version-code "$RELEASE_VERSION_CODE" --version-name "$RELEASE_VERSION_NAME"
```

The check returns the verified package, version, signer, APK digest and native ABI list. An empty ABI list means the APK declares no native libraries. The release record requires the independently provisioned signing identity and a verified candidate. [Android APK signing](https://developer.android.com/tools/apksigner)

## FULL continuation: code33 (source candidate, not release)

The four-tab navigation now has a durable encrypted copy bound to journal identity. The code32 phone/tablet UI scenario exposed a cold process restart returning to Home because Activity saveable state alone was insufficient. The next device run verifies restoration to the indexed dialog view, selected conversation, editor and pending request. Rename replay after a lost reply passed in code32; its complete UI run did not pass and is not acceptance for this candidate.

The version 3 quick catalog retains scoped descriptions, modes and the selected subscription profile, synchronizes revision-checked server order/icons, and permits up to 64 actions/all seven registered read steps. Existing v2 servers retain their previous request contract. The currently registered operations grant read access only; the execute mode grants no infrastructure repair authority. Optional analysis uses the existing server task queue and its quota policy. A pending launch preserves both request ID and original action revision; catalog edits cannot silently retarget its retry. Ordinary checks do not call a model.

Action forms, catalog/history and four recent typed reports share the existing encrypted store and are hidden on revocation/journal lock. A successful create clears its durable editor with the acknowledged outbox entry; failed acknowledgements retain the same intent. Result lookup reads an existing run, including after definition deletion, and cannot start a model. Home previews stay compact and the full report opens on request. Synthetic HTTPS device coverage now includes negotiated scoped analysis and an offline report after process death; actual device acceptance remains pending CI. No production deployment, managed repair, official release or OTA publication is claimed.

## FULL continuation: code35 (source candidate, not release)

Native Home and Autopilot now consume the server's negotiated `autopilot_v1` snapshot, fixed-scope policy and paginated audit. A switch request is encrypted before transmission; an explicit retry retains its journal-bound ID/revision/digest. There is no background retry of an uncertain ON. OFF may supersede it using a new CAS request after a fresh read. An uncertain response invalidates freshness, and an acknowledged historical change is followed by a current-state read. No local toggle is presented as server confirmation. The current page and unresolved intent survive process death and are hidden on revocation/lock. Turning the controller on remains impossible without a registered server policy and live trusted executor; this client change does not implement or activate production repair.

The source also fixes a navigation regression exposed by signed code34 phone/tablet rotation: an unpaired Settings screen must survive rotation when both old and new journal identities are absent. Losing an established identity still resets navigation, while first enrollment keeps Settings and startup can restore journal-bound stacks. Code34 unit/lint passed; signed upgrade device checks failed at this rotation scenario. Existing successful code33 signed checks do not transfer to this candidate. New identity/event/CAS unit cases and a synthetic HTTPS UI scenario cover lost switch acknowledgement, process restart, explicit retry, OFF and offline audit. Android build/device validation runs only in Actions; no build or emulator ran on CONTROL. Real repair, physical ARM acceptance, private server CI, official release and OTA publication remain unconfirmed.

The code34 UI evidence also showed Home selected while its content was Settings: Settings had been pushed into Home's retained stack before enrollment. Destination ownership is now explicit (Settings/infrastructure/actions in Menu, dialogs in Chat, analysis report in Home); stored navigation from early source candidates is normalized. The tab selection and visible page must agree. The signed checks and HTTPS device checks must be repeated for this changed source, not merely marked accepted from an earlier candidate.

## Historical unpublished candidate: code34 / 1.1.4

The version is held at code34 until its mandatory upgrade acceptance succeeds over the fully verified signed code33. The intervening code35 source passed unit/build/lint but its signed device jobs correctly refused to run without a successful adjacent code34. None of these candidates was an official release or OTA publication; artifact identities remain their exact source SHA and APK digest. The adjacency, certificate and successful-workflow checks are preserved.

Reports now open as a native page, retain the source tab and return to the launching screen. The encrypted report page can survive an offline cold restart without rerunning a check or model. Menu uses compact native rows and two columns on tablets. Explicit logout from Settings opens a fresh public pairing view, discarding previous private navigation; a revoked/locked cache still resets to Home. Code35 phone evidence exposed the logout return to Home. Its tablet evidence showed a partially clipped Settings row whose clickable bounds extended below the visible parent. QA now scrolls until the entire actionable control fits its visible ancestors; 10 helper tests passed, including that exact clipping case. The remaining code35 UI scenario did not complete and is not acceptance for this source. Android verification, signed upgrade and both full HTTPS UI scenarios are required again for this changed artifact.


## Current unpublished candidate: code36 / 1.1.6

Application source d1ad787c9c982f7b449b56803c9e1bce5133734a passed Android unit/build/lint (run 46322724290) and all four signed-candidate jobs, including phone/tablet upgrade from the successful signed code35 (run 46322724323). Complete answers use negotiated bounded transport and a 16 KiB answer limit; selected history pages retain whole records. Chat utility buttons wrap on narrow screens. A development handoff preserves the entire owner draft or explicitly labels a bounded context excerpt. None is an official published release or proof of production OTA.

The full synthetic HTTPS UI run 46322724331 failed: phone gestures started over the fixed composer instead of the message viewport, and tablet attempted Home refresh while the button was above its preserved scroll position after closing a report. The QA continuation swipes within visible scrollable bounds and scrolls back to the refresh control. It retains enabled/full-visibility checks, actual cancellation/server assertions, all prior scenarios, and adds the helper/fixture tests to CI. No application or version change accompanies these QA-only corrections; no successful signed build is repeated for this edit. The new complete phone/tablet UI run must succeed before UI acceptance is claimed. Mandatory private backend checks, real repair and end-to-end VPN/store/restore acceptance, physical ARM acceptance, official release and OTA remain open.


## Signed development candidate: code37 / 1.1.7

Long chat input negotiates `long_inputs_v1` and sends `X-Phantom-Long-Inputs: 1`. Drafts and UTF-8 text imports accept up to 16,384 UTF-16 units with a conservative 32 KiB JSON/UTF-8 bound. The current selected turn stays complete inside the unchanged 64 KiB server context budget; older whole pairs yield to that budget. This changes no model, effort, quota cap, paid adapter activation or network retry policy. A long draft remains encrypted when an older server cannot accept it; submission is disabled until its negotiated bound is met. History, dialog messages and task projection accept complete long chat titles. The bounded encrypted cache is now 16 MiB to fit 120 snapshot records, six cached pages and durable intents at the admitted wire bounds; encryption, atomic write/readback, revocation and request IDs are unchanged.

Development authorization remains 4000 characters. A larger owner chat draft offers an explicitly labelled excerpt handoff and retains its complete original in chat. Unit cases cover multibyte/escaping/surrogates, old-server refusal, full draft/import and the excerpt boundary. The synthetic HTTPS UI scenario retains a message over 7000 characters through cold restart and checks one complete server admission before the complete-answer/offline scenario.

Source `f87b21271bf98019ded5463d1e5b895ce0359aec` passed Android verification run46327994722 and all four signed-candidate jobs in run46327994670, including signed36-to-37 upgrade on Android15 phone/tablet. The APK digest is `913d9a4ce03f44cc7a1fc6aed6a44822c3e3787e89cab2237943918466397172`; the existing pinned production signing identity is unchanged. Downloaded artifact bytes/source metadata and the four successful jobs passed the explicit production-selection gate. This is a development candidate; official release, production rollout and production OTA remain unverified.

The full synthetic UI run46327994774 failed on tablet at Home history refresh: the test incorrectly scrolled upward to a button below its report. The correction restores forward scrolling for this Home control and preserves reverse scrolling for catalog refresh above a retained list. Phone reached the scoped VPN report and rendered the complete PROBE aggregate; its test incorrectly required that substring to equal the entire description. The correction uses the existing substring matcher. Corrected full UI acceptance remains pending. This QA-only change does not require repeating the successful signed build. Optional VPN reports show the existing native PROBE aggregate with separate freshness and transfer coverage; they explicitly retain unverified DNS, regions, network switching, egress and user-session coverage. Missing optional evidence remains compatible with older servers.


The prepared production HTTPS acceptance workflow no longer pins the obsolete code27 APK. Manual dispatch explicitly selects an existing signed run, full source SHA, APK digest and version. The gate rejects a fork, other branch/workflow/event/SHA, missing jobs, or any failed/skipped signed upgrade; official certificate/package/version and actual bytes are rechecked with Android tools in Actions. Credential/endpoint preflight runs before artifact download or emulator boot. Selection of the real successful code36 signing run 46322724323 passed the new read-only metadata gate; synthetic tests rejected substitution of source, bytes, certificate and version. The live production scenario itself was not run, no pairing credential was created, and no production session was enrolled. This acceptance scenario does not replace mandatory private backend CI, full synthetic UI, physical-device acceptance or final release/OTA checks.

## Recovery journal messages and connection failures (code38, prepared)

The autopilot journal now names the actual backend recovery phases in Russian: reservation, dispatch, verified result, canceled preflight, rollback and explicit operator reconciliation. An unknown future event remains a neutral event, never an assumed success. TLS verification, name resolution, connection refusal and interrupted enrollment have distinct actionable messages; no raw exception, address, key or token is exposed. An uncertain enrollment can already have consumed its code, so the message does not invite blind replay. Existing encrypted drafts and queue recovery are preserved.

Version1.1.8/code38 passed remote unit/build/lint (46339184800), signing and both genuine signed37-to38 upgrade jobs (46339184728). The full phone/tablet UI run46339184819 failed in both forms when newly advertised built-ins remained absent from the restored catalog; earlier long-input/restart/exact-admission and complete-answer/offline-cache stages passed. Full UI is not accepted. No official release, production deployment or OTA publication is implied.

The compatible v4 catalog additionally advertises six immutable built-ins separately from custom definitions: MONITOR, Fix all, panel, VPN, store/bot and backups. Home and Quick actions show the built-ins and Add action. Native reports use the existing durable request/result/history and encrypted offline cache, with no model/profile selected and no custom action slot consumed. Fixed step/key/revision and missing-source validation prevent relabeling an arbitrary operation as a native button. The total pending-run bound is64custom+6built-in identities, preserving the original64custom action budget.

Fix all is visibly disabled with a specific missing-executor reason; the server also rejects it. This is an explicit remaining FULL gap, not successful automatic repair. An unavailable report source remains unavailable. An optional missing built-in array preserves old-server compatibility; offline stored buttons/results are retained and execution disabled. New UI acceptance checks one actual native MONITOR request, unchanged model-task count, its history label and offline cache; they have not run for code38 yet.


## Long Codex instructions and common product chrome (code39, prepared)

The development form negotiates optional `extended_limits` version3: 16Ki UTF-16 units and a conservative32KiB JSON/UTF-8 budget. Version2 catalogs and older900-character catalogs remain usable. Large drafts, selected profile/scope and Chat→Codex handoffs retain their complete text in the encrypted store across process death. An old backend disables sending a larger draft and explains its actual limit; it does not delete or silently trim that draft. If selected conversation context exceeds the transport bound, an explicitly labelled excerpt retains the original conversation. All registered source files within the catalog bound are selected initially; the advanced scope picker can narrow them. No source permission is expanded.

`X-Phantom-Long-Development` separately negotiates complete development titles in the unified task projection. This is independent of long Chat input support, so code38 and older clients receive labelled development previews. Local model/profile/quota settings and the32KiB request/128KiB total prompt/server authority remain unchanged.

Phone and tablet share the supplied P./PHANTOM CONTROL header and a consistent refresh action. Chat and Codex navigation use the supplied bubble/code outline shapes, drawn as vectors without a new image or icon dependency. The chat history actions wrap at narrow/system text sizes. These changes still require remote Kotlin/unit/lint/signing and complete native UI validation; no CONTROL build is permitted. The added native contract checks a complete long-answer handoff, encrypted draft restart, all7 synthetic allowed files, one fake development admission, exact CI display and legacy send refusal. Synthetic CI is not production autonomous-development acceptance. Version1.1.9/code39 is prepared, not an official release.


Code39 also corrects that actual catalog-refresh defect: an explicit general Refresh reloads an already loaded quick-action catalog after server status, using the existing read-only authenticated endpoint. Newly deployed built-ins no longer remain hidden behind the encrypted old catalog. This adds no model request, new probe or background polling loop. The native assertion that exposed the defect is retained. The final revocation scenario waits for the prior refresh to finish and taps a previously captured actual enabled Refresh control once, so a concurrent poll can lock it safely; an actual post-revocation status401 and the locked UI are still mandatory.

The release verifier additionally reads every actual native ELF without extraction, validates ABI/header/load boundaries and16KiB load alignment for64-bit Android, preserving legitimate4KiB32-bit compatibility. This complements the existing signature, exact package/version/digest/ABI and ZIP16KiB checks. Its malformed-header, wrong-architecture, missing-ABI and64-bit4KiB fixtures run before the trusted signing build; the actual signed code38 libraries passed the parser separately. This is not physical ARM or16KiB-device acceptance. Native rendering counters are collected over an uninterrupted chat/input/model/poll window on the emulator; no physical jank threshold is invented. Debug APK retention is one day; required signed/UI evidence retention is preserved.


## Development cancellation (code40, prepared; not release)

The optional `development_cancel_v1` capability adds an authenticated cancel
control to queued/running Codex jobs. A receipt is required before showing an
accepted cancellation request. A running call remains visibly pending until
the server confirms its safe completion; unknown external outcomes retain the
review state. The app keeps polling pending cancellation, disables repeat
buttons and does not silently replace the selected model or effort. New
cancelled receipt/list states are explicitly negotiated, preserving old
server and client parsing. Interrupted acknowledgements can be reconciled by
the same job ID without a second development admission.

The native synthetic scenario now seeds a separate queued job, taps the real
cancel button once, verifies its exact ID, confirms no task/provider admission
and checks the authoritative cancelled result after process restart. This
scenario is prepared, not yet accepted. Server source has310 warnings-as-errors
regressions passing; mandatory private hosted CI is still blocked by the
account's exhausted free allowance. Android builds/emulators remain hosted.

Code39's exact app SHA ed83f260ce8dd51fda916d5e25c01ce585aa2262 passed build,
unit, lint and all4 signing/38-to-39 upgrade jobs. Its full native UI workflow
finished with the same final post-revocation navigation failure on phone and
tablet: the selected Menu tab and visible Home body became inconsistent after the
journal lock changed. The prior code re-keyed only the navigation state
delegate; Code40 keys the whole
navigation subtree at the journal-lock boundary. The existing real401,
locked-data, Menu-to-Settings and process-restart assertions remain mandatory;
this source fix has not yet passed the native workflow. Both39 runs reached
and passed complete long-Codex handoff/restart/single admission, legacy limit
retention, native MONITOR/no-model and offline builtin refusal. Those partial
proofs do not make the full run successful. Emulator HWUI counters are retained
without a physical performance claim (phone181frames/161janky in the measured
window); physical ARM and performance acceptance remain open. Public storefront read-only
Chrome run46346282676 passed four responsive widths and current static hashes;
no checkout, customer account or subscription was used. This does not replace
YooKassa sandbox, physical ARM, root repair acceptance or production OTA.
