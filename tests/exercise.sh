#!/usr/bin/env bash
set -euo pipefail
[[ ${SMARTISCAN_A11_LOCK_HELD:-0} == 1 && ${EMU_PROFILE:-} == a11 && $PWD == /tmp/p412-mail.* ]]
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
function mail_control(){
 local tmp="/data/local/tmp/p412-ctrl-$$-$RANDOM.xml"
 device_mail shell "uiautomator dump $tmp >/dev/null && cat $tmp;rm -f $tmp" |python3 -c 'import xml.etree.ElementTree as ET,re,sys
for n in ET.fromstring(sys.stdin.read()).iter("node"):
 if n.get("package")=="org.smartiscan.email" and sys.argv[1] in (n.get("content-desc"),n.get("text")):
  x,y,r,b=map(int,re.findall(r"[0-9]+",n.get("bounds")))
  print((x+r)//2,(y+b)//2);break' "$1"
}
function tap_mail_label(){
 local x y
 if read -r x y < <(mail_control "$1"); then
  device_mail shell input tap "$x" "$y";sleep 1
 else echo "missing target: $1";failed=1;fi
}
function mail_gesture(){
 local name=$1
 shift
 focus_mail
 device_mail shell input swipe "$@" 650 &
 local motion=$!
 for i in 0 1 2 3 4 5 6; do
   local before=$(date +%s%N)
   device_mail exec-out screencap -p > "$name-$i.png"
   echo "$i $before $(date +%s%N)" >> "$name-frames.txt"
 done
 wait "$motion"
 snap_mail "$name"
}
function test_mode(){
 device_mail shell am instrument -w -e mode "$1" "$A.tests/.Runner" |tee "$1.txt"
 grep -q result=PASS "$1.txt"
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
trap - ERR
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
trap 'echo "mail exercise stopped at line $LINENO"' ERR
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
 mail_gesture swipe 830 340 340 340
 assert_mail_page 静音
 device_mail shell input keyevent BACK;sleep 1
 mail_gesture right 197 340 952 340
 assert_mail_page 标为已读 回复 移动 标注旗标 删除
 device_mail shell input keyevent BACK;sleep 1;focus_mail
 device_mail shell input tap 440 570;sleep 1;snap_mail detail
 assert_mail_page 标为未读 回复 转发 hello.txt 添加任务 大爆炸
 sleep 2;snap_mail rendered
 assert_mail_page "中文 HTML body"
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
 assert_mail_page 定时发送
 device_mail exec-out screencap -p >longpress.png
 device_mail shell input tap 1020 293;sleep 1

 assert_mail_page 'package="org.smartiscan.email"' 定时发送 日期 小时 分钟 完成 取消
 device_mail exec-out screencap -p >timer.png
 if read -r x y < <(mail_control 日期); then
   device_mail shell input swipe "$x" "$y" "$x" "$((y-150))" 480;sleep 2
   if read -r x y < <(mail_control 完成);then device_mail shell input tap "$x" "$y";sleep 1;fi
   if read -r x y < <(mail_control 取消定时);then
     snap_mail scheduled
     device_mail shell input tap "$x" "$y";sleep 1
   else failed=1;device_mail shell input keyevent BACK;sleep 1;fi
 else failed=1;device_mail shell input keyevent BACK;sleep 1;fi
 focus_mail
 assert_mail_page 添加附件 发送
 device_mail shell "am start -W -n $A/.MailActivity -a android.intent.action.SENDTO -d mailto:fixture@example.invalid --es android.intent.extra.SUBJECT Calendar" >/dev/null;snap_mail mailto
 assert_mail_page fixture@example.invalid Calendar
 sleep 3;test_mode draft
 device_mail shell "am force-stop $A; am start -W -n $A/.MailActivity" >/dev/null;sleep 1;device_mail shell input tap 60 180;snap_mail settings
 assert_mail_page 添加账户 自动刷新频率
 for page in vip:752 blocked:900 badges:1880;do
   device_mail shell input tap 430 "${page#*:}";snap_mail "${page%:*}"
   case $page in vip*)assert_mail_page 暂未设置重要联系人;;blocked*)assert_mail_page 暂未添加屏蔽的联系人;;badges*)assert_mail_page 所有账户;;esac
   device_mail shell input keyevent BACK;sleep 1;focus_mail
 done
 device_mail shell input tap 430 415;snap_mail account
 assert_mail_page 姓名 备注 邮件签名 邮件服务器 删除此账户
 device_mail shell input tap 430 1120;snap_mail server
 assert_mail_page 接收服务器 服务器与密码
 device_mail shell "am force-stop $A; am start -W -n $A/.MailActivity" >/dev/null;sleep 1;focus_mail
 device_mail shell input tap 440 570;sleep 2;focus_mail
 tap_mail_label 更多
 tap_mail_label 快速回复
 tap_mail_label 测试回复内容
 snap_mail quick
 assert_mail_page 测试回复内容 sender0@example.invalid 回复：
 tap_mail_label 保存草稿并折叠邮件
 assert_mail_page 邮件菜单 写邮件
 test -f refused.once
 cat sent.txt
 test "$(wc -l < sent.txt)" = 4
 test "$(awk '{print $3}' sent.txt | paste -sd, -)" = 1,0,1,1
 for mode in eml one share calendar;do
  device_mail shell "am force-stop $A.tests; am force-stop $A; am start -W -n $A.tests/.SampleSender --es case $mode"
  sleep 1;snap_mail "$mode"
  case $mode in
   eml)
    assert_mail_page 展开发件人 展开收件人 本地邮件正文
    tap_mail_label 展开发件人
    tap_mail_label 展开收件人
    snap_mail participants
    assert_mail_page 收起发件人 收起收件人 author@example.invalid other@example.invalid
    ;;
   one) assert_mail_page sample.eml;;
   share) assert_mail_page sample.eml notes.txt;;
   calendar) assert_mail_page guest@example.invalid team@example.invalid 日历会议 会议正文;;
  esac
  device_mail shell 'dumpsys window displays | grep mCurrentFocus | head -1'|grep -q "$(if [[ $mode == eml ]];then echo EmlViewerActivity;else echo MailActivity;fi)"
 done
 device_mail shell "content query --uri content://org.smartiscan.email.search/messages 2>&1 |grep -Ei 'SecurityException|Permission Denial' >/dev/null" || failed=1
 device_mail shell "am start -W -n org.smartiscan.search/.SearchActivity" >/dev/null
 sleep 2
 device_mail shell 'dumpsys window displays|grep mCurrentFocus|head -1'|grep -q org.smartiscan.search
 device_mail shell input text sender0
 sleep 3;device_mail exec-out screencap -p >search.png
 assert_mail_page "中英文 Hello" "sender0@example.invalid"
 # A real result click persists search history. Exercise the same explicit intent in isolation.
 device_mail shell input keyevent HOME
 test_mode detail
 test_mode second
 device_mail shell "am start -W -n $A/.MailActivity" >/dev/null;sleep 1;focus_mail
 device_mail shell input tap 115 2190;snap_mail accounts
 assert_mail_page "P412 fixture B"
 device_mail shell input tap 440 1045;snap_mail switched
 assert_mail_page "P412 fixture B" 写邮件
 device_mail shell input tap 545 2190;snap_mail multi-from
 assert_mail_page "p412-b@example.invalid" 切换发件人
 test "$(wc -l < sent.txt)" = 4
 device_mail shell "am force-stop $A;am start -W -n $A/.MailActivity -a android.intent.action.MAIN";sleep 2;focus_mail
 device_mail shell input tap 440 570;sleep 2;focus_mail
 tap_mail_label 添加任务;sleep 2
 device_mail shell 'dumpsys window displays|grep mCurrentFocus|head -1' |tee task-focus.txt
 if grep -q org.smartiscan.calendar task-focus.txt;then
  assert_mail_page "中英文 Hello" 取消 完成
  # The first BACK closes the editor dialog or keyboard. Leave the Calendar task intact.
  device_mail shell input keyevent BACK;sleep 1
 else failed=1;fi
 device_mail shell input keyevent HOME
 test "$failed" = 0
else exit 1;fi
