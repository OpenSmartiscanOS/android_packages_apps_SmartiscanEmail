"""Loopback-only IMAP, POP3 and SMTP fixtures. No credentials or messages logged."""
import email.policy
from email.message import EmailMessage
from email.parser import BytesParser
from pathlib import Path
import socketserver, ssl, threading, sys, time

root=Path(sys.argv[1])
tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
tls.load_cert_chain(root/'cert.pem', root/'key.pem')

def sample(i):
    m=EmailMessage(policy=email.policy.SMTP)
    m['From']='sender%d@example.invalid'%i
    m['To']='p412@example.invalid'
    m['Subject']=['中英文 Hello','Unread test'][i]
    m['Message-ID']='<fixture%d@example.invalid>'%i
    m['Date']='Sun, 27 Dec 2026 11:22:00 +0000'
    m.set_content('邮件测试 Hello %d'%i,cte='quoted-printable')
    if i==0:
        m.add_alternative('<b>中文 HTML body</b><script>document.write(123)</script><img src="https://example.invalid/tracking">',subtype='html')
        m.add_attachment(b'attachment text',maintype='text',subtype='plain',filename='hello.txt')
    return m.as_bytes()
messages=[sample(i) for i in range(2)]+[b'bad MIME']
flags={}
locations={1:'INBOX',2:'INBOX',3:'INBOX'}
(root/'sample.eml').write_bytes(messages[0])

class Session(socketserver.BaseRequestHandler):
    def handle(self):
        port=self.server.server_address[1];s=self.request;s.settimeout(20)
        def send(line): s.sendall(line.encode()+b'\r\n')
        def secure():
            nonlocal s
            s=tls.wrap_socket(s,server_side=True)
        def read():return f.readline(65537)
        try:
            if port in (19414,19415):
                if port==19415:secure()
                send('220 local');f=s.makefile('rb');secure_mode=port==19415
                while line:=read():
                    verb=line.split()[0].upper()
                    if verb==b'EHLO':send('250-local');send('250 AUTH PLAIN' if secure_mode else '250 STARTTLS')
                    elif verb==b'STARTTLS':
                        send('220 go');f.close();secure();secure_mode=True;f=s.makefile('rb')
                    elif not secure_mode:return
                    elif verb==b'AUTH':send('235 accepted')
                    elif verb in (b'MAIL',b'RCPT'):send('250 ok')
                    elif verb==b'DATA':
                        send('354 data');buf=bytearray()
                        while chunk:=read():
                            if chunk==b'.\r\n':break
                            buf+=chunk
                            if len(buf)>24000000:return
                        msg=BytesParser(policy=email.policy.default).parsebytes(buf)
                        if msg['Bcc'] or not msg['To']:send('554 invalid');continue
                        if not (root/'refused.once').exists():
                            (root/'refused.once').touch();send('451 temporary refusal');continue
                        with (root/'sent.txt').open('a') as log:print('accepted attachments',len(list(msg.iter_attachments())),file=log)
                        send('250 accepted')
                    elif verb==b'QUIT':break
                    else:send('502 unsupported')
            elif port in (19413,19416):
                if port==19413: secure()
                send('+OK ready');f=s.makefile('rb')
                if port==19416:
                    if read().strip()!=b'STLS':return
                    send('+OK');f.close();secure();f=s.makefile('rb')
                while line:=read():
                    verb=line.split()[0];send('+OK')
                    if verb==b'UIDL':send('1 demo');send('.')
                    if verb==b'RETR':s.sendall(messages[0]);send('.')
                    if verb==b'QUIT':break
            else:
                if port==19412:secure()
                send('* OK ready');f=s.makefile('rb')
                if port==19417:
                    tag,verb=read().decode().strip().split(' ',1)
                    if verb!='STARTTLS':return
                    send(tag+' OK go');f.close();secure();f=s.makefile('rb')
                while line:=read():
                    tag,cmd=line.decode().strip().split(' ',1)
                    if cmd=='AUTHENTICATE XOAUTH2':
                        send('+ ')
                        if not read().strip():return
                    if cmd.startswith('LIST '):send('* LIST () "/" "queue"');send('* LIST () "/" "INBOX"');send('* LIST () "/" "Work"')
                    if cmd.startswith('SELECT '):
                        box=cmd.split(' ',1)[1].strip('"');send('* OK [UIDVALIDITY 42] stable')
                    if cmd.startswith('UID STORE '):
                        n=int(cmd.split()[2]);flag=cmd.split('(')[1].rstrip(')');state=flags.setdefault(n,set())
                        (state.add if '+' in cmd else state.discard)(flag)
                    if cmd.startswith('UID MOVE '):
                        n=int(cmd.split()[2]);locations[n]=cmd.split(' ',3)[3].strip('"');send('* OK [COPYUID 42 %d %d] done'%(n,n))
                    if cmd=='UID FETCH 1:* (UID FLAGS RFC822.SIZE)':
                        for n,dest in locations.items():
                            if dest==box:send('* %d FETCH (UID %d FLAGS (%s) RFC822.SIZE %d)'%(n,n,' '.join(flags.get(n,[])),len(messages[n-1])))
                    elif cmd.startswith('UID FETCH '):
                        n=int(cmd.split()[2]);msg=messages[n-1];send('* %d FETCH (UID %d FLAGS () BODY[] {%d}'%(n,n,len(msg)));s.sendall(msg);send(')')
                    send(tag+' OK done')
                    if cmd=='LOGOUT':break
        except (OSError,ssl.SSLError):pass
        finally:s.close()

class Server(socketserver.ThreadingTCPServer):
    allow_reuse_address=True
    daemon_threads=True
servers=[Server(('127.0.0.1',p),Session) for p in range(19412,19418)]
for server in servers:threading.Thread(target=server.serve_forever,daemon=True).start()
print('ready',flush=True)
time.sleep(900)
