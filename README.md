# Flink – schlanker Browser mit Firefox-Engine

Flink sieht aus wie Firefox (dunkles Design, Adressleiste, Tab-Zähler, Drei-Punkte-Menü)
und nutzt **GeckoView**, die echte Engine von Firefox. Deshalb laufen echte
Firefox-Add-ons (.xpi), z. B. **uBlock Origin**.

## Bauen (Android Studio)

1. ZIP entpacken, in Android Studio **File → Open** → Ordner `Flink` wählen.
2. Gradle-Sync abwarten. Beim ersten Mal lädt er GeckoView herunter (rund 60 MB).
   Falls Android Studio ein Upgrade von AGP/Gradle anbietet, kannst du das annehmen.
3. Handy per USB (Entwickleroptionen → USB-Debugging) → **Run ▶**.
4. Für die schnelle Variante: **Build → Generate App Bundles or APKs → Build APK(s)**
   mit Build-Variante `release` (links unten „Build Variants“). Die ist mit R8 verkleinert
   und läuft spürbar flotter als `debug`.

## Add-ons

- **Menü ⋮ → Add-ons verwalten**
  - „uBlock Origin installieren“: ein Tipp
  - „Add-ons durchsuchen“: öffnet addons.mozilla.org, dort einfach „Zu Firefox hinzufügen“
  - „Per Name oder Link“: z. B. `darkreader`, `privacy-badger17`, oder den ganzen Link
  - „Aus .xpi-Datei“: eine heruntergeladene .xpi wählen
- Add-on-Knöpfe (z. B. das uBlock-Popup) stehen im **⋮-Menü** mit 🧩.
- Hinweis: Wie bei Firefox selbst gehen nur **signierte** Add-ons (alles von addons.mozilla.org).

## Was spart Akku?

- Hintergrund-Tabs werden schlafen gelegt (`setActive(false)`), Videos dort pausiert.
- Wiederhergestellte Tabs laden erst, wenn du sie antippst.
- Strenger Tracking-Schutz + uBlock Origin = viel weniger Werbung und Skripte.
- Nur 64-Bit-ARM-Code in der APK, dunkles Design (spart Strom bei OLED).
- Keine Telemetrie, kein Sync, keine Hintergrund-Dienste.

## Anpassen

- Suchmaschine: `SEARCH` oben in `MainActivity.kt`
- Startseite: `app/src/main/assets/start.html`
- Adressleiste unten: im ⋮-Menü umschaltbar
- Feintuning: `about:config` im ⋮-Menü

## Dateien

| Datei | Inhalt |
|---|---|
| `MainActivity.kt` | Browserfenster, Tabs, Menü, Downloads |
| `Addons.kt` | Add-on-Installation und -Rückfragen |
| `AddonsActivity.kt` | Add-on-Verwaltung |
| `Prompts.kt` | alert/confirm, Auswahllisten, Datei-Upload, Datum |
| `Gecko.kt` | Engine-Einstellungen |

## Updates vom Handy (einmalig einrichten, ca. 10 Minuten)

GitHub baut Flink automatisch in der Cloud: bei jeder Code-Änderung und jeden Montag,
wenn es eine neue Firefox-Engine gibt. Flink fragt täglich nach und installiert Updates per Tipp.

1. **Projekt zu GitHub hochladen:** In Android Studio Menü **Git → GitHub → Share Project on GitHub**
   (vorher ggf. bei GitHub kostenlos registrieren). Name `flink`, Haken bei *Private* **weglassen**
   – sonst kann Flink die Updates nicht ohne Passwort laden. Der Code enthält keine Geheimnisse.
2. **Schlüssel hinterlegen**, damit die Cloud-Version über deine installierte App passt.
   In Windows **PowerShell**:
   ```
   [Convert]::ToBase64String([IO.File]::ReadAllBytes("$env:USERPROFILE\.android\debug.keystore")) | Set-Clipboard
   ```
   Dann bei GitHub im Projekt: **Settings → Secrets and variables → Actions → New repository secret**,
   Name `KEYSTORE_BASE64`, Inhalt einfügen (Strg+V), speichern.
3. Bei GitHub: **Actions → Flink bauen → Run workflow**. Nach ca. 10 Minuten gibt es unter *Releases* die erste APK.
4. Am Handy in Flink: **⋮ → Nach Updates suchen** → GitHub-Name/flink eingeben (z. B. `sash123/flink`).
   Beim ersten Mal fragt Android nach der Erlaubnis „Apps installieren“ – erlauben.

Hinweis: Eine am PC gebaute Version hat immer die Nummer 1.1. Ist auf dem Handy schon eine neuere
GitHub-Version, lässt Android sie nicht drüber installieren – dann einfach den Code zu GitHub pushen.

## Add-on-Updates

Flink prüft einmal pro Woche selbst. Von Hand: **⋮ → Add-ons verwalten → Add-ons auf Updates prüfen**.
