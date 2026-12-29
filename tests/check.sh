#!/usr/bin/env bash
set -euo pipefail
umask 077
[[ ${SMARTISCAN_A11_LOCK_HELD:-0} == 1 && ${EMU_WINDOW:-0} == 1 && ${EMU_PROFILE:-} == a11 ]]
. port-a16/scripts/common.sh
set_target emu
[[ $SERIAL == emulator-5570 && $TOP == /SSD/smartiscan ]]
remote 'set -o pipefail;lslocks |grep -E "WRITE +.* /tmp/smartiscan-a11-session.lock$" && ps -C qemu-system-x86_64 -o args= |grep " /SSD/smt-emu/a11/userdata-qemu.img " |grep -v -- -no-window |cut -c1-240'
function mail_shell(){ tadb shell "$@" |tr -d '\r'; }
function mail_stamp(){ mail_shell 'date +"%m-%d %H:%M:%S.%3N"'; }
function mail_hash(){ mail_shell "sha256sum $1" |cut -d' ' -f1; }
function mail_path(){ mail_shell "pm path $1 || :" |sed -n 's/^package://p'; }
function mail_focus(){ mail_shell 'dumpsys window displays|grep mCurrentFocus|head -1'; }
function mail_state(){
 mail_shell "dumpsys package $A |grep -E 'android.permission.(READ_CONTACTS|POST_NOTIFICATIONS): granted=|User 0:|versionCode='; settings get secure default_input_method; settings get system time_12_24; settings get system smartiscan_ringtone_email_receive"
}
function mail_empty(){
 local counts
 counts=$(mail_shell "if [ -f $db ]; then sqlite3 -readonly $db 'select (select count(*) from users)+(select count(*) from messages)+(select count(*) from lists);';else echo 0;fi")
 echo "mail rows=$counts"; [[ $counts == 0 ]] || return 1
 [[ $(mail_shell "dumpsys account|grep -c 'Account {.*type=org[.]smartiscan[.]email}' || :") == 0 ]] || return 1
 [[ $(mail_shell "find /data/user/0/$A/files/messages -type f 2>/dev/null|wc -l") == 0 ]] || return 1
 [[ $(mail_shell "dumpsys jobscheduler |grep -c 'JOB #.*org.smartiscan.email/.SyncJob' || :") == 0 ]] || return 1
}
function mail_home(){
 for i in $(seq 1 12);do
  mail_shell 'input keyevent WAKEUP;wm dismiss-keyguard;cmd statusbar collapse;input keyevent HOME' >/dev/null
  sleep 2
  if [[ $(mail_focus) == *org.smartiscan.launcher* ]];then return 0;fi
 done
 return 1
}
function mail_ready(){
 sleep 9
 for i in $(seq 1 60);do
   if [[ $(mail_path "$A" 2>/dev/null) == "$apk" ]] && mail_shell 'service check activity'|grep -q ': found'; then
    mail_home && return 0
   fi
   sleep 2
 done
 return 1
}
function mail_logs(){
 local log=$localdir/$1.log
 mail_shell "logcat -d -b all -T '$2' |grep -Ei 'FATAL EXCEPTION|am_anr|avc: *denied.*(smartiscan|ntp)|smartiscan.*avc: *denied' || true" >"$log"
 echo "$1 from $2 hits=$(wc -l <"$log") NTP=$(grep -ic ntp "$log" || true)"
 if grep -iv ntp "$log" |grep -E 'FATAL EXCEPTION|am_anr|smartiscan.email';then return 1;fi
}
function mail_theme(){
 local since now
 since=$(mail_stamp)
 mail_shell "am start -W -n org.smartiscan.themetest/.MainActivity --es apply $1" >/dev/null || return 1
 for i in $(seq 1 30);do
  sleep 1
  now=$(mail_shell "logcat -d -T '$since' -s SMT_THEME_TEST:I |grep -E 'CURRENT|THEME_CHANGED'|tail -1")
  if [[ $now == *"ThemeInfo{$1 "* || $now == *"id=$1 "* ]];then echo "$now";mail_shell 'input keyevent BACK';sleep 2;return 0;fi
 done
 return 1
}
function mail_shot(){
 sleep 1
 [[ $(mail_focus) == *"$A/"* ]]
 remote "ANDROID_ADB_SERVER_PORT=5137 $TOP/out/host/linux-x86/bin/adb -s $SERIAL exec-out screencap -p > $OUT/$1.png"
}
A=org.smartiscan.email
M=SmartiscanEmail
P=port-a16/scripts/push_app.sh
rel=system_ext/app/$M
apk=/$rel/$M.apk
db=/data/user/0/$A/databases/mail.db
W=$TOP/packages/apps/$M
[[ $(tadb get-serialno) == "$SERIAL" && $(mail_shell 'getprop ro.product.name') == lineage_sdk_phone_x86_64 ]]
[[ $(mail_shell 'wm size|tail -1') == *1080x2280 && $(mail_shell 'wm density|tail -1') == *400 ]]
[[ $(mail_path "$A") == "$apk" && -z $(mail_path "$A.tests") ]]
[[ $(mail_path org.smartiscan.search) == /system_ext/priv-app/SmartiscanSearch/SmartiscanSearch.apk ]]
[[ $(mail_shell 'id -u') == 0 ]]
if tadb reverse --list |grep -E 'tcp:1941[2-7]( |$)';then echo '回环端口已在使用';exit 1;fi
mail_empty
OUT=$(remote 'mktemp -d /tmp/p412-mail.XXXXXXXX')
localdir=$(mktemp -d /tmp/p412-results.XXXXXXXX)
echo "build evidence=$OUT local=$localdir"
mail_state |tee "$localdir/before"
mail_focus
for pkg in $A org.smartiscan.search org.smartiscan.calendar org.smartiscan.theme.a11.common;do
 path=$(mail_path "$pkg");[[ $path =~ ^/[A-Za-z0-9_./@=~+-]+\.apk$ ]];echo "$pkg $path $(mail_hash "$path")"
