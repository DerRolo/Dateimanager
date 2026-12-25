# Dateimanager (werbefrei)

Android-Dateimanager mit Reitern (Dateien, Kürzlich, Dokumente, Musik, Bilder, Videos),
Sortierung, Suche, Mehrfachauswahl, Teilen, Löschen, Umbenennen, Kopieren, Verschieben,
interner Speicher + SD-Karte.

## APK über GitHub bauen
1. Neues GitHub-Repository anlegen und den Inhalt dieses Ordners hochladen
   (auch den versteckten Ordner `.github` und die Datei `debug.keystore`).
2. Unter **Actions** startet der Bau automatisch (ca. 3–5 Min.).
3. Fertige APK: Reiter **Releases → „Dateimanager (neueste Version)“ → Dateimanager.apk**
   (oder unter Actions → Lauf → Artifacts).
4. APK auf dem Handy öffnen, „Installation aus unbekannten Quellen“ erlauben, installieren.
5. Beim ersten Start „Zugriff auf alle Dateien“ erlauben.

Updates: Code ändern, hochladen, neue APK laden und drüberinstallieren (gleiche Signatur).

## Ausmisten (Bilder durchwischen)
Reiter **Ausmisten**: Bilder einzeln als Karte.
- ← **Weg** (Papierkorb, mit Rückgängig) · → **Behalten** · ↑ **Später** · Tippen = groß ansehen
- **Vorschläge**: fast schwarze/leere Bilder, doppelte und ähnliche (das beste bleibt, wird oben rechts gezeigt),
  alte Screenshots, evtl. unscharfe. Bei einem Grund: „Alle prüfen & löschen“ mit Vorschau.
- **Quelle**: WhatsApp empfangen / gesendet, andere Messenger, Kamera, Screenshots, Downloads.
  (WhatsApp legt Bilder nicht nach Chats getrennt ab – eine Zuordnung pro Chat ist darum nicht möglich.)
- Favoriten und gesperrte Dateien gelten automatisch als „behalten“.
- Erster Start über **„Ausmisten starten“**: alle Bilder werden einmal geprüft (App gesperrt, mit Restzeit, pausierbar).
  Danach nur noch neue Bilder – die aber mit allen alten verglichen werden.
- **Vollbild** (Symbol links oben): blendet Kopfzeile, Reiter und Systemleisten aus. Zurück-Taste beendet das Vollbild.

## Apps verwalten
**Speicher → Installierte Apps** (oder **Mehr → Apps**): alle installierten Apps mit App-, Daten- und Cache-Größe,
sortierbar nach Größe, Cache, Daten, „lange nicht benutzt“ und Name.
- Antippen: App öffnen, deinstallieren oder zur Android-App-Info (Beenden erzwingen, Cache leeren, Daten löschen).
  Diese drei Aktionen erlaubt Android anderen Apps nicht direkt.
- **Caches aller Apps leeren** (ab Android 11): leert die externen App-Caches in einem Schritt.
- Für die Größen braucht die App „Zugriff auf Nutzungsdaten“.

## Schnelles Laden
Listen (Kürzlich, Bilder, Musik, Ordner, Ausmisten …) werden zwischengespeichert: beim Öffnen sofort sichtbar,
die aktuelle Liste lädt still im Hintergrund nach.
- Einstellungen → „Beim Öffnen der App“ → **Ausmisten**, wenn die App direkt damit starten soll.

Regeln für Weiterentwicklung: siehe `AI_RULES.md`.

## Updates in der App
Einstellungen → **Update** (darunter die installierte Version). Tippen = jetzt suchen.
- Neue Version gefunden → Pop-up mit Änderungen: **Installieren** / Später / Überspringen.
- **Alle Versionen & Änderungen**: Liste aller Releases, die neueste ist markiert und vorgeschlagen.
- Beim Start wird automatisch gesucht (höchstens alle 6 Stunden, abschaltbar).
- Quelle sind die GitHub-Releases, die der Build-Workflow bei jedem Push anlegt (Repo muss öffentlich sein).
- Beim ersten Mal fragt Android, ob die App Updates installieren darf („Aus dieser Quelle zulassen“).

## Kopfzeile: Version & Glocke
- **V.xx** oben rechts = installierte Version. Antippen = sofort nach Updates suchen (Pop-up mit neuer Version oder „Du hast die neueste Version“).
- **Glocke**: zeigt alle laufenden Hintergrundprozesse mit Fortschritt; roter blinkender Punkt = es läuft etwas.
- **Hänger-Protokoll** (in der Glocke): hängt die Oberfläche länger als 2,5 s, wird festgehalten, woran sie gerade arbeitet. Über „Teilen“ verschicken – damit lässt sich die Ursache genau finden.
