# Scan-Portal – Übergabe

Stand 21.12.2026 · Version **1.45** (versionCode 46) · Commit `bc6c01d` auf `scan-portal`

## Was die App ist
Android-App für das Zebra TC22, komplett offline, `de.scanportal.app`. Drei Bereiche:

| Bereich | Zweck | Paket |
|---|---|---|
| Scannen | Listen per Scanner füllen, prüfen, als CSV oder Packliste (PDF) ausgeben | `de/scanliste/app` |
| Inventur | Jahresinventur je Kunde: Bestand importieren, zählen, Dokumente erstellen | `de/inventur/app` |
| Lager | Palette scannen, Lagerplatz eingeben, fertige Mail an Gmail übergeben | `de/lager/app` |
| Gemeinsam | Startseite, DataWedge, Datensicherung, Sperrmodus, sicheres Speichern | `de/scanportal/app` |

Kotlin mit Android Views, minSdk 26, targetSdk 34, compileSdk 35, Java 17, Gradle 8.9. Einzige Zusatzbibliothek neben AndroidX/Material: ZXing (QR-Codes).

## Entscheidungen des Nutzers (nicht ohne Rückfrage ändern)
**Inventur**
- Artikel als Kacheln mit Suche; auf der Kachel steht nur die Bezeichnung, alles Weitere im Artikel-Bildschirm.
- Farben: grün = stimmt, rot = Differenz, gelb = geschätzt.
- Gezählt wird nur bei geöffnetem Artikel. Ein Scan ohne geöffneten Artikel zählt nichts und zeigt nur einen Hinweis.
- Filter liegt im ⋮-Menü (an/aus), nicht neben der Suche.
- Die Funktion heißt „Bestand stimmt“, nicht „Ist = Soll“.
- Das Anschreiben ist samt Masken entfernt. Ersatz ist die „Bestandsaufstellung“: nur Artikelnummer, Bezeichnung und gezählter Bestand.
- Technik-Bestand gehört nicht in Dokumente für den Kunden.
- Manche Kunden haben weit mehr als 45 Artikel: Listen und PDFs müssen mehrseitig funktionieren.

**Scannen**
- Keine Duplikate innerhalb einer Liste, ohne Ausnahme und ohne Abschalter.
- Steht ein Wert in einer *anderen* Liste, wird er übernommen, aber orange gewarnt.
- Multidata-QR-Code ist nur beim Anlegen einer Liste wählbar.

**Vorgehen**
- Gebaut wird über GitHub Actions, nicht mit Android Studio; der Nutzer installiert die fertige APK.

## Technische Regeln
- **Offline bleibt offline.** Keine Netz-, Konto- oder Funk-Berechtigung, `allowBackup=false`. Der Build bricht sonst ab.
- **Sofort speichern, alles oder nichts.** Über `SafeFile` schreiben; scheitert das Speichern, die Änderung im Speicher zurücknehmen.
- **Alte Daten müssen lesbar bleiben.** Neue JSON-Schlüssel brauchen einen Vorgabewert. `genexis` ist der interne Name für Multidata und bleibt.
- **Neue Datendateien** auch in `Backup.kt` aufnehmen; es akzeptiert nur bekannte Dateinamen.
- **Signaturschlüssel nie wechseln** (`scanportal/app/scanportal.keystore`): Sonst ginge ein Update nur nach Deinstallation, und die löscht alle Daten.
- Zähl- und Listenlogik (`CountSession`, `ScanList`) ohne Oberfläche halten, damit sie per Unit-Test prüfbar bleibt.

## Bauen, testen, ausliefern
Ein Push auf `scan-portal` mit Änderungen unter `scanportal/` startet:

| Workflow | Aufgabe |
|---|---|
| `scanportal.yml` | Unit-Tests, Release-APK, Offline-Prüfung; ersetzt das Release `scanportal-neueste-version` |
| `scanportal-test.yml` | Durchlauf im Emulator (API 29 und 30) mit Screenshots |
| `scanportal-lint.yml` | Lint-Bericht |

Achtung: Das Release wird ersetzt, sobald `scanportal.yml` erfolgreich ist, auch wenn der Emulator-Test noch läuft oder scheitert. Vor dem Installieren alle drei Läufe ansehen.

Lokal (Android-SDK nötig, kein `gradlew` im Repository): `cd scanportal && gradle testDebugUnitTest`

Zweige `scanportal-screenshots-*`, `scanportal-pruefbericht` und `scanportal-lint` sind Ausgaben der Workflows; nicht bearbeiten.

## Stand der Prüfungen
- 106 Unit-Tests; alle drei Workflows für `bc6c01d` erfolgreich.
- Die Emulator-Tests zu 1.42 und 1.44 scheiterten nach 30 Minuten, jeweils nur API 30. Ursache war zu wenig freier Platz auf dem Runner: Der Emulator brach sofort ab („Not enough space to create userdata partition“), und der Schritt wartete bis zum Zeitlimit. Seit dem 21.12.2026 gibt `scanportal-test.yml` vor dem Start Platz frei und bricht mit klarer Meldung ab, wenn trotzdem weniger als 9 GB frei sind.
- Keine TODO- oder FIXME-Vermerke im Code.

## Offen
1. **Signaturschlüssel ist öffentlich.** Keystore und Passwort liegen in diesem öffentlichen Repository. Damit kann jeder eine APK signieren, die das TC22 als Update annimmt. Einfachster Schritt: Repository auf privat stellen (Entscheidung des Nutzers). Bereits kopierte Schlüssel macht das nicht ungültig.
2. **`main` ist veraltet** und der Standardzweig: Neue Klone landen bei der alten App. Möglich wäre, `scan-portal` zum Standardzweig zu machen.

Weitere Funktionswünsche sind nicht festgehalten.

## Quellen
- Anwender-Anleitung: https://claude.ai/code/artifact/3deca317-5e1a-417a-90bd-7f65ad4dcb64
- Technisches Handbuch: `scanportal/docs/handbuch.html`, veröffentlicht: https://claude.ai/artifact/7vWsr6UHqh1YgWBs23PQm6
- Verwandt, aber eigenständig: DHL Tool (Repository `DHLTool`)
