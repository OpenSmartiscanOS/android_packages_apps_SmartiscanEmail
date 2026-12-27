package org.smartiscan.email.tests

import android.app.Instrumentation
import android.os.Bundle
import org.smartiscan.email.*
import java.util.Base64
import java.util.UUID

/** Local synthetic accounts only. Never enumerate or modify real mailbox contents. */
class Runner:Instrumentation(){
    private lateinit var args:Bundle
    override fun onCreate(arguments:Bundle){args=arguments;start()}
    override fun onStart(){
        val output=Bundle();var stage="start"
        try {
            val store=Store.get(targetContext);val addr="p412@example.invalid"
            val existing=store.users().find{it.address==addr}
            if(args.getString("mode")=="cleanup"){
                if(existing!=null && existing.note=="P412 fixture")store.remove(existing)
            }else {
                require(existing==null);stage="MIME"
                val m=Letter(addr,addr,subject="中英文 test",plain="正文",files=listOf(Attachment("文档.txt","text/plain",byteArrayOf(1,2,3))),bcc="private@example.invalid")
                val raw=Wire.compose(m);check(!String(raw).contains(m.bcc));val parsed=Wire.parse(raw);check(parsed.subject==m.subject&&parsed.plain==m.plain&&parsed.files.single().bytes.contentEquals(byteArrayOf(1,2,3)))
                val trust=Base64.getDecoder().decode(args.getString("cert"));val password=UUID.randomUUID().toString()
                fun profile(pop:Boolean=false,anchor:ByteArray?=trust)=Profile(addr,password,Endpoint("127.0.0.1",if(pop)19413 else 19412),Endpoint("127.0.0.1",19414,true),pop,false,anchor,note="P412 fixture")
                stage="untrusted TLS";check(runCatching{Transport.send(profile(anchor=null))}.exceptionOrNull() is javax.net.ssl.SSLException)
                stage="POP3";var n=0;Transport.pull(profile(true),INBOX,{false},{_,data,_->Wire.parse(data);n++},{ });check(n>0)
                stage="SMTP STARTTLS";Transport.send(profile());stage="register";val id=store.register(profile());check(store.profile(id).secret==password)
                stage="IMAP";store.sync(id);store.sync(id);val rows=store.rows(id,INBOX);check(rows.size==2);val mail=Wire.parse(store.raw(rows.last().id).first);check(mail.html.isNotEmpty() && mail.files.isNotEmpty())
                stage="draft";val d=store.save(id,"draft",m,raw);store.save(id,"queue",m,raw,replace=d);store.sync(id);check(store.rows(id,"sent").size==1)
                stage="star";store.flags(rows[0].id,2,true);check(store.rows(id,"starred").size==1);store.flags(rows[0].id,2,false)
                stage="trash";store.move(rows[0].id,"trash");check(store.rows(id,"trash").size==1);store.move(rows[0].id,INBOX)
                stage="blocked";store.listChange(id,"blocked",rows[0].sender,true);check(store.rows(id,"blocked").isNotEmpty());store.listChange(id,"blocked",rows[0].sender,false)
            };output.putString("result","PASS");finish(-1,output)
        }catch(e:Throwable){output.putString("result","FAIL "+stage+" "+e.javaClass.simpleName+" "+e.stackTrace.take(3).joinToString());finish(0,output)}
    }
}
