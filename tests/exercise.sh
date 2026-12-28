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
function assert_mail_page(){
 local snapshot path="/data/local/tmp/p412-$$-$RANDOM.xml"
 snapshot=$(device_mail shell "uiautomator dump $path >/dev/null && cat $path; rm -f $path")
 for label in "$@";do
   [[ $snapshot == *"$label"* ]] || { echo "missing mail control: $label";failed=1; }
 done
}
failed=0
umask 077
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -keyout key.pem -out cert.pem -subj /CN=localhost -addext subjectAltName=IP:127.0.0.1 2>/dev/null
cert=$(openssl x509 -in cert.pem -outform DER | base64 -w0)
python3 /SSD/smartiscan/packages/apps/SmartiscanEmail/tests/server.py "$PWD" >fixture.log 2>&1 &
server=$!
ports=()

function stop_mail(){
 local result=$? server_status=0
 set +e
 kill "$server" || result=1
 wait "$server" || server_status=$?
 echo "fixture stop=$server_status"
 if [[ $server_status != 143 && $server_status != 0 ]];then result=1;fi
 rm -f key.pem || result=1
 for port in "${ports[@]}";do device_mail reverse --remove tcp:$port || result=1;done
 echo "exercise exit=$result"
 exit "$result"
}
trap stop_mail EXIT
sleep 1;grep ready fixture.log
for port in 19412 19413 19414 19415 19416 19417;do device_mail reverse --no-rebind tcp:$port tcp:$port;ports+=("$port");done
A=org.smartiscan.email
device_mail shell am instrument -w -e cert "$cert" "$A.tests/.Runner" | tee runner.txt
if grep -q 'result=PASS' runner.txt;then
 device_mail shell "am start -W -n $A/.MailActivity" >/dev/null;snap_mail inbox
 assert_mail_page 收件箱 写邮件 邮件菜单
 device_mail shell input tap 115 2190;snap_mail drawer
 assert_mail_page 重要收件箱 已加旗标 定时邮件
 device_mail shell input keyevent BACK;sleep 1;focus_mail
 device_mail shell input tap 1020 180;sleep 1
 assert_mail_page 选择邮件 取消
 device_mail shell input keyevent BACK;sleep 1
 assert_mail_page 邮件菜单 写邮件
 device_mail shell input swipe 460 350 460 350 900;sleep 1
 assert_mail_page "已选择 1 封" 取消 移动 标记
 device_mail shell input tap 460 350;sleep 1
 assert_mail_page 选择邮件 取消
 device_mail shell input keyevent BACK;sleep 1;focus_mail
 device_mail shell input swipe 830 340 340 340 300;snap_mail swipe
 device_mail shell input keyevent BACK;sleep 1;focus_mail
 device_mail shell input tap 440 570;sleep 1;snap_mail detail
 assert_mail_page 标为未读 回复 转发 hello.txt
 device_mail shell input tap 355 705;snap_mail filemenu
 assert_mail_page 预览 保存附件
 device_mail shell input tap 400 1045;snap_mail preview
 assert_mail_page "attachment text"
 device_mail shell "am force-stop $A; am start -W -n $A/.MailActivity" >/dev/null;sleep 1;focus_mail
 device_mail shell input tap 545 2190;snap_mail compose
 assert_mail_page 添加附件 发送 抄送/密送
 device_mail shell input tap 490 436;snap_mail expanded
 assert_mail_page 抄送: 密送:
 device_mail shell input swipe 1020 180 1020 180 900;sleep 1
 device_mail shell 'dumpsys window displays | grep mCurrentFocus | head -1' | grep -F '定时发送'
 assert_mail_page 'package="org.smartiscan.email"' android.widget.DatePicker
 device_mail exec-out screencap -p >timer.png
 device_mail shell input keyevent BACK;sleep 1
 device_mail shell "am start -W -n $A/.MailActivity -a android.intent.action.SENDTO -d mailto:fixture@example.invalid --es android.intent.extra.SUBJECT Calendar" >/dev/null;snap_mail mailto
 device_mail shell "am force-stop $A; am start -W -n $A/.MailActivity" >/dev/null;sleep 1;device_mail shell input tap 60 180;snap_mail settings
 assert_mail_page 添加账户 自动刷新频率
 device_mail shell input tap 430 415;snap_mail account
 device_mail shell input tap 430 1030;snap_mail quick
 cat sent.txt
 test "$(wc -l < sent.txt)" = 4
 test "$(awk '{print $3}' sent.txt | paste -sd, -)" = 1,0,1,1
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
 assert_mail_page "中英文 Hello" "sender0@example.invalid"
 device_mail shell input keyevent BACK
 device_mail shell input keyevent HOME
 test "$failed" = 0
else exit 1;fi
