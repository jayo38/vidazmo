#!/usr/bin/env bash
# Instala el APK en el emulador o móvil conectado y comprueba que abre y sigue vivo.
# Uso: scripts/probar_arranque.sh Vidazmo.apk
set -euo pipefail
id=io.github.jayo38.vidazmo
adb install -r "$1"
adb logcat -c
adb shell am start -W -n "$id/org.jellyfin.mobile.MainActivity"
sleep 15
adb logcat -d > logcat.txt
if ! adb shell pidof "$id" || grep -A3 "FATAL EXCEPTION" logcat.txt | grep -q "$id"; then
  echo "La app se ha cerrado al abrirla" >&2
  grep -A25 "FATAL EXCEPTION" logcat.txt >&2 || true
  exit 1
fi
adb shell dumpsys activity activities | grep -q "ResumedActivity.*$id" || { echo "La app no está en pantalla" >&2; exit 1; }
echo "Arranca bien"
