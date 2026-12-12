# Zana Server Monitor

Android-App, die einen eigenen Heimserver überwacht (Erreichbarkeit, Platten,
Dienste, Zertifikate, Sicherung). Sprachen: Deutsch, Englisch, Kurdisch (Sorani).

Android app that monitors a self-hosted home server (reachability, disks,
services, certificates, backups). Languages: German, English, Kurdish (Sorani).

## Was die App macht

- Prüft alle 15 Minuten im Hintergrund (WorkManager) und meldet Probleme per Benachrichtigung.
- Verbindet sich per SSH mit dem Server und führt **nur lesende Befehle** aus.
- Zeigt zu jedem Befund eine Erklärung: warum, wie wichtig, was tun.
- Speichert SSH-Zugangsdaten verschlüsselt im Android-Keystore (AES-GCM).
- Die App sendet keine Daten an Dritte. Sie spricht nur mit deinen eigenen Servern.

## Wichtig vor dem Benutzen

- Dies ist ein privates Hobbyprojekt, **ohne Garantie** (siehe LICENSE).
- Die App hält SSH-Zugangsdaten. Prüfe den Code, bevor du ihr deinen Server anvertraust.
- Der Server-Teil (Skripte, Auswertung) ist nicht Teil dieses Repos.
- Der Paketname ist noch `com.example.zanaservermonitor`. Ändere ihn, wenn du die App weitergeben willst.

## Bauen

Voraussetzungen: JDK 25 (wie im CI), Android SDK (compileSdk 37, minSdk 24).

    ./gradlew assembleDebug
    ./gradlew testDebugUnitTest

Die APK liegt danach unter `app/build/outputs/apk/debug/`.
Das Release-Workflow (`.github/workflows/release.yml`) braucht eigene Signatur-Geheimnisse
im eigenen Fork; es sind keine Schlüssel in diesem Repo.

## Drittkomponenten

sshj, Bouncy Castle, AndroidX WorkManager (jeweils eigene Lizenzen, siehe
`gradle/libs.versions.toml`). Die Schriftdateien `server_monitor_roboto_*.ttf` sind
Roboto (Apache License 2.0).

## Anleitung für den Heimserver

Allgemeine Anleitung zum Fehlerfinden, Sichern und Warten: [docs/heimserver](docs/heimserver/README.md).

## Lizenz

MIT, siehe [LICENSE](LICENSE).
