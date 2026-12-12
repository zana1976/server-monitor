# 5  Was man nie tun sollte

| Nie | Warum | Stattdessen |
|---|---|---|
| `rm -rf` auf Verdacht, vor allem mit Variablen oder `/*` | Ein Tippfehler löscht Fotos oder das System. | In einen Ordner `_zu_loeschen` verschieben, Wochen warten, dann entscheiden. |
| `docker system prune`, `docker volume prune`, `docker compose down -v` | Entfernt Daten-Volumes. Datenbanken können verloren gehen. | `docker system df` ansehen, nur gezielt entfernen, was du genau kennst. |
| `chmod -R 777`, `chown -R` auf große Bäume | Macht Dateien für alle offen oder ändert Besitzer falsch. | Nur die eine Datei oder den einen Ordner ändern, den die Fehlermeldung nennt. |
| `fsck`, `ntfsfix`, `mkfs`, `dd` auf eine Platte mit Daten | Reparieren und Formatieren verändert Daten endgültig. `fsck` auf eingehängter Platte ist gefährlich. | Erst lesen (`dmesg`). Daten zuerst kopieren. Hilfe holen. |
| Server mitten im Schreiben hart ausschalten | Dateisysteme können beschädigt werden. | `shutdown -h now` oder `reboot`. Stecker nur im Notfall. |
| Platte abziehen, während Container sie nutzen | Das Dateisystem wird nicht sauber geschlossen. | Container stoppen, `umount`, dann abziehen. |
| Passwörter, Tokens, Schlüssel, `.env` weitergeben | Wer sie hat, hat Zugriff. | Vor dem Weitergeben Werte durch `XXX` ersetzen. |
| Befehle aus dem Internet kopieren, die du nicht verstehst | Gut gemeinte Anleitungen passen oft nicht zu deinem Aufbau. | Optionen nachschlagen (`man`, `--help`), erst an einer Kopie testen. |
| Mehrere Änderungen gleichzeitig | Du weißt nicht, was gewirkt hat. | Eine Änderung, prüfen, dann die nächste. |

## Hilfe holen

- **Lies die erste und die letzte Fehlerzeile.** Dazwischen sind oft nur Folgefehler.
- Wichtige Wörter: *permission* (Rechte), *refused* (abgelehnt), *timeout* (keine Antwort),
  *not found* (nicht gefunden), *no space* (voll), *corrupt* (beschädigt).
- Passt der **Zeitstempel** der Fehlerzeile zum Zeitpunkt des Problems? Alte Fehler sind oft harmlos.
- Die **offizielle Dokumentation** des Programms ist die zuverlässigste Quelle. Suche nach dem
  Programmnamen plus dem genauen Fehlertext in Anführungszeichen, ohne deine Pfade und Namen.
- Prüfe Datum und Version einer Anleitung. Alte Anleitungen passen oft nicht mehr.

**Im Forum schreiben:** Programm, Version, Betriebssystem, was du erwartest, was stattdessen
passiert, die genaue (bereinigte) Fehlermeldung, was du schon probiert hast.
**Nicht schreiben:** Passwörter, Tokens, Schlüssel, deine echte IP-Adresse und Domain (wenn nicht
nötig), Namen privater Ordner.

## Wenn nichts hilft

Zustand sichern, **nichts mehr ändern.** Notizen aufheben. Bei Verdacht auf einen Plattendefekt:
Platte nicht weiter beschreiben, sondern lesend kopieren lassen, bevor du etwas versuchst.
