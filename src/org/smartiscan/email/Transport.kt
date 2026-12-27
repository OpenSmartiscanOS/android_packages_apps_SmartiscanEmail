package org.smartiscan.email

import java.io.*
import java.net.*
import javax.net.ssl.*
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.Base64

class Endpoint(val host:String,val port:Int,val upgrade:Boolean=false)
class Profile(val address:String,val secret:String,val incoming:Endpoint,val outgoing:Endpoint,
    val pop:Boolean=false,val oauth:Boolean=false,val anchor:ByteArray?=null,val name:String="",val note:String="")
fun preset(address:String):Pair<Endpoint,Endpoint>? {
    val domain=address.substringAfterLast('@').lowercase()
    val (i,o)=when(domain){
        "qq.com","163.com","126.com" -> "imap."+domain to "smtp."+domain
        "gmail.com","googlemail.com" -> "imap.gmail.com" to "smtp.gmail.com"
        "hotmail.com","live.com","outlook.com" -> "outlook.office365.com" to "smtp-mail.outlook.com"
        "icloud.com","me.com","mac.com" -> "imap.mail.me.com" to "smtp.mail.me.com"
        "yahoo.com" -> "imap.mail.yahoo.com" to "smtp.mail.yahoo.com"
        else -> return null
    }
    return Endpoint(i,993) to if(domain in listOf("qq.com","163.com","126.com")) Endpoint(o,465) else Endpoint(o,587,true)
}
private fun b64(s:String)=Base64.getEncoder().encodeToString(s.toByteArray())
private fun quote(s:String)="\""+s.replace("\\","\\\\").replace("\"","\\\"")+"\""
private class Channel(val e:Endpoint, val p:Profile):Closeable {
    private var sock=Socket()
    private lateinit var input:BufferedInputStream
    private lateinit var output:BufferedOutputStream
    private var budget=MAX_RAW*3
    private var seq=0
    override fun close()=sock.close()
    private fun streams(){input=sock.getInputStream().buffered();output=sock.getOutputStream().buffered()}
    private fun tls(){
        val factory=if(p.anchor==null) SSLSocketFactory.getDefault() as SSLSocketFactory else {
            val store=KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null);setCertificateEntry("mail",CertificateFactory.getInstance("X.509").generateCertificate(p.anchor.inputStream())) }
            val tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
            SSLContext.getInstance("TLS").apply { init(null,tm.trustManagers,null) }.socketFactory
        }
        val s=factory.createSocket(sock,e.host,e.port,true) as SSLSocket
        s.sslParameters=s.sslParameters.apply { endpointIdentificationAlgorithm="HTTPS" }
        s.enabledProtocols=s.supportedProtocols.filter { it=="TLSv1.2" || it=="TLSv1.3" }.toTypedArray()
        s.startHandshake();sock=s;streams()
    }
    fun connect(){
        require(e.host.length in 1..253 && e.port in 1..65535 && p.secret.isNotEmpty() && p.secret.length<=16384)
        sock.soTimeout=15000;sock.connect(InetSocketAddress(e.host,e.port),12000)
        if(e.upgrade)streams() else tls()
    }
    private fun send(s:String){require('\n' !in s && '\r' !in s && s.length<=32768);output.write((s+"\r\n").toByteArray());output.flush()}
    private fun line():String {
        val bytes=ByteArrayOutputStream()
        while(bytes.size()<65536 && budget-- > 0){val b=input.read();if(b<0)throw EOFException();if(b==10)return bytes.toString("UTF-8").removeSuffix("\r");bytes.write(b)}
        throw IOException()
    }
    private fun auth()=b64("user="+p.address+"\u0001auth=Bearer "+p.secret+"\u0001\u0001")
    fun smtp(m:Letter?,raw:ByteArray?){
        fun expect(code:Int):String {
            val result=StringBuilder()
            repeat(64){val r=line();check(r.take(3).toIntOrNull()==code);result.appendLine(r);if(r.getOrNull(3)!='-')return result.toString()};throw IOException()
        }
        expect(220);send("EHLO [127.0.0.1]");var caps=expect(250)
        if(e.upgrade){send("STARTTLS");expect(220);tls();send("EHLO [127.0.0.1]");caps=expect(250)}
        when {
            p.oauth -> send("AUTH XOAUTH2 "+auth())
            caps.contains("PLAIN",true) -> send("AUTH PLAIN "+b64("\u0000"+p.address+"\u0000"+p.secret))
            else -> {send("AUTH LOGIN");expect(334);send(b64(p.address));expect(334);send(b64(p.secret))}
        }
        expect(235)
        if(m!=null && raw!=null){
            val list=addresses(listOf(m.to,m.cc,m.bcc).joinToString(",")).distinct();require(list.isNotEmpty())
            send("MAIL FROM:<"+p.address+">");expect(250)
            list.forEach { send("RCPT TO:<"+it+">");expect(250) }
            send("DATA");expect(354)
            // Outgoing bodies and attachments use Base64, so no line begins with a dot.
            output.write(raw);send(".");expect(250)
        }
        runCatching { send("QUIT") }
    }
    private fun pop(cmd:String){send(cmd);check(line().startsWith("+OK"))}
    fun pop(known:(String)->Boolean,accept:(String,ByteArray,Int)->Unit){
        check(line().startsWith("+OK"));if(e.upgrade){pop("STLS");tls()}
        if(p.oauth)pop("AUTH XOAUTH2 "+auth())else {pop("USER "+p.address);pop("PASS "+p.secret)}
        pop("UIDL");val ids=ArrayList<Pair<Int,String>>()
        while(true){val s=line();if(s==".")break;require(ids.size<50000 && s.length<=160);ids+=s.substringBefore(' ').toInt() to s.substringAfter(' ')}
        for((num,id) in ids.asReversed().filterNot { known(it.second) }.take(20).reversed()){
            pop("RETR "+num);val bytes=ByteArrayOutputStream()
            while(true){val s=line();if(s==".")break;bytes.write(s.removePrefix(".").toByteArray());bytes.write(13);bytes.write(10);require(bytes.size()<=MAX_RAW)}
            accept(id,bytes.toByteArray(),0)
        };pop("QUIT")
    }
    private fun command(cmd:String,onLine:(String)->Unit={}){
        val tag="A"+(++seq);send(tag+" "+cmd)
        repeat(50000){val r=line();if(r.startsWith(tag+" ")){check(r.startsWith(tag+" OK",true));return};onLine(r)};throw IOException()
    }
    fun imap(folder:String,known:(String)->Boolean,accept:(String,ByteArray,Int)->Unit,boxes:(List<String>)->Unit){
        check(line().startsWith("* OK",true));if(e.upgrade){command("STARTTLS");tls()}
        command(if(p.oauth)"AUTHENTICATE XOAUTH2 "+auth() else "LOGIN "+quote(p.address)+" "+quote(p.secret))
        val list=mutableListOf<String>()
        command("LIST \"\" \"*\""){r->if(r.startsWith("* LIST ",true)&&list.size<128&&!r.contains("\\Noselect",true)){
            val box=r.substringAfter(") ").substringAfter(' ').removeSurrounding("\"");if(box.length in 1..255)list+=box
        }};boxes(list)
        var validity="0"
        command("SELECT "+quote(folder)){r->if(r.contains("[UIDVALIDITY "))validity=r.substringAfter("[UIDVALIDITY ").substringBefore(']').toLong().toString()}
        val ids=mutableListOf<Long>()
        command("UID SEARCH ALL"){r->if(r.startsWith("* SEARCH "))ids+=r.drop(9).split(' ').mapNotNull { it.toLongOrNull() }}
        for(uid in ids.asReversed().filterNot { known(validity+":"+it) }.take(20).reversed()){
            var data:ByteArray?=null;var flags=0
            command("UID FETCH "+uid+" (UID FLAGS BODY.PEEK[])"){r->
                if(r.contains("\\Seen",true))flags=flags or 1
                if(r.contains("\\Flagged",true))flags=flags or 2
                if(r.endsWith('}')){val n=Wire.literal(r.toByteArray());require(n in 1..budget);budget-=n;data=input.readNBytes(n).also { check(it.size==n) }}
            };data?.let { accept(validity+":"+uid,it,flags) }
        }
        runCatching {send("Z LOGOUT")}
    }
}
object Transport {
    fun send(profile:Profile,m:Letter?=null,raw:ByteArray?=null)=Channel(profile.outgoing,profile).use { it.connect();it.smtp(m,raw) }
    fun pull(profile:Profile,folder:String,known:(String)->Boolean,accept:(String,ByteArray,Int)->Unit,boxes:(List<String>)->Unit)=Channel(profile.incoming,profile).use {
        it.connect();if(profile.pop)it.pop(known,accept) else it.imap(folder,known,accept,boxes)
    }
}
