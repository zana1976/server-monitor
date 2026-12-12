# 1  Grundregeln und die Methode

## Die sieben Grundregeln

1. **Erst lesen, dann ändern.** Die ersten zehn Minuten nur Befehle, die nichts verändern.
2. **Nur eine Änderung auf einmal.** Sonst weißt du nicht, was geholfen oder geschadet hat.
3. **Alles aufschreiben:** Uhrzeit, Befehl, Ergebnis.
4. **Nichts löschen.** Verschieben oder umbenennen statt löschen.
5. **Keine Befehle ausführen, die du nicht verstehst**, auch nicht aus dem Internet.
6. **Passwörter nie weitergeben**, auch nicht in kopierten Fehlermeldungen.
7. **Pause nach 30 Minuten ohne Fortschritt.** Müde Fehler sind teuer.

Die meisten Schäden entstehen nicht durch das ursprüngliche Problem, sondern durch hastige
Gegenmaßnahmen: ein falsch gelöschter Ordner, ein Befehl auf der falschen Platte, ein
harter Neustart mitten im Schreiben.

## Die Methode in sieben Schritten

| Schritt | Was du tust |
|---|---|
| 1 Beschreiben | Ein Satz: Was geht nicht, seit wann, was hat sich davor geändert? |
| 2 Eingrenzen | Welche Schicht ist betroffen (siehe unten)? |
| 3 Lesen | Nur lesende Befehle: Status, Logs, Listen. |
| 4 Vermuten | Genau **eine** Ursache, die zu allem passt. Aufschreiben. |
| 5 Eine Änderung | Die kleinste Handlung, die die Ursache beheben würde. |
| 6 Prüfen | Mit demselben Befehl wie in Schritt 3. |
| 7 Notieren | Ursache, Lösung, was man künftig tut. |

Hat es nicht geholfen: Änderung rückgängig machen und zurück zu Schritt 3 oder 4.

## Die Schichten: von unten nach oben prüfen

| Schicht | Beispiele für Symptome |
|---|---|
| 0 Strom, Hardware, Neustart | Server aus, unerwarteter Neustart |
| 1 Platten und Einhängen | Platte nicht eingehängt, Ordner leer, Platte voll |
| 2 Dienste und Container | Container beendet, Dienst „failed“ |
| 3 Netz, Router, DNS | Von außen nicht erreichbar, von innen schon |
| 4 Webserver, HTTPS | Seite lädt nicht, Zertifikatsfehler |
| 5 Anmeldung, Verwaltung | Login geht nicht, 403 |
| 6 Seite oder App | Fehlermeldung im Browser oder in der App |

**Warum von unten?** Fehlt eine Platte (Schicht 1), melden alle Programme darüber Probleme.
Wer oben sucht, jagt Symptome. Wer unten beginnt, findet die Ursache, und alle Symptome
verschwinden gemeinsam.
