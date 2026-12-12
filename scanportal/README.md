# Scan-Portal – Listen scannen und Inventur in einer App für das Zebra TC22

Beim Öffnen zeigt die App drei Kacheln:
- **Scannen** – Listen mit dem Scanner füllen (ohne Duplikate), als CSV exportieren; mit **Multidata-QR-Code** für QR-Codes mit mehreren Werten je Zeile (z. B. Genexis: Seriennummer/PON-SN) **Bereich von–bis** für fortlaufende Seriennummern und **Prüfmodus** zum Abhaken einer Liste per Scan.
- **Inventur** – Jahresinventur je Kunde: Systembestand importieren, zählen, Bestandsaufstellung und Zählliste als PDF, Ergebnis als CSV.
- **Lager** – Palette per QR-Code scannen, Lagerplatz eintippen und die fertige Mail an die eingestellte Adresse an die Gmail-App übergeben.

Die App läuft komplett offline (keine Internet-Berechtigung, keine Cloud-Sicherung). Die ausführliche
Bedienungsanleitung für Anwender liegt als separates Dokument „Scan-Portal – Dokumentation“ vor.

## Installieren und aktualisieren
1. Auf GitHub unter **Releases → „Scan-Portal – neueste Version“** die Datei `Scan-Portal.apk` laden.
2. Auf dem TC22 antippen und installieren bzw. aktualisieren.

Jede Version ist mit demselben Schlüssel (`app/scanportal.keystore`) signiert. Neue Versionen lassen sich
über die alte installieren, alle Daten bleiben erhalten. **Nie vorher deinstallieren** – das löscht alle Daten.

## Scannen (Listen)
- Spalten frei wählbar; bei mehreren Spalten füllt jeder Scan die Zeile von links nach rechts.
- Doppelte Werte werden abgewiesen (Fehlerton, Sprung zur Zeile).
- Steht ein Wert schon in einer **anderen** Liste, wird er übernommen, aber orange gewarnt
  („steht auch in Liste ‚Palette 3‘ (Zeile 12, 14.10.)“).
- **Neue Liste:** Name, Spaltenanzahl (1–10), Spaltennamen (Vorgabe „Spalte 1 … n“, änderbar), optional
  eine Formatierung je Spalte („beginnt mit“, Länge – leer = Werte so übernehmen), Zeitstempel, Multidata-QR-Code.
  Die Dublettenprüfung gilt immer.
- **Multidata-QR-Code** (nur beim Anlegen wählbar): Ein QR-Code mit mehreren Werten füllt ganze Zeilen,
  je so viele Werte wie Spalten (z. B. Genexis: 2 Spalten Seriennummer/PON-SN). Alles oder nichts, wenn die
  Anzahl nicht durch die Spaltenzahl teilbar ist, eine Zeile halb wäre oder ein Wert schon in einer anderen Zeile
  steht; bereits erfasste Zeilen werden übersprungen. Bei 2+ Spalten werden einzelne Barcodes abgelehnt.
  „Rückgängig“ nimmt immer ganze Zeilen zurück.
- **Bereich von–bis** (Häkchen in jeder Liste ohne Multidata, auch ⋮ → „Bereich von–bis“): erste und letzte Seriennummer scannen, alle Nummern
  dazwischen werden aufsteigend eingetragen (Ziffern am Ende, führende Nullen bleiben, z. B. …001 bis …115).
  Vorhandene Nummern werden übersprungen, höchstens 5000 je Bereich; „Rückgängig“ nimmt den ganzen Bereich zurück.
- **Prüfmodus** (Häkchen in jeder Liste): Scans werden nicht eingetragen, sondern mit der Liste verglichen –
  Einzelwerte und Multidata-QR-Codes. Geprüfte Zeilen werden grün, Fortschritt „Geprüft: x von y Zeilen“;
  ⋮ → „Prüfung: fehlende anzeigen“ (auch als CSV) und „Prüfung zurücksetzen“. Der Prüfstand wird gespeichert.
- **Packliste (PDF)** (⋮ in der Liste): A4-Blatt zum Beilegen zur Palette mit Bezeichnung, Kunde, Datum,
  Anzahl, Bemerkung, allen Werten, Seitenzahlen und Unterschriftslinien „Gepackt von / Geprüft von“,
  dazu eine Seite mit QR-Codes zum Einlesen beim Empfänger. Der Kunde lässt sich aus Vorschlägen wählen
  (zuletzt benutzte und Kunden aus den Inventuren).
- **Wareneingang:** den QR-Code einer Packliste in einer Liste scannen → die Geräte werden zur Soll-Liste.
  Geräte der Soll-Liste lösen keine „steht auch in Liste …“-Warnung aus.
- **Vorlagen** (⋮ → „Als Vorlage speichern …“, dann + in der Übersicht) und **Nächste Palette**
  (wird bei erreichter Zielmenge angeboten, Name zählt hoch: „Palette 4“ → „Palette 5“).
