# Zeitfluss

Lokale Android-Zeiterfassung in Kotlin mit Jetpack Compose und Material 3 Expressive. Kein Konto, keine Internetberechtigung, keine Telemetrie. Android 8.0 (API 26) oder neuer.

## Funktionen

- Start/Stopp mit dauerhaftem Startzeitpunkt in Room, auch nach Prozessende und Neustart.
- Tagesgesamtzeit und laufende Erfassung mit Sekundenanzeige; mehrere Intervalle täglich.
- Zeiten nachtragen, bearbeiten und nach Bestätigung löschen. Überschneidungen und zukünftige Zeiten werden abgewiesen. Pausen sind die Lücken zwischen Intervallen.
- Einträge nach Tagen und Monaten, Monatsstunden, Arbeitstage, Tagesdurchschnitt und antippbare Tagesbalken.
- CSV-Export über Androids Dateiauswahl, UTF-8 mit BOM und Semikolon. Über Mitternacht laufende Intervalle werden aufgeteilt, am Monatsrand abgeschnitten und mit Offset und Sekunden exportiert. Laufende Einträge sind als Momentaufnahme markiert.
- Zwei sorgfältig abgestimmte helle/dunkle Farbschemata, Systemmodus, optionale Dynamic Colors; Einstellung unter **Einstellungen → Systemfarben**; Hell/Dunkel folgt Android.
- Ein adaptives RemoteViews-Widget mit Systemfarben, Live-Chronometer und direktem Start/Stopp. Quadratisch mit Material-Scallop-Form, breit mit kompakter horizontaler Anordnung.
- Optionale tägliche Sicherung in eine einmal ausgewählte Datei, auch in Google Drive. Dazu manueller Export und Wiederherstellung.
- Laufende Zeit als stille Sperrbildschirm-Benachrichtigung mit System-Chronometer; Live Updates auf unterstützten Geräten.

## Bauen

Projekt in Android Studio öffnen oder mit JDK 17 und Android SDK 36:

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

Android Studio erzeugt `local.properties` mit dem SDK-Pfad. Die Debug-APK liegt anschließend unter `app/build/outputs/apk/debug/app-debug.apk`. Das Widget lässt sich nach der Installation über die Widget-Auswahl des Launchers hinzufügen.

## Aufbau und Zeitregeln

`TimeMath.kt` enthält die reine, getestete Intervallrechnung und den CSV-Export. Die Aufteilung verwendet Kalendertagesgrenzen in der aktuellen Gerätezeitzone; Zeitumstellungen ergeben korrekt 23 oder 25 Stunden. Gespeichert werden UTC-Zeitpunkte mit Millisekunden. Stunden werden nicht auf 24 begrenzt. Die Oberfläche zeigt Stunden und Minuten; Sekunden bleiben gespeichert.

`Data.kt` enthält Room, die Projekt-/Eintragstabellen, transaktionale Änderungen und die DataStore-Einstellung. Ein unsichtbares Standardprojekt ist für spätere Projektauswahl vorbereitet. Gleichzeitige Start-/Stopp-Anfragen werden in DB-Transaktionen verarbeitet, Widget-Aktionen sind idempotent. Berechnete Summen werden nicht gespeichert.

`MainActivity.kt` enthält ViewModel, Expressive-Oberfläche und Editor. Datumsformat im Editor: `JJJJ-MM-TT`, Uhrzeit: `HH:mm`. Nicht existierende Uhrzeiten beim Wechsel auf Sommerzeit werden abgewiesen. Bei doppelt vorkommenden Uhrzeiten bleibt beim Bearbeiten der ursprüngliche Offset erhalten, bei neuen Zeiten wird das erste Vorkommen gewählt. Unveränderte Uhrzeitfelder behalten die ursprünglich gespeicherten Sekunden bei.

