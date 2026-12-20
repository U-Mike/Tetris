# Blockly – Projektnotizen

Fallende-Blöcke-Spiel für Android-TV/Fire TV, Tablet und Handy (Gamepad/Fernbedienung, kein Touchscreen nötig).
App-Name „Blockly“, Paket `com.example.tetris` (nicht ändern – sonst installiert sich keine neue Version mehr über
die vorhandene), ein Modul `:app`. Kommunikation mit dem Nutzer auf **Deutsch**.

## Herkunft und Weiterentwicklung (seit 20.12.2026)
- Ursprünglich in Android Studio auf dem Surface-PC entwickelt: `C:\Users\U-Mik\AndroidStudioProjects\Tetris`
  (Ordner heißt noch „Tetris“, Stand 30.11.2026). Am 20.12.2026 nach GitHub übernommen (`U-Mike/Tetris` – Repo heißt wie der
  PC-Ordner, das Spiel Blockly; öffentlich, Nutzerentscheidung). Weiterentwicklung wie bei MyIPTV: im Chat, Build und Release über GitHub.
- Ablauf: Code ändern → auf `main` pushen → `.github/workflows/build.yml` baut `assembleRelease` (JDK 25, weil
  `gradle/gradle-daemon-jvm.properties` das für Gradle verlangt) und veröffentlicht Release `v1.1.<Lauf>` mit
  `Blockly.apk` + `version.json`; nur die letzten 5 Releases bleiben; reine `.md`-Änderungen bauen nicht.
  Protokoll jedes Laufs im Branch `ci-log` (`status.txt`, `build.log`). Fehlen die Secrets, baut der Ablauf
  unsigniert zur Probe (Fehler im Code werden sichtbar) und veröffentlicht nichts. Neu bauen ohne Codeänderung:
  Zahl in `.github/rebuild.txt` erhöhen (leere Commits starten wegen des Pfadfilters keinen Bau).
- versionCode = Minuten seit 1.1.2026 (GitHub und PC gleich gerechnet), versionName auf GitHub „1.1.<Lauf>“,
  am PC „1.1-lokal“.
- Erstinstallation (und Versionen ohne Update-Funktion, bis 1.1.5): Fire TV mit der App „Downloader“ und
  `https://github.com/U-Mike/Tetris/releases/latest/download/Blockly.apk`. Danach kommen Updates über das Spiel.
- Update-Funktion (seit 20.12.2026, nach dem Vorbild von MyIPTV): `update/AppUpdate.kt` (version.json holen,
  APK laden, PackageInstaller-Session, `StatusReceiver`, `ReplacedReceiver` öffnet Blockly nach dem Update wieder –
  auf Android 10+ evtl. vom System verhindert, dann von Hand starten) + `ui/screens/UpdateScreen.kt` (Zustände
  Suchen/Aktuell/Offline/Angebot/Erlaubnis/Laden mit Balken/Installieren/Fehler, B schließt und bricht ab).
  Automatisch: `AppViewModel.onAppResumed` (aus `MainActivity.onResume`) prüft höchstens alle 6 h, das Angebot
  zeigt NUR das Hauptmenü (`MainMenuScreen.update` → `takeUpdateOffer`), nie mitten im Spiel. Von Hand:
  Einstellungen → „Update“ (zeigt die installierte Version). Android 8+: einmal „Unbekannte Apps installieren“
  für Blockly erlauben – das Spiel öffnet die Einstellung und macht nach Zurück von selbst weiter
  (`resumeCount`); Fire OS 6: Entwickleroptionen → Apps unbekannter Herkunft. Netz/Installation laufen in eigenen
  Threads und schreiben nur @Volatile-Felder, Menü und Texte baut der Spiel-Thread. Berechtigungen INTERNET +
  REQUEST_INSTALL_PACKAGES (vorher hatte das Spiel gar keinen Netzzugriff).

## Signatur
- Eigener Release-Schlüssel `signing/blockduel-release.jks` + `keystore.properties` (Passwörter) – liegen NUR auf
  dem PC und sind per `.gitignore` ausgeschlossen. NIE einchecken, nie im Chat ausgeben.
- GitHub bekommt ihn über zwei Secrets, die der Nutzer selbst angelegt hat: `KEYSTORE_BASE64` (jks als Base64) und
  `KEYSTORE_PROPERTIES` (Inhalt von keystore.properties). Der Workflow schreibt daraus `signing/release.jks` und
  `keystore.properties` (setzt `storeFile` selbst); `app/build.gradle.kts` liest wie bisher keystore.properties.
- Mit demselben Schlüssel installiert sich jede GitHub-Version als Update über die vom PC installierte – Rekorde und
  Einstellungen bleiben. War auf einem Gerät eine Debug-Version vom PC (anderer Schlüssel), muss sie einmal
  deinstalliert werden.

## Technik
- AGP 9.5.3, Gradle 9.6.0, compileSdk/targetSdk 37, minSdk 24, Java 11, Versionskatalog `gradle/libs.versions.toml`.
- R8-Optimierung im Release AUS: verschobene Kotlin-Bibliotheksklassen gaben auf dem Fire TV Stick 4K (Fire OS 6 /
  Android 7.1) beim Start `IllegalAccessError`. Keep-Regeln in `app/src/main/keepRules/rules.keep`.
- Aufbau (`app/src/main/java/com/example/tetris/`): `MainActivity`, `AppViewModel`; `game/` (Board, Tetromino,
  PlayerGame, GameSession, GameTypes), `ui/` (GameSurfaceView, Renderer, GameBackdrop, Menu, Themes,
  `screens/`), `input/ControllerManager` (Gamepads, Controller-Test), `audio/` (SoundManager, Synth),
  `data/` (Records, Settings). Tests in `app/src/test` (GameLogicTest, ProfilesAndHoldTest).
- Manifest: läuft im Querformat, Leanback-Starter + TV-Banner, `configChanges` inkl. keyboard/navigation (Verbinden
  eines Bluetooth-Controllers darf die Activity nicht neu starten).

## Regeln
- Viele Quelldateien haben Windows-Zeilenenden (CRLF, vom PC) – beim Bearbeiten beibehalten, nicht umwandeln.
- Zugangsdaten/Passwörter des Nutzers nie ausgeben oder einchecken.
- Vor dem Installieren auf Geräten den Nutzer fragen.
