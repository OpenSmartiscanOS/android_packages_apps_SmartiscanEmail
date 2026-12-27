#!/usr/bin/env bash
set -euo pipefail
export ANDROID_ADB_SERVER_PORT=5137
function device_mail(){ /SSD/smartiscan/out/host/linux-x86/bin/adb -s emulator-5570 "$@"; }
function snap_mail(){ sleep 1; device_mail exec-out screencap -p > "$1.png"; device_mail shell 'dumpsys window displays|grep mCurrentFocus|head -1'; }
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
for port in 19412 19413 19414;do device_mail reverse --no-rebind tcp:$port tcp:$port;ports+=("$port");done
A=org.smartiscan.email
device_mail shell am instrument -w -e cert "$cert" "$A.tests/.Runner" | tee runner.txt
if grep -q 'result=PASS' runner.txt;then
 device_mail shell "am start -W -n $A/.MailActivity" >/dev/null;snap_mail inbox
 device_mail shell input tap 440 570;snap_mail detail
 device_mail shell input keyevent BACK;sleep 1;device_mail shell input tap 545 2190;snap_mail compose
 device_mail shell "am start -W -n $A/.MailActivity -a android.intent.action.SENDTO -d mailto:fixture@example.invalid --es android.intent.extra.SUBJECT Calendar" >/dev/null;snap_mail mailto
 device_mail shell "am force-stop $A; am start -W -n $A/.MailActivity" >/dev/null;sleep 1;device_mail shell input tap 962 2170;snap_mail settings
 cat sent.txt
fi