done
before=$(mail_hash "$apk")
restore=$OUT/restore
backup=$restore/out/target/product/emu64x/$rel
remote "mkdir -p $(dirname "$backup"); ln -s $TOP/out/host $restore/out/host"
tadb pull "/$rel" "$backup" >/dev/null
[[ $(remote "sha256sum $backup/$M.apk"|cut -d' ' -f1) == "$before" ]]
source_top=$TOP
test_apk=$PRODUCT_OUT/testcases/SmartiscanEmailTests/x86_64/SmartiscanEmailTests.apk
src=$source_top/out/target/product/emu64x/$rel/$M.apk
remote "test -f '$src' && test -f '$test_apk' && unzip -t '$src' lib/x86_64/libsmartiscan_mail.so && sha256sum '$src' '$test_apk'"
sha=$(remote "sha256sum '$src'|cut -d' ' -f1")
jni=$(remote "unzip -p '$src' lib/x86_64/libsmartiscan_mail.so |sha256sum|cut -d' ' -f1")
echo "JNI=$jni"
[[ $jni == "$(remote "sha256sum $PRODUCT_OUT/system_ext/lib64/libsmartiscan_mail.so |cut -d' ' -f1")" ]]
restore_app=0;fixture=0;test_added=0;original='';phase=''
function mail_cleanup(){
 local result=$? failed=0 status start
 trap - EXIT INT TERM HUP ERR
 set +e
 echo "checks exit=$result"
 if [[ $fixture == 1 ]];then
  status=$(mail_shell "am instrument -w -e mode cleanup $A.tests/.Runner")
  echo "$status";[[ $status == *result=PASS* ]] || failed=1
 fi
 if [[ $test_added == 1 && -n $(mail_path "$A.tests") ]];then tadb uninstall "$A.tests" || failed=1;fi
 if [[ -n $original && $original =~ ^org[.]smartiscan[.][a-z0-9.]+$ ]];then mail_theme "$original" || failed=1;fi
 if [[ -n $phase ]];then mail_logs active "$phase" || result=1;fi
 if [[ $restore_app == 1 ]];then
  start=$(mail_stamp)
  TOP=$restore "$P" "$M" && mail_ready || failed=1
  if [[ $(mail_hash "$apk") != "$before" ]];then TOP=$restore "$P" "$M" && mail_ready || failed=1;fi
  mail_logs restore "$start" || failed=1
 fi
 mail_home || failed=1
 mail_state >"$localdir/after"
 diff -u "$localdir/before" "$localdir/after" || failed=1
 mail_empty || failed=1
 [[ -z $(mail_path "$A.tests") && $(mail_path "$A") == "$apk" && $(mail_hash "$apk") == "$before" ]] || failed=1
 echo "restored=$(mail_hash "$apk") focus=$(mail_focus)"
 [[ $(mail_focus) == *org.smartiscan.launcher* ]] || failed=1
 if tadb reverse --list|grep -E 'tcp:1941[2-7]( |$)';then failed=1;fi
 remote "test ! -f $OUT/key.pem && ! pgrep -f '^python3 $W/tests/server.py $OUT$'" || failed=1
 remote "cd $OUT && find . -maxdepth 1 -type f \( -name '*.png' -o -name '*-frames.txt' \) -print0 |tar --null -cf - -T -" |tar -C "$localdir" -xf - || result=1
 echo "cleanup exit=$failed checks=$result evidence=$OUT local=$localdir"
 ((failed==0)) || exit 2
 exit "$result"
}
trap 'echo "mail check stopped at line $LINENO"' ERR
trap mail_cleanup EXIT
trap 'exit 143' TERM HUP INT
mail_home
for attempt in 1 2 3;do
 since=$(mail_stamp)
 mail_shell 'am start -W -S -n org.smartiscan.themetest/.MainActivity --ez list true'
 for i in $(seq 1 8);do
  sleep 1
  current=$(mail_shell "logcat -d -T '$since' -s SMT_THEME_TEST:I|grep CURRENT|tail -1")
  original=$(sed -n 's/.*ThemeInfo[{]\([^ ]*\) .*/\1/p' <<<"$current")
  [[ $original =~ ^org[.]smartiscan[.][a-z0-9.]+$ ]] && break 2
 done
