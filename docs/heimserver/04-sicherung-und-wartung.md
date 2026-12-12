# 4  Sicherung und Wartung

## Die 3-2-1-Regel

Drei Kopien deiner Daten, auf **zwei verschiedenen** Arten von Speicher, **eine davon an einem
anderen Ort**.

Zwei Platten am selben Rechner sind **keine** Sicherung gegen Diebstahl, Brand, Wasser oder
Überspannung. Sie schützen nur vor dem Ausfall einer einzelnen Platte. Wer nur das hat, hat zwei
Kopien am selben Ort.

| Möglichkeit | Vorteil | Nachteil |
|---|---|---|
| Dritte externe Platte, regelmäßig aktualisiert, bei Familie oder Freunden aufbewahrt | Volle Kontrolle, keine laufenden Kosten | Nur so aktuell, wie du sie umsteckst. Sollte **verschlüsselt** sein. |
| Verschlüsseltes Online-Backup | Läuft automatisch, schützt auch bei Wohnungsbrand | Upload großer Datenmengen dauert. Kosten und Anbieter selbst prüfen. Schlüssel selbst sichern. |
| Nur die unersetzlichen Daten außer Haus (Familienfotos, wichtige Dokumente) | Klein, schnell | Du musst entscheiden, was unersetzlich ist. |

Bei Verschlüsselung gilt: **Verlierst du den Schlüssel, sind die Daten weg.** Bewahre ihn getrennt
auf, z. B. im Passwortmanager mit Notfallkopie.

## Eine Sicherung ist erst echt, wenn du sie zurückgespielt hast

Der Status „Sicherung ok“ sagt nur, dass ein Programm fertig wurde. Teste mindestens alle drei
Monate:

```
mkdir -p /root/restore-test
F=$(find <sicherungsordner> -type f -size -1M | head -1)
echo "Testdatei: $F"
cp -a "$F" /root/restore-test/
sha256sum "$F" "/root/restore-test/$(basename "$F")"
```

Erwartet: Ein Pfad wird genannt und beide Prüfsummen sind **identisch**. Das testet
**Lesbarkeit, nicht Vollständigkeit**. Aufräumen: `rm -r /root/restore-test` (löscht nur den
Testordner).

Für Datenbank-Dumps (komprimiert als `.sql.gz`):

```
F=$(find <dump-ordner> -name '*.sql.gz' | sort | tail -1)
ls -lh "$F"
gzip -t "$F" && echo "Archiv ok"
zcat "$F" | head -5
```

Spiele einen Dump **nicht** zum Test in die echte Datenbank zurück: Das überschreibt sie.

Einmal im Jahr lohnt sich der große Test: den Server aus der Sicherung auf einem zweiten Gerät
neu aufbauen.

## Wartungsplan

| Wann | Was |
|---|---|
| Jede Woche | Status ansehen (App oder Schnellcheck). Lief die Sicherung? |
| Jeden Monat | Updates (unten). Platten-Gesundheit. Freien Platz prüfen. |
| Alle 3 Monate | Wiederherstellungstest. Kopie außer Haus aktualisieren. |
| Jedes Jahr | Großer Neuaufbau-Test. Alle Zugänge durchgehen. Router-Einstellungen prüfen. |

## Monatliche Updates

Reihenfolge: **erst die Sicherung ansehen, dann ändern.** Läuft die Sicherung nicht, wird nicht
aktualisiert.

```
apt update
apt list --upgradable
apt upgrade
docker ps -a --format 'table {{.Names}}\t{{.Status}}'
```

- `apt list --upgradable` zeigt, was sich ändern würde. Nur lesen.
- Nach Kernel-Updates ist ein Neustart nötig. Danach Schnellcheck (Kapitel 2).
- **Docker-Images (Datenbanken, Cloud-Software, Foto-Software) nicht blind aktualisieren.**
  Manche Programme verlangen bei großen Versionssprüngen ein Vorgehen von Version zu Version
  oder führen Änderungen ein, die ein Update ohne Lesen der Versionshinweise gefährlich machen.
  Regel: Sicherung ansehen, Versionshinweise lesen, dann ein Programm nach dem anderen.

## Plattengesundheit (SMART)

```
apt install smartmontools
lsblk -o NAME,SIZE,MODEL,TRAN
for d in /dev/sd?; do
  echo "== $d"
  smartctl -n standby -H $d | grep -iE 'result|overall|standby|Unknown|not support'
done
```

- „PASSED“ = in Ordnung. „FAILED“ = Platte **sofort** nicht mehr beschreiben, Daten kopieren.
- SMART ist ein Frühwarnsystem, keine Garantie. Eine Platte kann bei „PASSED“ trotzdem ausfallen.
- Viele USB-Gehäuse reichen SMART nicht durch („Unknown USB bridge“). Manchmal hilft ein Zusatz
  wie `-d sat`. Wenn nicht, bleibt der Zustand unbekannt, ein Argument mehr für Kopien.
- Die Option `-n standby` verhindert, dass eine schlafende Platte geweckt wird.
- Für NVMe-Laufwerke: `smartctl -H /dev/nvme0`.

## Notfallzettel (ohne Passwörter)

Wenn du eine Woche nicht erreichbar bist, soll jemand wissen, **wo** alles liegt. Schreibe auf:
Router-Modell und wo sein Passwort liegt, wo der Server steht und wie man ihn ausschaltet, wo der
Passwortmanager und seine Notfallkopie liegen, wo die Zugänge zu Domain-Dienst und Code-Konto
liegen, wo die Kopie außer Haus ist und wer im Notfall helfen kann. Auf den Zettel kommen **Orte,
keine Passwörter**.
