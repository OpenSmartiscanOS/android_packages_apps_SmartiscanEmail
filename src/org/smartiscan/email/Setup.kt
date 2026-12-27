package org.smartiscan.email

import android.text.*
import android.view.*
import android.widget.*
import org.smartiscan.ui.widget.*
import org.smartiscan.ui.widget.ListItem.GroupPosition.*
import org.smartiscan.ui.app.AlertDialog

private val providers=linkedMapOf("google" to "谷歌邮箱","exchange" to "Exchange邮箱","126" to "126邮箱","163" to "163邮箱","qq" to "QQ邮箱","yahoo" to "雅虎邮箱","outlook" to "Outlook邮箱","other" to "其他邮箱")
fun MailActivity.welcome(){
    page("添加账户",if(users.isEmpty())null else ({inbox()}))
    providers.entries.forEachIndexed { i,(key,title)->
        val item=ListItemText(this);item.setArrowVisible(false);item.contentDescription=title
        item.groupPosition=when(i){0->TOP;7->BOTTOM;else->MIDDLE}
        val logo=label(title,45f,0xff666666.toInt());logo.gravity=Gravity.CENTER;logo.isDuplicateParentStateEnabled=true
        item.addView(logo,RelativeLayout.LayoutParams(-2,-2).apply{addRule(RelativeLayout.CENTER_IN_PARENT)})
        if(i<7)bind {
            val art=theme.getDrawable("app.email.account_"+key);logo.text=if(art==null)title else "";logo.background=art;logo.setPadding(0,0,0,0)
        }
        item.setOnClickListener {
            if(key=="exchange")AlertDialog.Builder(this).setTitle(title).setMessage("暂不支持 Exchange 同步，可通过其他邮箱配置 IMAP。").setPositiveButton("确定",null).show()
            else basics(key,title)
        };append(item,if(i==7)200 else 193,30,if(i==0)35 else 0)
    }
}
fun MailActivity.field(hint:String,initial:String="",secret:Boolean=false):TextField {
    val field=TextField(this);field.hint=hint;field.setSingleLine();field.isSaveEnabled=false;field.filters=arrayOf(InputFilter.LengthFilter(512));field.setText(initial)
    if(secret)field.inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    append(field,115,30,15);return field
}
private fun MailActivity.basics(key:String,title:String){
    page(title){welcome()}
    fun entry(label:String,i:Int):TextField {
        val line=horizontal();val e=TextField(this);e.setSingleLine();e.isSaveEnabled=false;e.filters=arrayOf(InputFilter.LengthFilter(254));e.background=null;e.setPadding(0,0,0,0)
        val keyName=when(i){0->"top";3->"bottom";else->"mid"}
        bind {line.background=theme.getDrawable("widget.list.bg."+keyName);if(line.background==null)line.setBackgroundColor(-1);line.setPadding(px(45),0,px(30),0)}
        line.addView(label(label,30f,0xff999999.toInt()),px(120),-1);line.addView(e,LinearLayout.LayoutParams(0,-1,1f))
        if(i==0)e.inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        if(i==1){e.inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            line.addView(label("︶",45f,0xffaaaaaa.toInt()).apply{gravity=Gravity.CENTER;contentDescription="显示或隐藏密码";setOnClickListener {
                e.transformationMethod=if(e.transformationMethod==null)android.text.method.PasswordTransformationMethod.getInstance() else null;e.setSelection(e.length())
            }},px(55),-1)}
        append(line,if(i==3)112 else 110,30,if(i==0)35 else 0);return e
    }
    val email=entry("邮箱",0);val password=entry("密码",1);val name=entry("姓名",2);val note=entry("备注",3)
    val suffix=when(key){"google"->"gmail.com";"other"->"";else->key+".com"}
    fun address():String? {val text=email.text.toString().trim();return runCatching{addresses(if('@' in text)text else text+"@"+suffix).single()}.getOrNull()}
    fun proceed(manual:Boolean,oauth:String?=null){
        val user=address()?:return tip("请输入正确的邮箱地址")
        val secret=oauth?:password.text.toString();if(secret.isBlank())return tip("请输入密码或授权码")
        val defaults=preset(user);val host=user.substringAfter('@')
        val p=Profile(user,secret,defaults?.first?:Endpoint("imap."+host,993),defaults?.second?:Endpoint("smtp."+host,465),oauth=oauth!=null,name=name.text.toString(),note=note.text.toString())
        if(manual||defaults==null)servers(p,key,title)else verify(p)
    }
    val next=action("下一步"){proceed(false)};next.isEnabled=false
    fun enable(){next.isEnabled=address()!=null && password.length()>0}
    email.changed{enable()};password.changed{enable()}
    row("手动设置"){proceed(true)}.also{(it.layoutParams as LinearLayout.LayoutParams).topMargin=px(35)}
    if(key=="google"||key=="outlook")row("使用浏览器授权"){
        val a=address()?:return@row tip("请先输入邮箱地址")
        ask("OAuth 客户端 ID"){id->runCatching{OAuth.begin(this,a,id){r->mainExecutor.execute{if(!isDestroyed && address()==a)r.fold({proceed(false,it)},{tip("授权未完成")})}}}.onFailure{tip("请检查浏览器和授权配置")}}
    }
    email.requestFocus();email.postDelayed({if(email.isAttachedToWindow)email.windowInsetsController?.show(WindowInsets.Type.ime())},220)
}
private fun MailActivity.servers(p:Profile,key:String,title:String){
    page("服务器设置"){basics(key,title)};var pop=false;var anchor:ByteArray?=null
    val incoming=field("收件服务器",p.incoming.host);val port=field("端口",p.incoming.port.toString())
    val protocol=row("账户类型","IMAP"){};column.removeView(protocol);column.addView(protocol,0)
    protocol.setOnClickListener {choose("账户类型",listOf("IMAP","POP3")){i->pop=i==1;protocol.setSubtitle(if(pop)"POP3" else "IMAP");port.setText(if(pop)"995" else "993");incoming.setText((if(pop)"pop." else "imap.")+p.address.substringAfter('@'))}}
    fun security(initial:Boolean,field:TextField,receive:Boolean):()->Boolean {
        var upgrade=initial;val modes=listOf("SSL/TLS","STARTTLS");val view=row("安全类型",modes[if(initial)1 else 0]){}
        view.setOnClickListener{choose("安全类型",modes){i->upgrade=i==1;view.setSubtitle(modes[i]);field.setText(when { !receive->if(upgrade)"587" else "465";pop->if(upgrade)"110" else "995";else->if(upgrade)"143" else "993" })}}
        return {upgrade}
    }
    val startIn=security(p.incoming.upgrade,port,true);val outgoing=field("发件服务器",p.outgoing.host);val smtp=field("端口",p.outgoing.port.toString());val startOut=security(p.outgoing.upgrade,smtp,false)
    val trust=row("指定服务器证书","系统默认"){}
    trust.setOnClickListener {pickFiles {uris->work(task={readUri(uris.first(),65536)}){cert->
        val digest=java.security.MessageDigest.getInstance("SHA-256").digest(cert).joinToString(":"){"%02X".format(it)}
        AlertDialog.Builder(this).setTitle("仅为此账户信任证书？").setMessage("请核实 SHA-256 指纹\n"+digest).setNegativeButton("取消",null).setPositiveButton("确认"){_,_->anchor=cert;trust.setSubtitle("已指定")}.show()
    }}}
    action("下一步"){
        fun endpoint(host:TextView,port:TextView,upgrade:Boolean)=Endpoint(host.text.toString().trim(),port.text.toString().toInt(),upgrade)
        runCatching{verify(Profile(p.address,p.secret,endpoint(incoming,port,startIn()),endpoint(outgoing,smtp,startOut()),pop,false,anchor,p.name,p.note))}.onFailure{tip("请检查端口")}
    }
}
private fun MailActivity.verify(p:Profile){
    val currentPage=root;currentPage.isEnabled=false;bar.setTitle("正在验证账户…")
    work(network,fail={currentPage.isEnabled=true;bar.setTitle("添加账户");tip(if(p.address.endsWith("@qq.com"))"请开启邮箱服务并使用 QQ 邮箱授权码" else "验证失败，请检查账号、证书和服务器设置")},task={
        val active=OAuth.active(store,0,p);Transport.send(active);Transport.pull(active,INBOX,{true},{_,_,_->},{})
        check(!isFinishing && currentPage.isAttachedToWindow)
        val id=store.register(p);SyncJob.schedule(this,store.users().first{it.id==id});id
    }){id->added(id)}
}
