#!/usr/bin/env bash
# Run from the local documentation checkout with with-a11.sh after the Soong build.
set -euo pipefail
[[ $SMARTISCAN_A11_LOCK_HELD == 1 && $EMU_PROFILE == a11 ]]
. port-a16/scripts/common.sh
set_target emu
P=port-a16/scripts/push_app.sh
W=/tmp/smtheme/p412
A=org.smartiscan.email
OUT=$W/run-$(date +%s)
remote "mkdir -p '$OUT'"
echo "evidence=$OUT"
function shell_mail(){ tadb shell "$@" | tr -d '\r'; }
function launch_mail(){ shell_mail "am start -W -n $A/.MailActivity -a android.intent.action.MAIN" | grep -E 'Status|Activity:'; sleep 2; }
function shot_mail(){ remote "ANDROID_ADB_SERVER_PORT=5137 $TOP/out/host/linux-x86/bin/adb -s $SERIAL exec-out screencap -p > $OUT/$1.png"; }
function theme_mail(){
 shell_mail "am start -W -n org.smartiscan.themetest/.MainActivity --es apply $1" >/dev/null
 local now=''
 for idx in $(seq 1 45); do
   sleep 1
   now=$(shell_mail 'logcat -d -s SMT_THEME_TEST:I | grep -E "CURRENT|THEME_CHANGED" | tail -1')
   if [[ $now == *"ThemeInfo{$1 "* || $now == *"id=$1 "* ]];then break;fi
 done
 echo "requested=$1 $now";shell_mail 'input keyevent BACK';sleep 2
 [[ $now == *"ThemeInfo{$1 "* || $now == *"id=$1 "* ]]
}
function cleanup_mail(){
 local result=$? cleanup=''
 set +e
 echo "checks exit=$result"
 if [[ $fixture == 1 ]];then
   cleanup=$(shell_mail "am instrument -w -e mode cleanup $A.tests/.Runner") || result=1
   echo "$cleanup"
   [[ $cleanup == *result=PASS* ]] || result=1
 fi
 if [[ $test_added == 1 ]];then tadb uninstall "$A.tests" || result=1;fi
 if [[ $restore == 1 ]];then
   "$P" --apk-update "$OUT/previous.apk" || result=1;sleep 7
   if [[ $original != org.smartiscan.default ]];then theme_mail org.smartiscan.default;fi
   theme_mail "$original" || result=1
   local base
   base=$(shell_mail 'pm path org.smartiscan.theme.a11.common'|sed -n 's/^package://p'|head -1)
   if [[ $(shell_mail "sha256sum $base"|cut -d' ' -f1) == $(remote "sha256sum $OUT/previous.apk"|cut -d' ' -f1) ]];then echo "theme restored";else echo "theme restore failed";exit 1;fi
 fi
 shell_mail 'input keyevent HOME' || result=1
 echo "cleanup exit=$result"
 exit "$result"
}
restore=0;fixture=0;test_added=0
trap cleanup_mail EXIT
shell_mail 'wm size; wm density; getprop ro.product.name'
if shell_mail 'dumpsys account' | grep -E 'Account \{.*type=org[.]smartiscan[.]email\}' >/dev/null;then echo 'mail account already exists';exit 1;fi
shell_mail 'wm size' | grep -q '1080x2280'
for app in "$A" org.smartiscan.search;do if shell_mail "pm path $app" | grep -q '^package:/data/';then echo "update shadows $app";exit 1;fi;done
previous=$(shell_mail 'pm path org.smartiscan.theme.a11.common' | sed -n 's/^package://p' | head -1)
[[ -n $previous ]]
tadb pull "$previous" "$OUT/previous.apk" >/dev/null
shell_mail 'input keyevent WAKEUP;wm dismiss-keyguard;am start -W -n org.smartiscan.themetest/.MainActivity --ez list true' >/dev/null
sleep 2
original=$(shell_mail 'logcat -d -s SMT_THEME_TEST:I | grep CURRENT | tail -1' | sed -n 's/.*ThemeInfo[{]\([^ ]*\) .*/\1/p')
[[ $original =~ ^org[.]smartiscan[.][a-z0-9.]+$ ]];echo "original=$original"
if [[ ${DEPLOY_SEARCH:-0} == 1 ]];then "$P" --no-restart SmartiscanSearch;fi
"$P" SmartiscanEmail
sleep 12
for n in $(seq 1 80);do if shell_mail "pm path $A" 2>/dev/null | grep -q 'system_ext/app/SmartiscanEmail/';then break;fi;sleep 2;done
shell_mail 'input keyevent WAKEUP; wm dismiss-keyguard';sleep 4
shell_mail "pm path $A;pm path org.smartiscan.search";actual=$(shell_mail "pm path $A" | sed 's/^package://');[[ $actual == */system_ext/app/SmartiscanEmail/SmartiscanEmail.apk ]]
expected=$(remote "sha256sum $PRODUCT_OUT/system_ext/app/SmartiscanEmail/SmartiscanEmail.apk"|cut -d' ' -f1)
[[ $(shell_mail "sha256sum $actual"|cut -d' ' -f1) == "$expected" ]];echo "$expected"
start=$(shell_mail 'date +"%m-%d %H:%M:%S.000"')
restore=1;"$P" --apk-update "$W/email.apk";sleep 9
theme_mail org.smartiscan.default
theme_mail org.smartiscan.a11.launcher.aero
shell_mail "am start -W -n $A/.MailSettingsActivity" >/dev/null;sleep 2;shot_mail emptysettings
shell_mail "am force-stop $A"
launch_mail;shot_mail welcome
pid=$(shell_mail "pidof $A")
theme_mail org.smartiscan.default;shot_mail default
theme_mail org.smartiscan.a11.launcher.aero;shot_mail reapplied
echo "theme PID $pid $(shell_mail "pidof $A")"
[[ -n $pid && $pid == "$(shell_mail "pidof $A")" ]]
shell_mail 'input tap 536 1700';sleep 2;shot_mail other
shell_mail 'input text p412; input keyevent 77; input text example.invalid; input tap 380 430; input text testonly; input tap 470 830';sleep 1;shot_mail type
shell_mail 'input tap 420 495';sleep 1;shot_mail imap
shell_mail 'input keyevent HOME'
remote "cd $OUT; printf '%s\n' $A > apps; for t in 1 2 3; do bash $W/smoke.sh apps --serial $SERIAL --out smoke-\$t || exit; done"
test_path=$(remote "find $PRODUCT_OUT/testcases/SmartiscanEmailTests -name SmartiscanEmailTests.apk |head -1")
[[ -n $test_path ]]
if shell_mail "pm path $A.tests"|grep -q package;then echo "existing test APK, skip overwrite";exit 1;fi
test_added=1
"$P" --test-apk "$test_path"
fixture=1
status=0;remote "cd $OUT; bash $TOP/packages/apps/SmartiscanEmail/tests/exercise.sh" | tee /tmp/p412/exercise.log || status=1
for log in crash events all;do shell_mail "logcat -b $log -d -T '$start' | grep -Ei 'FATAL EXCEPTION|am_anr|avc: *denied.*smartiscan|smartiscan.*avc: *denied' || true" | tee /tmp/p412/$log.txt | wc -l; if [[ -s /tmp/p412/$log.txt ]];then status=1;fi; done
exit "$status"
