# 2  Befehle zum Lesen (verändern nichts)

Führe sie einmal aus, **solange alles in Ordnung ist**, und speichere die Ausgabe. Dann
kennst du im Ernstfall die normale Ausgabe.

## 2.1  Schnellcheck in einer Minute

```
uptime
last -x shutdown reboot | head -5
df -h
free -h
systemctl --failed --no-pager
docker ps -a --format 'table {{.Names}}\t{{.Status}}'
```

| Befehl | Wie du die Ausgabe liest |
|---|---|
| `uptime` | „up 5 min“ = gerade neu gestartet (Stromausfall?). Last deutlich über der Zahl der Kerne = überlastet. |
| `last -x shutdown reboot` | Passt der Zeitpunkt zum Problem? Dann war es ein Neustart. |
| `df -h` | Use% über 95 % = fast voll. Fehlt eine erwartete Platte, ist sie nicht eingehängt. |
| `free -h` | Spalte „available“ fast 0 und Swap voll = zu wenig Arbeitsspeicher. |
| `systemctl --failed` | „0 loaded units listed“ = alles in Ordnung. |
| `docker ps -a` | „Up“ = läuft, „Exited“ = beendet, „Restarting“ = stürzt immer wieder ab. |

### Antwortet die Website auf dem Server selbst?

```
curl -sk -o /dev/null -w '%{http_code}\n' \
  --resolve <deine-domain>:443:127.0.0.1 https://<deine-domain>/
```

`--resolve` lenkt die Anfrage auf den Server selbst um, ohne Router und DNS.
`200`, `301`, `302` oder `303` = die Kette Webserver → Dienst funktioniert.
`000` = keine Verbindung (Webserver läuft nicht). `502`, `503`, `504` = der Webserver läuft,
der Dienst dahinter nicht.

**Entscheidung:** Antwortet der Test, aber das Handy sieht die Seite nicht, liegt das Problem
**außerhalb** des Servers (Router, DNS, Internet).

## 2.2  Platten und Einhängen

```
lsblk -o NAME,SIZE,FSTYPE,LABEL,MOUNTPOINT
findmnt <einhängepunkt>
dmesg -T | grep -iE 'error|fail|I/O|usb|unmount' | tail -30
ls /dev/disk/by-uuid/
```

- `lsblk`: Eine Platte ohne MOUNTPOINT ist erkannt, aber nicht eingehängt. Fehlt sie ganz:
  Kabel, Strom, anderer USB-Port, Defekt.
- `findmnt <pfad>`: Keine Ausgabe = nicht eingehängt.
- `dmesg`: Zeilen mit „I/O error“, „reset“, „dirty“ nennen Zeit und Gerät der Störung.
- Der Kernel-Puffer wird beim Neustart gelöscht. Den vorigen Start zeigt
  `journalctl -k -b -1 --no-pager | tail -50`, falls das Journal dauerhaft gespeichert wird.

**Empfehlung:** Binde Platten per **UUID** in `/etc/fstab` ein, nicht per Gerätename
(`/dev/sdb1`). Gerätenamen können sich beim Umstecken ändern, UUIDs nicht.

## 2.3  Container und Logs

```
docker ps -a --format 'table {{.Names}}\t{{.Status}}'
docker logs --tail 40 <container> 2>&1
```

`--tail 40` zeigt die letzten 40 Zeilen. Die Ursache eines Absturzes steht meist ganz am Ende.
`2>&1` zeigt auch Fehlerausgaben.

| Meldung (sinngemäß) | Bedeutet meist | Weiter |
|---|---|---|
| permission denied | Kein Zugriffsrecht auf Datei oder Ordner | Platte nur lesend eingehängt? Besitzer? |
| no such file or directory | Pfad fehlt, oft weil eine Platte fehlt | `findmnt` |
| no space left on device | Platte oder Speicher voll | `df -h` und `df -i` |
| connection refused | Zieldienst läuft nicht oder falscher Port | `docker ps -a` |
| address already in use | Port schon belegt | `ss -tlnp` |
| OOM / out of memory / killed | Arbeitsspeicher reicht nicht | `free -h`, `docker stats --no-stream` |

**Achtung beim Weitergeben von Logs:** Manche Programme schreiben Zugangs-Token in ihre Logs.
Prüfe Logs vor dem Veröffentlichen und ersetze geheime Werte durch `XXX`.

## 2.4  Netz und Webserver

```
ss -tlnp | grep -E ':(80|443|22)\b'
getent hosts <deine-domain>
curl -s -4 ifconfig.me ; echo
```

- `ss -tlnp`: Wer lauscht auf Port 80, 443 und 22? Fehlt 443, läuft der Webserver nicht.
- `getent hosts` zeigt die IP, auf die der Name zeigt. `curl … ifconfig.me` zeigt deine
  echte öffentliche IP. **Sind beide verschieden, ist dein Dynamic-DNS-Eintrag veraltet.**
- Von außen testen: Handy auf **mobile Daten** (WLAN aus). Geht es nur im WLAN nicht,
  liegt es am Router oder DNS.

## 2.5  Speicher, Last, Uhrzeit

```
df -h
df -i /
docker system df
du -xh --max-depth=1 /opt | sort -h | tail -8
ps aux --sort=-%mem | head -6
docker stats --no-stream
timedatectl
```

- `df -i`: Anzahl möglicher Dateien („Inodes“). Eine Platte mit viel Platz kann „voll“ sein,
  wenn die Inodes aufgebraucht sind.
- `docker system df` nur **ansehen, nicht aufräumen** (siehe Kapitel 5).
- `timedatectl`: „System clock synchronized: yes“ sollte stehen. Eine falsche Uhr bricht
  Zertifikate und Anmeldungen.
