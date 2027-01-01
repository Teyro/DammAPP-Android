#!/bin/bash
# Bildschirmfotos mit Beispieldaten (nur Debug- und Prüf-Version; Aufruf: bilder.sh [apk]): Start hell/dunkel, Bereiche, Einstellungen
set -x
mkdir -p bilder
P=de.oejendorferdamm.dammapp
adb install -r "${1:-app/build/outputs/apk/debug/app-debug.apk}"
adb shell pm grant $P android.permission.POST_NOTIFICATIONS || true
foto() { sleep "${2:-5}"; adb exec-out screencap -p > "bilder/$1.png"; }
start() { adb shell am start -S -W -n $P/.MainActivity --ez vorschau true ${1:+-d "$1"} >/dev/null; }
for modus in no yes; do
  adb shell cmd uimode night $modus
  start; foto "start_$([ $modus = yes ] && echo dunkel || echo hell)" 8
done
adb shell cmd uimode night no
adb shell input swipe 540 1800 540 600 400; foto start_gescrollt 2
for b in vertretung stundenplan mensa abwesend stoerungen aufgaben einstellungen; do start "dammapp://$b"; foto "$b" 6; done
# Einrichtungs-Assistent: Willkommen, dann Schritt „Schule“
adb shell am start -S -W -n $P/.MainActivity --ez vorschau true --ez assistent true >/dev/null; foto assistent_1 6
adb shell input tap 540 2250; foto assistent_2 3
adb shell input tap 540 2250; foto assistent_3 3
# Darf keine Verbindung zum Google-Schriftdienst halten (sonst beendet Android die App bei dessen Neustart mit)
: > fehler.txt
adb shell am force-stop de.oejendorferdamm.dammapp; adb shell monkey -p de.oejendorferdamm.dammapp -c android.intent.category.LAUNCHER 1
for i in $(seq 15); do adb shell dumpsys activity providers | awk '/^ *[*] ContentProviderRecord/{d=/FontsProvider/} d && /de.oejendorferdamm.dammapp\//{print "SCHRIFTDIENST", $0}'; sleep 0.7; done | sort -u | tee -a fehler.txt
adb shell pidof de.oejendorferdamm.dammapp || echo "App läuft bei der Schriftdienst-Prüfung nicht" >> fehler.txt
adb logcat -d > logcat.txt
! grep . fehler.txt
