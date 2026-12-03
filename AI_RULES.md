# AI-Rules – Dateimanager

Gilt für jede Änderung an dieser App (gleiche Grundsätze wie bei der Fitness-App).

## Bedienung
- **Bild vor Text**: Jede Funktion hat ein Symbol. Kurze Beschriftungen (1–3 Wörter), Erklärtext nur wo nötig.
- **Große Ziele**: Knöpfe mindestens 48 dp, Hauptaktionen 64–72 dp. Kacheln statt langer Textlisten.
- **Eine Navigation**: Oben Reiter mit Symbol + Name. Alles ohne eigenen Reiter liegt unter „Mehr“ (Kachel-Raster).
  Unterseiten haben oben links immer „Zurück“ und gehen dorthin zurück, wo man herkam.
- **Ein Menü**: ⋮ enthält zuerst die Aktionen der Seite, dann immer gleich: Papierkorb · Einstellungen · Aktualisieren.
- **Gleiche Gesten überall**: ← nach links = weg (Papierkorb), → nach rechts = positiv (Favorit / Behalten),
  ↑ nach oben = später. Jede Geste hat zusätzlich einen sichtbaren Knopf.
- **Schutz vor Fehlbedienung**: Wischen braucht einen deutlichen Weg (≥ 30–75 %), ist beim Scrollen gesperrt.
  Löschen geht immer erst in den Papierkorb, mit „Rückgängig“.
- **Alles abschaltbar**: Jede Komfortfunktion hat einen Schalter unter „Einstellungen“ (an einem Ort, nicht verstreut).
- **Gleiche Farben**: Rot = löschen, Grün = behalten, Gelb/Orange = später/Duplikat, Blau = gesperrt.

## Technik
- Kotlin + Jetpack Compose, eine Activity, Zustand im `FmViewModel`.
- Neue Funktionen in eigene Dateien (z. B. `Sorter.kt` = Logik, `SortUi.kt` = Oberfläche).
- Lange Arbeiten (Scans, Analysen) im Hintergrund mit Fortschritt und Abbrechen; Ergebnisse zwischenspeichern.
- Gesperrte Dateien und Favoriten werden nie zum Löschen vorgeschlagen.
- Versionsnummer klein unten in „Mehr“ und „Einstellungen“; Build und Version über GitHub Actions.
- Bei Änderungen nur die geänderten Dateien liefern (ZIP mit richtigen Ordnerpfaden).