done
[[ $original =~ ^org[.]smartiscan[.][a-z0-9.]+$ ]]; echo "original=$original"
start=$(mail_stamp);restore_app=1
TOP=$source_top "$P" "$M"
mail_ready
[[ $(mail_path "$A") == "$apk" && $(mail_hash "$apk") == "$sha" ]]
echo "loaded=$(mail_path "$A") sha256=$sha"
mail_shell 'dumpsys package org.smartiscan.search|grep READ_EMAIL_SEARCH'
mail_logs restart "$start"
phase=$(mail_stamp)
mail_theme org.smartiscan.a11.launcher.aero
mail_shell "am start -W -n $A/.MailSettingsActivity" >/dev/null;sleep 1;mail_shot emptysettings
mail_shell "am force-stop $A;am start -W -n $A/.MailActivity -a android.intent.action.MAIN" >/dev/null;sleep 1;mail_shot welcome
pid=$(mail_shell "pidof $A")
mail_theme org.smartiscan.default;mail_shot default
mail_theme org.smartiscan.a11.launcher.aero;mail_shot reapplied
[[ -n $pid && $pid == "$(mail_shell "pidof $A")" ]];echo "theme PID=$pid"
mail_shell 'input tap 536 1700';sleep 1;mail_shot other
mail_shell 'input tap 995 441';mail_shot eye
mail_shell 'input tap 995 441'
mail_shell 'input text p412;input keyevent 77;input text example.invalid;input tap 380 430;input text testonly;input tap 470 830';mail_shot type
mail_shell 'input tap 420 495';mail_shot imap
mail_shell 'input keyevent HOME'
mail_logs setup "$phase"
scp -q port-a16/scripts/smoke.sh "$BUILD_HOST:$OUT/"
remote "cd $OUT; echo $A >apps;for t in 1 2 3;do bash smoke.sh apps --serial $SERIAL --out smoke-\$t && grep -q '通过 1,' smoke-\$t/report.md || exit 1;done"
phase=$(mail_stamp)
test_added=1
"$P" --test-apk "$test_apk"
[[ $(mail_hash "$(mail_path "$A.tests")") == "$(remote "sha256sum $test_apk |cut -d' ' -f1")" ]]
fixture=1
remote "cd $OUT; SMARTISCAN_A11_LOCK_HELD=1 EMU_PROFILE=a11 bash $W/tests/exercise.sh" |tee "$localdir/exercise.log"
