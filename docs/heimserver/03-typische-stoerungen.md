# 3  Typische Störungen, Schritt für Schritt

Jede Anleitung beginnt mit dem Symptom. Befolge die Schritte **der Reihe nach** und brich bei
dem Schritt ab, der das Problem erklärt.

## 3.1  Webseite von außen nicht erreichbar

1. Schnellcheck und Test mit `curl --resolve` (Kapitel 2). Antwortet der Test? Dann läuft der
   Server richtig und das Problem liegt davor.
2. `uptime`: Kurze Laufzeit = Neustart.
3. DNS: `getent hosts <deine-domain>` und `curl -s -4 ifconfig.me`. Verschiedene Adressen =
   der Dynamic-DNS-Eintrag zeigt auf eine alte IP (z. B. nach Router-Neustart).
4. Router: Sind die Portweiterleitungen für 80 und 443 zu diesem Server noch eingetragen?
   Nach Router-Neustart oder Firmware-Update sind sie manchmal weg.
5. `ss -tlnp | grep -E ':(80|443)\b'`. Fehlt 443, läuft der Webserver nicht:
   `docker logs --tail 40 <webserver-container> 2>&1`.
6. Zertifikat: Im Log des Webservers nach „certificate“ oder „acme“ suchen. Eine automatische
   Erneuerung braucht Port 80/443 von außen.

## 3.2  Fehler direkt nach einem Update

1. Meldete das Update-Skript Erfolg oder eine Rückrollung?
2. Test mit `curl --resolve`. Antwortet der Server, aber der Browser zeigt Fehler: Seite hart
   neu laden (Strg+Umschalt+R), gegebenenfalls Websitedaten im Browser löschen.
3. `docker ps -a`: Ist ein Container „Restarting“? Dann `docker logs --tail 40 <container> 2>&1`.
   Die letzte Zeile nennt oft Dateiname und Zeile des Fehlers.
4. Auf den letzten funktionierenden Stand zurück (Skript, Snapshot oder Backup).
5. Notiere die Fehlerzeile aus Schritt 3. Sie ist die Information, die ein Entwickler braucht.

## 3.3  Platte „nicht eingehängt“

1. `lsblk -o NAME,SIZE,FSTYPE,LABEL,MOUNTPOINT`. **Fehlt sie komplett:** USB-Kabel, anderer
   Port, hat die Platte Strom (manche brauchen ein Netzteil)? Dann `dmesg -T | tail -30`.
2. **Sichtbar, aber ohne MOUNTPOINT:** `mount <einhängepunkt>` (nutzt die Zeile aus `/etc/fstab`).
3. Prüfen: `findmnt <einhängepunkt>` zeigt eine Zeile mit `rw`.
4. Container, die die Platte nutzen, **neu starten**, damit sie die Platte wieder sehen
   (`docker restart <container>`). Ein Container hält sonst oft einen alten, leeren Zustand.
5. **`mount` schlägt fehl?** Lies die Fehlermeldung. „wrong fs type“ oder „unknown filesystem“
   = Dateisystem beschädigt. „is already mounted“ = schon eingehängt. Dann `dmesg -T | tail -30`
   und **hier stoppen**.

> **Keine Reparaturbefehle (`fsck`, `ntfsfix`) auf Verdacht.** Sie können Daten verändern.
> Erst die Platte lesend sichern oder Rat holen.

## 3.4  Eine Cloud-Software (z. B. Nextcloud) zeigt Ordner leer

Dateien liegen auf der Platte, die Software zeigt sie nicht? Sie kennt Änderungen nicht, die an
ihr vorbei passiert sind (Platte war weg, Dateien direkt kopiert).

1. Erst die Platte prüfen (3.3).
2. Die Dateien neu einlesen lassen. Bei Nextcloud im Docker-Container zum Beispiel:
   `docker exec -u www-data <nextcloud-container> php occ files:scan --path="<benutzer>/files/<ordner>"`.
   Andere Software hat andere Befehle; lies deren Dokumentation.
3. Fehlermeldungen über ungültige Dateinamen kommen oft von Sonderzeichen in Namen aus anderen
   Systemen. Nicht automatisch löschen, mit Bedacht umbenennen.

## 3.5  Nach Stromausfall oder Neustart ist vieles tot

1. 5 Minuten warten: Docker und Platten brauchen Zeit.
2. Schnellcheck (Kapitel 2). Achte auf Platten in `df` und auf „Exited“ oder „Restarting“.
3. Fehlende Platte einhängen (3.3) und betroffene Container neu starten.
4. Container-Gruppen starten: in jedem Projektordner `docker compose up -d`.
5. Test mit `curl --resolve`.

Eine unterbrechungsfreie Stromversorgung (USV) verhindert diese Fälle. Plötzliche Stromausfälle
können USB-Platten beschädigen.

## 3.6  Platte fast voll oder Server sehr langsam

1. `df -h` und `df -i /`: Welche Platte ist über 95 %?
2. Größte Ordner: `du -xh --max-depth=1 <ordner> | sort -h | tail -8`.
3. `docker system df` ansehen. **Nicht** mit `prune` aufräumen (siehe Kapitel 5).
4. Langsam, aber Platz ok: `free -h`, `ps aux --sort=-%mem | head -6`, `docker stats --no-stream`.
   Läuft gerade eine Sicherung oder ein Index-Lauf? Das ist normal und kann lange dauern.
5. Platz schaffen: **verschieben statt löschen**, danach prüfen, danach erst entscheiden.