`TimeWidget.kt` baut den Chronometer aus der aktuellen Tageszeit auf. Ab Android 12 werden die tatsächlichen vom Launcher angebotenen Widgetgrößen mit responsiven RemoteViews bedient; ältere Hosts verwenden die Größenoptionen. Der Chronometer nutzt Androids übliche verstrichene Zeit (MM:SS, ab einer Stunde H:MM:SS). Er benötigt keinen laufenden Timerdienst. Beim Neustart, Größenwechsel, Start/Stopp und bei Systemaktualisierungen werden alle Widgets aktualisiert. Ein ungenauer Mitternachtsalarm setzt die Tagesanzeige neu; Android kann diesen unter Doze verzögern. Die Anzeige kann deshalb kurzzeitig noch den Vortagesstand enthalten. Die gespeicherten Zeiten und Auswertungen bleiben korrekt. Auch eine manuelle Änderung der Systemuhr kann bis zur nächsten Aktualisierung eine Anzeigeabweichung verursachen. Es gibt keine automatische Beendigung und keine speziellen Alarmberechtigungen.

Die App läuft unbegrenzt bis zum Stopp. Bei Androids explizitem „Stopp erzwingen“ werden Systemzustellungen bis zum nächsten Öffnen ausgesetzt; der gespeicherte Start bleibt bestehen. App-Daten löschen oder Deinstallation entfernt die lokale Datenbank. Androids automatisches Cloud-Backup bleibt deaktiviert; die folgende Dateisicherung ist ausdrücklich optional. CSV ist ein Abrechnungsexport und kein wieder einspielbares Backup.

## Optionales Backup in Google Drive

1. Die Google-Drive-App installieren und dort das gewünschte Konto einrichten.
2. In Zeitfluss **Einstellungen → Backups** öffnen.
3. **Backup exportieren** antippen. Im Seitenmenü des Android-Dateidialogs **Google Drive**, Konto und Zielordner auswählen und speichern. Andere Speicherorte sind ebenfalls möglich.
4. Die Bestätigung bedeutet, dass die Datei an den ausgewählten Dateianbieter geschrieben wurde. Google Drive kann den Upload erst später abschließen; vor einem Gerätewechsel den Upload in Drive prüfen.
5. Zum Wiederherstellen **Backup öffnen** antippen, die JSON-Datei auswählen und die Vorschau prüfen. Erst **Wiederherstellen** ersetzt die vorhandenen Zeiten. Ein leerer Import wird ausdrücklich als solcher angezeigt. Vorher bei Bedarf die aktuellen Zeiten sichern.

Manuelle Exporte sind neue, datierte Dateien (`Zeitfluss-Backup-JJJJ-MM-TT_HHmmss.json`). Für tägliche Backups **Täglich sichern** einschalten und einmal die Zieldatei wählen. Diese Datei wird sofort und anschließend ungefähr alle 24 Stunden ersetzt. Die Anzeige enthält Dateiname, letzten erfolgreichen Schreibzeitpunkt und gegebenenfalls einen Fehler. **Jetzt sichern** aktualisiert dieselbe Datei; **Ändern** wählt eine neue. Ausschalten beendet den Auftrag und gibt den dauerhaften Schreibzugriff frei; bestehende Backup-Dateien werden behalten. Es gibt keine Synchronisierung oder direkten Zugriff der App auf das Google-Konto. Ohne Drive im System-Dateidialog kann ein lokaler oder anderer verfügbarer Anbieter verwendet werden. Die Integration verwendet Androids [Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files), nicht die Drive REST API; OAuth-Schlüssel, Backend und breite Speicher-/Internetberechtigungen werden nicht benötigt. Nur der Zugriff auf die gewählte Datei wird mit `takePersistableUriPermission` dauerhaft behalten. Unterstützt ein Anbieter das nicht, wird die tägliche Sicherung nicht aktiviert.

