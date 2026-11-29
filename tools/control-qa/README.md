# Device contract QA

The actual Android client is installed in Android 15 (API 35). The fixture uses synthetic data and HTTPS with a per-run certificate, trusted only in an ephemeral debug manifest overlay for the emulator host. No insecure trust code or lab CA is committed to the app. No lab APK is uploaded or distributed. Only screenshot/result evidence is collected. The private server is independently tested against the same v1 contract; this fixture does not establish a production connection or prove the private server's end-to-end operation with Android. No real payments, credentials, production endpoints, or model calls.

Test path: invalid code, successful enrollment, visible failed service, explicit diagnosis task, background return, logout, task history after re-enrollment, remote revocation, process restart. Failure must fail the workflow, not mark it optional.

Alpha03 extends the synthetic device contract with two related chat turns (parent ID verified at fixture), independent conversation with a different model profile, and queued task cancellation. No real model API or production data. Device result must be observed before claiming success.

The device contract runs on Pixel 6 and Pixel C emulator profiles. It records the authenticated settings screen in both orientations, all four selectable themes and the open chat keyboard. The separate signed workflow installs the verified adjacent APK first, sets a theme, upgrades in place and checks the installed bytes and version, saved theme in both orientations and public HTTPS rejection of an invalid enrollment code. Cloud jobs use no production enrollment credentials. Installing an APK with ADB and trying an invalid code do not demonstrate the application's OTA installer or a successful production session.
