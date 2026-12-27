package org.smartiscan.email

import android.graphics.BitmapFactory
import android.view.*
import android.webkit.*
import android.widget.*
import java.io.ByteArrayInputStream

private fun MailActivity.preview(f:Attachment,backToMessage:()->Unit){
    val image=f.type.startsWith("image/")
    if(!image && !f.type.startsWith("text/"))return tip("请保存后使用对应应用打开")
    page(f.name,backToMessage)
    if(image)work(task={
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeByteArray(f.bytes,0,f.bytes.size,bounds)
        require(bounds.outWidth in 1..4096 && bounds.outHeight in 1..4096)
        requireNotNull(BitmapFactory.decodeByteArray(f.bytes,0,f.bytes.size))
    }){b->append(ImageView(this).apply{setImageBitmap(b);adjustViewBounds=true})}
    else append(label(String(f.bytes,0,minOf(65536,f.bytes.size),Charsets.UTF_8)))
}
fun MailActivity.detail(m:Letter,row:Row?){
    page("邮件"){if(row==null)finish()else inbox()};column.setBackgroundColor(-1);column.isFocusableInTouchMode=true;column.requestFocus()
    append(label(m.subject.ifEmpty{"(无主题)"},50f),-2,40,38)
    val from=label(m.from,40f);append(from,-2,40,25)
    val more=label("收件人："+m.to+if(m.cc.isBlank())"" else "\n抄送："+m.cc,32f);append(more,-2,40,15);more.visibility=View.GONE
    from.setOnClickListener{more.visibility=if(more.visibility==View.GONE)View.VISIBLE else View.GONE}
    append(label(m.date,30f,0xff777777.toInt()),-2,40,15)
    m.files.forEach {file->row(file.name,file.bytes.size.toString()+" B"){
        choose("附件",listOf("预览","保存附件")){i->if(i==0)preview(file){detail(m,row)} else pickFiles(file.name){uris->work(task={requireNotNull(contentResolver.openOutputStream(uris.first(),"w")).use{it.write(file.bytes)}}){tip("附件已保存")}}}
    }}
    if(m.html.isBlank())append(label(m.plain).apply{setTextIsSelectable(true)},-2,40,40) else {
        val web=WebView(this);web.isFocusable=false;web.isFocusableInTouchMode=false;web.settings.apply {
            javaScriptEnabled=false;allowFileAccess=false;allowContentAccess=false;blockNetworkLoads=true
            blockNetworkImage=true;domStorageEnabled=false;cacheMode=WebSettings.LOAD_NO_CACHE
            mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW;setSupportMultipleWindows(false)
        }
        web.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest)=true
            override fun shouldInterceptRequest(v:WebView,r:WebResourceRequest)=WebResourceResponse("text/plain","UTF-8",ByteArrayInputStream(byteArrayOf()))
        }
        val policy="<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'; form-action 'none'; base-uri 'none'; frame-src 'none'\">"
        web.loadDataWithBaseURL(null,policy+m.html,"text/html","UTF-8",null);append(web,-2,25,35)
        val content=column;val viewer=scroll;viewer.post{viewer.scrollTo(0,0)}
        leave={content.removeView(web);web.stopLoading();web.destroy()}
    }
    if(row==null)return
    val screen=root;val a=row.account;val id=row.id
    action(if(row.flags and 2==0)"星标" else "取消星标"){work(task={store.flags(id,2,row.flags and 2==0)}){if(root===screen)open(row.copy(flags=row.flags xor 2))}}
    val tools=horizontal();root.addView(tools,-1,px(120))
    fun tool(n:String,d:String,f:()->Unit){tools.addView(icon(n,d,f),LinearLayout.LayoutParams(0,-1,1f))}
    fun reply(all:Boolean=false,forward:Boolean=false,quick:String=""){
        val to=if(forward)"" else m.reply.ifBlank{m.from}
        val cc=if(all)runCatching{addresses(m.to+","+m.cc).filterNot{it.equals(user.address,true)||to.contains(it,true)}.distinct().joinToString(", ")}.getOrDefault("")else ""
        val content=if(m.plain.isNotBlank())m.plain else m.html.replace(Regex("<[^>]{0,500}>"),"")
        compose(Letter(to=to,cc=cc,subject=(if(forward)"转发：" else "回复：")+m.subject,parent=if(forward)"" else m.mid,
            plain=quick+"\n\n"+m.from+"：\n> "+content.take(100000).replace("\n","\n> "),files=if(forward)m.files else emptyList()),origin=row,flag=if(forward)8 else 4)
    }
    tool("ic_tool_reply","回复"){reply()};tool("ic_tool_reply_all","全部回复"){reply(all=true)};tool("ic_tool_forward","转发"){reply(forward=true)}
    tool("ic_delete","删除"){work(task={store.move(id,"trash")}){inbox()}}
    tool("ic_tool_more","更多"){choose("更多",listOf("快速回复","添加重要联系人","屏蔽发件人","标为未读")){i->when(i){
        0->templates{reply(quick=it)};1,2->work(task={store.listChange(a,if(i==1)"vip" else "blocked",m.from,true)}){inbox()}
        else->work(task={store.flags(id,1,false)}){inbox()}
    }}}
}