Das versionierte JSON-Format enthält sämtliche Projekte (auch unbenutzte), IDs, Start- und Endzeitpunkte in UTC-Millisekunden und den Sicherungszeitpunkt. Die Datei ist lesbarer Text und nicht separat verschlüsselt. Die lokale Farbwahl wird nicht exportiert. Die Originaldatei bleibt beim Import unverändert.

`Backup.kt` begrenzt Dateien beim Lesen auf 10 MiB und prüft Formatversion, Zeitpunkte, eindeutige IDs, Projektzuordnungen und überschneidungsfreie Intervalle vor jeder Wiederherstellung. Unlesbare, zu große, zukünftige oder inkompatible Backups verändern keine Daten. Ein laufender Timer auf dem Zielgerät muss zuerst gestoppt werden. Ein im Backup laufender Timer wird zum Sicherungszeitpunkt beendet; hat er dort noch keine Dauer, wird er ausgelassen. Er läuft nach dem Import nicht weiter.

`Data.kt` erzeugt konsistente Sicherungsschnappschüsse und ersetzt Projekte und Einträge in einer gemeinsamen Room-Transaktion. Wenn sich die lokalen Daten seit der Importvorschau verändert haben (z. B. durch das Widget), wird der Import abgebrochen und muss erneut geöffnet werden. Datenbankfehler rollen alle Importänderungen zurück. Nach erfolgreicher Wiederherstellung werden die Widgets aktualisiert.

`DailyBackup.kt` verwendet einen eindeutigen WorkManager-Auftrag mit 24-Stunden-Intervall. Android kann ihn bei Doze oder ausgeschaltetem Gerät verzögern. Der Auftrag übersteht Prozessende und Neustart; App-Start stellt bei Bedarf die Planung wieder her. Übertragungsfehler werden mit exponentiellem Backoff bis zu drei Mal wiederholt; der letzte erfolgreiche Zeitpunkt bleibt erhalten. Vor jedem Überschreiben wird eine vollständig validierte lokale Kopie mit `AtomicFile` unter `files/last-backup.json` gespeichert. Ein Cloud-Anbieter kann eine fehlgeschlagene Ersetzung trotzdem als unvollständige Datei behalten; die App zeigt den Fehler und versucht es erneut. Cloud-Uploads können nach dem erfolgreichen Schreiben asynchron weiterlaufen.

`BackupScreen.kt` enthält die Dateiauswahl, Fortschritt, Fehler-/Erfolgsmeldungen und Importbestätigung. Die Dateiübertragung läuft außerhalb des UI-Threads im ViewModel und übersteht eine Displaydrehung. Abbrechen der Dateiauswahl verändert weder die Datenbank noch existierende Backups. Bei fehlgeschlagenem Schreiben kann eine unvollständige neue Datei beim Anbieter zurückbleiben; diese lässt sich nicht als gültiges Backup importieren und kann gelöscht werden.

## Expressive-Form und Widget-Bewegung

Der Timer und das quadratische Widget verwenden die tatsächliche Form `MaterialShapes.Cookie12Sided`. Die VectorDrawable-Datei `widget_cookie.xml` wurde aus den kubischen Kurven dieser Form in Material 3 `1.5.0-alpha18` exportiert; es ist kein Bitmap und keine nachgezeichnete Zahnrad-Annäherung. Die App verwendet dieselbe Form direkt aus Material. Typografie und weitere Flächen verwenden Material-Stile und Rollen, ohne die vorherige fest eingestellte grüne Farbpalette. Das Widget bezieht Füllung, Schrift und Aktionsfarbe ab Android 12 aus den Systemfarbressourcen, einschließlich dunklem Modus. Vor Android 12 verwendet es die normale Material-Ersatzpalette.

