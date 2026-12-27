#!/usr/bin/env bash
set -euo pipefail
export ANDROID_ADB_SERVER_PORT=5137
function device_mail(){ /SSD/smartiscan/out/host/linux-x86/bin/adb -s emulator-5570 "$@"; }
function focus_mail(){
 local focus
 focus=$(device_mail shell 'dumpsys window displays|grep mCurrentFocus|head -1')
 echo "$focus"
 [[ $focus == *"$A/$A."* ]]
}
function snap_mail(){
 sleep 1;focus_mail
 device_mail exec-out screencap -p > "$1.png"
}
umask 077
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -keyout key.pem -out cert.pem -subj /CN=localhost -addext subjectAltName=IP:127.0.0.1 2>/dev/null
cert=$(openssl x509 -in cert.pem -outform DER | base64 -w0)
python3 /SSD/smartiscan/packages/apps/SmartiscanEmail/tests/server.py "$PWD" >fixture.log 2>&1 &
server=$!
ports=()

function stop_mail(){
 set +e

 kill "$server";wait "$server";rm -f key.pem
 for port in "${ports[@]}";do device_mail reverse --remove tcp:$port;done
}
trap stop_mail EXIT
sleep 1;grep ready fixture.log
for port in 19412 19413 19414 19415 19416 19417;do device_mail reverse --no-rebind tcp:$port tcp:$port;ports+=("$port");done
A=org.smartiscan.email
device_mail shell am instrument -w -e cert "$cert" "$A.tests/.Runner" | tee runner.txt
if grep -q 'result=PASS' runner.txt;then
 device_mail shell "am start -W -n $A/.MailActivity" >/dev/null;snap_mail inbox
 device_mail shell input swipe 140 990 700 990 300;snap_mail drawer
 device_mail shell input keyevent BACK;sleep 1;focus_mail
 device_mail shell input swipe 830 340 340 340 300;snap_mail swipe
 device_mail shell input keyevent BACK;sleep 1;focus_mail
 device_mail shell input tap 440 570;sleep 1;snap_mail detail
 device_mail shell input tap 355 595;snap_mail filemenu
 device_mail shell input tap 400 1045;snap_mail preview
 device_mail shell "am force-stop $A; am start -W -n $A/.MailActivity" >/dev/null;sleep 1;focus_mail
 device_mail shell input tap 545 2160;snap_mail compose
 device_mail shell "am start -W -n $A/.MailActivity -a android.intent.action.SENDTO -d mailto:fixture@example.invalid --es android.intent.extra.SUBJECT Calendar" >/dev/null;snap_mail mailto
 device_mail shell "am force-stop $A; am start -W -n $A/.MailActivity" >/dev/null;sleep 1;device_mail shell input tap 962 2170;snap_mail settings
 device_mail shell input tap 430 415;snap_mail account
 device_mail shell input tap 430 1030;snap_mail quick
 cat sent.txt
 test "$(wc -l < sent.txt)" = 3
 for mode in eml one share calendar;do
  device_mail shell "am force-stop $A.tests; am force-stop $A; am start -W -n $A.tests/.SampleSender --es case $mode"
  sleep 1;snap_mail "$mode"
  device_mail shell 'dumpsys window displays | grep mCurrentFocus | head -1'|grep -q "$(if [[ $mode == eml ]];then echo EmlViewerActivity;else echo MailActivity;fi)"
 done
 device_mail shell "am start -W -n org.smartiscan.search/.SearchActivity" >/dev/null
 sleep 2
 device_mail shell 'dumpsys window displays|grep mCurrentFocus|head -1'|grep -q org.smartiscan.search
 device_mail shell input text sender0
 sleep 3;device_mail exec-out screencap -p >search.png
 device_mail shell input keyevent BACK
 device_mail shell input keyevent HOME
else exit 1;fi
