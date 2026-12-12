# Heimserver-Anleitung: Fehler finden und sicher betreiben

Eine allgemeine Anleitung für alle, die einen eigenen Server zu Hause betreiben
(Linux, Docker, eigene Domain, externe Platten) und nicht jedes Mal jemanden
fragen können. Sie gehört zur App [Zana Server Monitor](../../README.md), ist aber
unabhängig davon nutzbar.

## Inhalt

1. [Grundregeln und die Methode](01-grundregeln-und-methode.md)
2. [Befehle zum Lesen (verändern nichts)](02-befehle-zum-lesen.md)
3. [Typische Störungen, Schritt für Schritt](03-typische-stoerungen.md)
4. [Sicherung: 3-2-1, Wiederherstellung testen, Wartungsplan](04-sicherung-und-wartung.md)
5. [Was man nie tun sollte](05-nie-tun.md)

## Wichtig vor dem Benutzen

- **Ohne Garantie.** Die Anleitung entstand mit Hilfe einer KI und wurde nicht auf jedem
  System getestet. Befehle und Ausgaben können bei dir abweichen (Version, Distribution).
- Bei jedem Befehl gilt: Verstehe ihn, bevor du ihn ausführst. Hänge `--help` an oder
  lies `man befehl`.
- Angenommen werden **Debian oder Ubuntu**, **Docker**, **systemd**. Bei anderen Systemen
  ändern sich Namen und Pfade.
- Befehle sind ohne `sudo` geschrieben. Bist du nicht als `root` angemeldet, setze `sudo`
  davor.
- Platzhalter stehen in `<spitzen Klammern>` und müssen vor dem Ausführen ersetzt werden.
- **Nie Passwörter, Schlüssel, Tokens oder `.env`-Dateien** in Foren, Chats oder Fehlerberichten
  weitergeben.

## Lizenz

MIT, siehe [LICENSE](../../LICENSE).
