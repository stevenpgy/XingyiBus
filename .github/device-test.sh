#!/usr/bin/env bash
# 在模擬手機上：先裝閃退的 1.0.19，再直接蓋上新版，確認打得開、統計與設定還在
set -u
P=tw.xingyi.busmonitor
launch() { adb logcat -c; adb shell am start -W -n $P/.MainActivity; sleep 20; }
crashed() { adb logcat -d -b crash,main | grep -A25 "FATAL EXCEPTION"; }
adb install -r old.apk || exit 1
echo "== 1.0.19"; launch; crashed && echo "OLD_CRASHED" || echo "OLD_OK"
adb shell am force-stop $P
adb shell "run-as $P sh -c 'mkdir -p shared_prefs files; echo \"<map><string name=\\\"keep\\\">yes</string></map>\" > shared_prefs/keeptest.xml; echo keep > files/keeptest.txt'"
adb shell "run-as $P ls -R shared_prefs files"
echo "== 直接蓋上新版"; adb install -r new.apk || exit 1
adb shell pm grant $P android.permission.POST_NOTIFICATIONS || true
launch
if crashed; then echo "NEW_CRASHED"; exit 1; fi
adb shell pidof $P || { echo "NEW_NOT_RUNNING"; exit 1; }
adb shell dumpsys activity activities | grep -m3 -E "ResumedActivity|topResumed"
adb shell dumpsys jobscheduler | grep -m3 "$P" || { echo "NO_JOB"; exit 1; }
adb shell logcat -d | grep "無法排定" && exit 1
[ "$(adb shell "run-as $P cat files/keeptest.txt" | tr -d '\r')" = keep ] || { echo "DATA_LOST"; exit 1; }
adb shell "run-as $P cat shared_prefs/keeptest.xml" | grep -q yes || { echo "DATA_LOST"; exit 1; }
echo "== 關掉再開"; adb shell am force-stop $P; launch
if crashed; then echo "NEW_CRASHED_2"; exit 1; fi
adb shell pidof $P || exit 1
adb exec-out screencap -p > screen.png
echo "DEVICE_TEST_OK"
