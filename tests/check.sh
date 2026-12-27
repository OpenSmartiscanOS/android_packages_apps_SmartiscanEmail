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
function theme_mail(){ shell_mail "am start -W -n org.smartiscan.themetest/.MainActivity --es apply $1" >/dev/null; sleep 5; shell_mail 'logcat -d -s SMT_THEME_TEST:I | grep CURRENT | tail -1'; shell_mail 'input keyevent BACK';sleep 1; }
function cleanup_mail(){
 set +e
 if [[ $fixture == 1 ]];then shell_mail "am instrument -w -e mode cleanup $A.tests/.Runner";fi
 if [[ $test_added == 1 ]];then tadb uninstall "$A.tests";fi
 if [[ $restore == 1 ]];then "$P" --apk-update "$OUT/previous.apk";sleep 7;theme_mail "$original";fi
 shell_mail 'input keyevent HOME'
}
restore=0;fixture=0;test_added=0
trap cleanup_mail EXIT
shell_mail 'wm size; wm density; getprop ro.product.name'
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
theme_mail org.smartiscan.a11.common
launch_mail;shot_mail welcome
pid=$(shell_mail "pidof $A")
theme_mail org.smartiscan.default;shot_mail default
theme_mail org.smartiscan.a11.common;shot_mail reapplied
echo "theme PID $pid $(shell_mail "pidof $A")"
shell_mail 'input tap 536 1700';sleep 2;shot_mail other
shell_mail 'input keyevent HOME'
remote "cd $OUT; printf '%s\n' $A > apps; for t in 1 2 3; do bash $W/smoke.sh apps --serial $SERIAL --out smoke-\$t || exit; done"
test_path=$(remote "find $PRODUCT_OUT/testcases/SmartiscanEmailTests -name SmartiscanEmailTests.apk |head -1")
[[ -n $test_path ]]
if ! shell_mail "pm path $A.tests"|grep -q package;then test_added=1;fi
"$P" --test-apk "$test_path"
fixture=1
remote "cd $OUT; bash $W/exercise.sh" | tee /tmp/p412/exercise.log
for log in crash events all;do shell_mail "logcat -b $log -d -T '$start' | grep -Ei 'FATAL EXCEPTION|am_anr|avc: *denied.*smartiscan|smartiscan.*avc: *denied' || true" | tee /tmp/p412/$log.txt | wc -l;done