Während einer laufenden Erfassung dreht sich nur der Formhintergrund einmal in 20 Sekunden. Text und Bedienelement bleiben stehen. Im Widget übernimmt ein nativer `ProgressBar` mit `AnimatedVectorDrawable` und linearem Rotations-Animator das Zeichnen im Launcher. Die App muss dafür nicht laufen und sendet keine laufenden Frame-Updates. Die Wiedergabe wird bei unsichtbarem Widget vom Host angehalten; bei ausgeschalteten Systemanimationen oder vor Android 12 wird der statische Hintergrund verwendet. Die App verwendet denselben 20-Sekunden-Zyklus als Compose-Animation nur bei laufender Erfassung.

Referenzen: [MaterialShapes](https://developer.android.com/reference/kotlin/androidx/compose/material3/MaterialShapes), [ProgressBar-Animationsdrawable](https://developer.android.com/reference/android/widget/ProgressBar#attr_android:indeterminateDrawable), [Widget-Systemfarben](https://developer.android.com/develop/ui/views/appwidgets/enhance#dynamic-colors).

## Navigation und Systemdarstellung

Die Hauptziele Timer, Zeiten und Einstellungen liegen in einer Material-3-Navigationsleiste. Der Timer hat keinen App-Header. Einstellungen und Backups sind eigene Navigation-Compose-Ziele mit nativer Material-TopAppBar; Backups besitzt einen Zurück-Pfeil. Navigation Compose verwaltet den Backstack, Zustand und vorausschauende Zurück-Gesten. `android:enableOnBackInvokedCallback` ist aktiviert; es gibt keine selbst gebaute Bildschirm- oder Zurück-Animation. Bestätigungen und der Eintragseditor bleiben Material-Dialoge.

Ab Android 12 verwendet die App standardmäßig die von Android gewählte dynamische Farbpalette. **Systemfarben** ist optional; der vorhandene Wert bleibt bei Updates erhalten. Der Hell-/Dunkelmodus und die Systemleisten folgen der Geräteeinstellung, auch während der Navigation. Die Startfenster besitzen passende helle und dunkle Hintergründe.

## Sperrbildschirm und Always-on

Beim ersten Start einer Erfassung wird ab Android 13 die Benachrichtigungsberechtigung angefragt. **Einstellungen → Sperrbildschirm** schaltet die Anzeige um. Die Erfassung funktioniert auch bei verweigerter Berechtigung.

`RunningIndicator.kt` veröffentlicht ausschließlich während einer laufenden Erfassung eine stille, öffentliche Benachrichtigung mit Tagesgesamtzeit, Beginn der laufenden Erfassung, nativem Chronometer und **Stoppen**. Android zeichnet die Zeit selbst; die App braucht dafür keinen dauerhaften Prozess, Vordergrunddienst, minutenweise Jobs oder Wecksperren. Prozessende unterbricht die Anzeige nicht. Neustart und Änderungen der Zeit bzw. Zeitzone bauen sie aus den gespeicherten Intervallen wieder auf. `DailyCounter` in `TimeMath.kt` liefert für App, Widget und Benachrichtigung dieselbe Tagesgesamtzeit einschließlich früherer Einträge. Es werden zuerst Millisekunden addiert und erst dann Sekunden gerundet. Widget und System-Chronometer leiten ihre Basen von demselben UTC-Zeitpunkt ab. Ein Mitternachtsalarm wird bei laufender Erfassung auch ohne installiertes Widget geplant; Android kann dessen Zustellung unter Doze verzögern. Die Dauer nur der aktuellen Erfassung bleibt in der App unter **Aktuell** sichtbar. Der Stopp-Button gehört zur konkreten Eintrag-ID und kann keinen später gestarteten Timer stoppen. Weggewischte Live Updates werden für diese Erfassung nicht erneut aufgedrängt.

Auf Android 16+ wird eine native Live Update-Darstellung angefragt. Sperrbildschirm, Status-Chip und Always-on-Ausgabe einschließlich Aktualisierungsfrequenz bestimmt Android; App-/Geräteberechtigungen und Pixel-Systemeinstellungen können sie begrenzen. Es gibt keinen Overlay- oder Vollbild-Trick. Auf älteren Geräten bleibt eine normale laufende Benachrichtigung. Referenz: [Android Live Updates](https://developer.android.com/develop/ui/views/notifications/live-update).

## Prüfung

Unit-Tests prüfen Tages- und Monatsgrenzen, Sommer-/Winterzeit, laufende Mehrtagesintervalle, Validierung und CSV. Backup-Tests prüfen JSON-Roundtrips mit Unicode und Millisekunden, mehrere Projekte, ungültige Dateien, Größenlimits und das sichere Abschließen laufender Erfassungen. Robolectric-Tests mit einer echten Room-Datenbank prüfen vollständige Wiederherstellung, leere Backups, Ablehnung veralteter Vorschauen/laufender Timer und Transaktionsrollback bei einem erzwungenen Schreibfehler. Beim ersten Testlauf lädt Robolectric sein Android-Testframework von Maven Central.

Ein Gerätecheck sollte Start/Stopp aus App und mehreren Widgets, Prozessende/Neustart, Größenwechsel, Mitternacht und Darstellung mit großer Schrift in beiden Systemmodi umfassen. Zusätzlich: in ein eingerichtetes Google Drive sichern, tatsächlichen Upload prüfen, Datei auf einem anderen Gerät wiederherstellen, Dateiauswahl abbrechen, Netzwerk-/Anbieterfehler und Displaydrehung während der Übertragung prüfen. Die lokalen Tests decken außerdem Auftrags-Eindeutigkeit und Abschalten, begrenzte Wiederholungen, lokale Rückfallkopien, Fehlerstatus, Benachrichtigungs-Chronometer und den Schutz gegen veraltete Stopp-Aktionen ab. Der echte Google-Drive-Anbieter und die Always-on-Darstellung werden nicht durch die lokalen Tests abgedeckt.

Offizielle technische Referenzen: [Material 3 Releases](https://developer.android.com/jetpack/androidx/releases/compose-material3), [Room](https://developer.android.com/jetpack/androidx/releases/room), [RemoteViews-Chronometer](https://developer.android.com/reference/android/widget/RemoteViews#setChronometer(int,long,java.lang.String,boolean)). Material 3 Expressive verwendet hier bewusst die festgelegte Vorabversion `1.5.0-alpha18`.

## Letzter Gerätecheck

Auf dem Pixel 8 Pro (Android 17 / API 37, Nova Launcher): native Systemfarben und Hell-/Dunkelwechsel, separate Einstellungsseiten, abgeschlossene und abgebrochene Zurück-Gesten, tägliche Drive-Zieldatei und Schreibzugriff nach einem App-Update geprüft. Der vollständige 24-Stunden-Backupzyklus wurde nicht abgewartet; Planung und Fehlerbehandlung sind lokal getestet.

Das bestehende Widget erhielt ohne erneutes Hinzufügen die 20-Sekunden-Vektoranimation. Deutliche Konturbewegung wurde in kurzen Abständen bei beendetem App-Prozess gemessen; Schrift und Stopp-Schaltfläche blieben stehen. Widget und Live-Update-Chip zeigten in derselben Aufnahme exakt **23:13**. Auch die Always-on-Karte zeigt nun die Tagesgesamtzeit mit der Überschrift **Heute gearbeitet**. Laufende und gespeicherte Erfassungen wurden beibehalten.

65 lokale Tests bestanden, Android Lint ohne Fehler. Zusätzliche Tests prüfen gemeinsame Widget-/Benachrichtigungsbasen mit früheren Arbeitsintervallen, verzögerte Darstellung, Millisekundenpräzision, Mitternacht und Sommerzeit. Timerziffern, wichtige Überschriften und Schaltflächen sind stärker gewichtet; Widgetziffern verwenden eine kräftigere Schrift und kontrastreichere System-Vordergrundfarben.