- **Liste abschließen** (⋮ oder lange drücken in der Übersicht): nimmt keine Scans mehr an.
- Übersicht ⋮: **Sammelexport** (mehrere Listen als eine CSV oder Sammel-Packliste) und **Tagesbericht** (PDF/CSV).
- CSV: Semikolon, UTF-8 mit BOM, öffnet direkt in deutschem Excel; Schutz vor Formel-Einschleusung.

## Inventur
1. **Neue Inventur**: Kopfdaten und Systembestand (Excel/CSV, Spalten Artikelnummer, Artikel, Bestand,
   Bestand in Technik – Reihenfolge egal; gleiche Artikelnummern werden addiert).
2. **Zählen**: Kacheln (weiß = offen, grün = stimmt, rot = Differenz, gelb = geschätzt), Fortschrittsbalken und
   Stand je Zählbereich; Suche, Filterleiste
   über ⋮. Kachel antippen → Artikel-Bildschirm: Bereich wählen, scannen (nur bei geöffnetem Artikel),
   Menge eingeben, feste Menge je Scan, Werkzeuge (Bestand stimmt, Mengen korrigieren, geschätzt,
   Bemerkung, Soll-Menge ändern, umbenennen, löschen). Ein von Hand geändertes Soll wird mit dem Wert
   laut Import als Bemerkung in Zählliste, CSV und Ergebnis vermerkt. Unbekannte Barcodes werden je Kunde zugeordnet.
3. **Ergebnis & Dokumente**: Bestandsaufstellung (PDF: Artikelnummer, Bezeichnung, Bestand), Zählliste (PDF, A4 hoch), Ergebnis (CSV);
   optional auch Artikel mit Bestand 0. Teilen oder auf dem Gerät speichern, dann abschließen.

## Lager
1. QR-Code der Palette scannen (Packlisten-QR: Bezeichnung und alle Geräte kommen in die Mail; sonst der Inhalt des Codes).
2. Lagerplatz von Hand eingeben (Vorschläge aus den zuletzt benutzten Plätzen), Enter oder „Per Gmail senden“.
3. Gmail öffnet sich mit Empfänger, Betreff „Einlagerung: … → Platz …“ und Text – dort auf **Senden** tippen.
   Die App selbst hat keinen Internetzugriff; Android erlaubt kein Senden ohne Antippen.
- Empfänger-Adresse: Lager ⋮ → „Empfänger-Adresse …“ (im Sperrmodus mit PIN), wird beim ersten Senden abgefragt.
- Verlauf der letzten Einlagerungen (antippen = erneut senden), ⋮ → als CSV teilen oder leeren; steckt in der Datensicherung.

## Sperrmodus
Startseite ⋮ → „Sperrmodus …“: PIN festlegen, die App wird angeheftet (Android fragt einmal, „Verstanden“).
Dann sind andere Apps gesperrt; Ausschalten, Inventur-Einstellungen und Datensicherung einspielen brauchen
die PIN (nach 5 Fehlversuchen Wartezeit). Teilen funktioniert weiter. Empfehlung: in Android unter Sicherheit → „App anpinnen“ die Option
„Vor dem Loslösen nach PIN fragen“ einschalten. Gilt je Gerät, nicht Teil der Datensicherung.

## Scanner (DataWedge)
Die App legt beim Start das Profil **„ScanPortal“** an (Intent-Ausgabe `de.scanportal.app.SCAN`,
Tastatur-Ausgabe und DataWedge-Piepton aus).

## Bauen und Testen
GitHub Actions baut bei jedem Push auf `scan-portal`:
- `.github/workflows/scanportal.yml` – Unit-Tests, Release-APK, Offline-Prüfung, Release `scanportal-neueste-version`
- `.github/workflows/scanportal-test.yml` – Durchlauf im Android-Emulator (API 29 und 30) mit Screenshots
  (Zweige `scanportal-screenshots-api29/-api30`)

## Aufbau
| Ordner | Inhalt |
|---|---|
| `de/scanportal/app` | Startbildschirm, Scanner-Einrichtung, gemeinsame Bausteine (sicheres Speichern, Töne, CSV, Teilen), Datensicherung |
| `de/scanliste/app` | Scannen: Listen, Multidata-QR-Code, Warnung über andere Listen (`OtherLists`), Packliste mit QR-Codes (`PackList`, `PackCode`), Vorlagen (`Templates`), Sammelexport und Tagesbericht (`ListReports`, `OverviewTools`), CSV |
| `de/inventur/app` | Inventur: Import, Zähl-Logik (`CountSession`), Zähl-Ansicht (`OverviewScreen`, `ArticleScreen`, `ArticleSheets`), PDF-Dokumente, CSV |
