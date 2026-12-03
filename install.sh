#!/bin/bash
# Установка на CT07: выдаёт WRITE_SECURE_SETTINGS, убирает из «режима мыши», выдаёт доступ к памяти
# (чтобы не было системного диалога разрешений) и перезапускает с уже выданными правами.
set -e
PKG=io.github.keyfiles
"$(dirname "$0")/scripts/ct07-install.sh" "$(dirname "$0")/build/app.apk" .FilesActivity
S=$(adb devices | awk 'NR>1 && $2=="device" && $1 !~ /^emulator-/ {print $1; exit}')
for p in READ_EXTERNAL_STORAGE WRITE_EXTERNAL_STORAGE; do
    adb -s "$S" shell pm grant $PKG android.permission.$p
done
adb -s "$S" shell am force-stop $PKG
adb -s "$S" shell am start -n $PKG/.FilesActivity
