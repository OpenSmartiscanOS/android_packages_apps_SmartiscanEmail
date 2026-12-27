package org.smartiscan.email

import android.app.job.JobScheduler
import android.view.*
import android.widget.*
import org.smartiscan.ui.widget.*
import org.smartiscan.ui.app.AlertDialog
import org.smartiscan.ui.widget.ListItem.GroupPosition.SINGLE
import kotlin.math.abs

fun MailActivity.openResult(id:Long){
    work(task={store.db.rawQuery("SELECT account,folder FROM messages WHERE id=? AND folder NOT IN ('blocked','trash','draft','queue')",arrayOf(id.toString())).use{c->check(c.moveToFirst());val a=c.getLong(0);val f=c.getString(1);store.rows(a,f).first{it.id==id}}}){r->current=r.account;folder=r.folder;open(r)}
}
fun MailActivity.open(r:Row){
    work(task={val (raw,bcc)=store.raw(r.id);val m=Wire.parse(raw);store.flags(r.id,1,true);m to bcc}){(m,bcc)->
        if(r.folder=="draft")compose(m,r.id,bcc) else detail(m,r)
    }
}
private fun MailActivity.transfer(ids:List<Long>){
    val options=(listOf(INBOX,"trash")+user.boxes).distinct().filterNot { it==folder || it in listOf("queue","draft") }
    choose("移动到",options.map{folders[it]?:it}){i->work(task={ids.forEach{store.move(it,options[i])}}){inbox()}}
}
fun MailActivity.inbox(){
    if(current==0L){welcome();return}
    val a=current;val box=folder;val q=query
    val selected=mutableSetOf<Long>()
    page(folders[box]?:box){when {selected.isNotEmpty()->inbox();query.isNotEmpty()->{query="";inbox()};folder!=INBOX->{folder=INBOX;inbox()};else->finish()}}
    val page=root
    fun refresh(){
        bar.setTitle("正在同步…")
        work(network,{if(root===page){tip("同步失败，请检查网络和账户设置");inbox()}},{store.sync(a,if(box in user.boxes)box else INBOX)}){if(root===page)inbox()}
    }
    fun drawer(){
        val titles=users.map { (if(it.id==current)"✓ " else "")+it.note.ifBlank { it.address } }
        val keys=(folders.keys+user.boxes).distinct()
        choose("邮箱",titles+keys.map{folders[it]?:it}+listOf("添加账户","设置")){i->
            query="";when {
                i<users.size->{current=users[i].id;folder=INBOX;inbox()}
                i<users.size+keys.size->{folder=keys[i-users.size];inbox();if(folder in user.boxes)refreshBox(a,folder)}
                i==users.size+keys.size->welcome();else->settings()
            }
        }
    }
    bar.removeAllLeftViews();bar.addLeftView(icon("ic_tool_options","邮箱",::drawer));action("编辑"){run {if(selected.isNotEmpty()){inbox()}else{bar.setTitle("选择邮件");column.tag=true}}}
    val bottom=horizontal();bottom.setBackgroundColor(-1);root.addView(bottom,-1,px(120))
    fun tools(){
        bottom.removeAllViews()
        fun tool(key:String,desc:String,go:()->Unit){bottom.addView(icon(key,desc,go),LinearLayout.LayoutParams(0,-1,1f))}
        if(selected.isEmpty()){
            tool("ic_tool_refresh","刷新",::refresh);tool("ic_folder","文件夹",::drawer)
            tool("ic_tool_creat","写邮件"){compose(Letter())};tool("ic_tool_more","搜索"){ask("搜索邮件",query){query=it;inbox()}}
            tool("ic_tool_options","设置"){settings()}
        }else{
            bar.setTitle("已选择 "+selected.size+" 封")
            tool("ic_tool_mark_as_read","标记"){choose("标记",listOf("已读","未读","星标","取消星标")){i->work(task={selected.toList().forEach{store.flags(it,if(i<2)1 else 2,i%2==0)}}){inbox()}}}
            tool("ic_folder","移动"){transfer(selected.toList())}
            tool("ic_delete","删除"){work(task={selected.toList().forEach{store.move(it,"trash")}}){inbox()}}
        }
    };tools()
    var start=0f;var initial=0f;var atTop=false
    scroll.setOnTouchListener {_,event->when(event.actionMasked){
        MotionEvent.ACTION_DOWN->{initial=event.rawX;start=event.rawY;atTop=scroll.scrollY==0}
        MotionEvent.ACTION_UP->{if(atTop&&event.rawY-start>px(180))refresh() else if(initial<px(90)&&event.rawX-initial>px(190))drawer()}
    };false}
    work(task={store.rows(a,box,q)}){rows->
        if(root!==page)return@work
        if(rows.isEmpty())append(label(if(q.isBlank())"没有邮件" else "没有搜索结果",40f,0xff999999.toInt()).apply{gravity=Gravity.CENTER},250,30,350)
        val byId=rows.filter{it.mid.isNotBlank()}.associateBy{it.mid}
        val conversations=rows.groupBy {msg->var parent=msg;repeat(16){parent=byId[parent.parent]?:parent};parent.id}
        conversations.values.forEach {thread->
            val r=thread.first();val unread=thread.any{it.flags and 1==0}
            val line=horizontal();line.setBackgroundColor(-1);val mark=ImageView(this);line.addView(mark,px(70),px(90))
            fun update(){mark.setImageDrawable(if(selected.contains(r.id))getDrawable(android.R.drawable.checkbox_on_background) else if(unread)theme.getDrawable("app.email.ic_unread") else null)};bind{update()}
            val body=vertical();line.addView(body,LinearLayout.LayoutParams(0,-2,1f))
            val title=horizontal();val name=label(r.sender+if(thread.size>1)" ("+thread.size+")" else "",42.5f);name.setSingleLine();title.addView(name,LinearLayout.LayoutParams(0,-2,1f))
            title.addView(label(r.date.take(16),30f,0xff888888.toInt()));body.addView(title)
            val subject=horizontal();val t=label(r.title.ifBlank{"(无主题)"});t.setSingleLine();subject.addView(t,LinearLayout.LayoutParams(0,-2,1f))
            if(r.attached)subject.addView(icon("ic_cell_attachment","附件"){open(r)},px(50),px(50))
            if(r.flags and 12!=0)subject.addView(icon(if(r.flags and 4!=0)"ic_list_reply" else "ic_list_forward","已处理"){open(r)},px(50),px(50))
            body.addView(subject);body.addView(label(r.snippet,35f,0xff888888.toInt()).apply{setSingleLine()})
            line.addView(icon(if(r.flags and 2!=0)"ic_cell_favorite" else "ic_tool_unfavorite","星标"){work(task={store.flags(r.id,2,r.flags and 2==0)}){inbox()}},px(100),px(90))
            fun select(){if(!selected.add(r.id))selected.remove(r.id);update();tools()}
            line.setOnLongClickListener {select();true}
            line.setOnClickListener {when {selected.isNotEmpty()||column.tag==true->select();thread.size>1->choose("会话",thread.map{it.sender+" "+it.date}){open(thread[it])};else->open(r)}}
            var x=0f;var y=0f
            line.setOnTouchListener {v,e->when(e.actionMasked){
                MotionEvent.ACTION_DOWN->{x=e.rawX;y=e.rawY}
                MotionEvent.ACTION_MOVE->if(abs(e.rawY-y)<px(55))v.translationX=(e.rawX-x).coerceIn(-px(350).toFloat(),0f)
                MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_UP->{val swipe=v.translationX < -px(150);v.animate().translationX(0f).setDuration(if(swipe)200 else 350).start()
                    if(swipe&&e.actionMasked==MotionEvent.ACTION_UP){v.isPressed=false;choose("邮件",listOf(if(unread)"标为已读" else "标为未读","删除")){i->work(task={if(i==0)store.flags(r.id,1,unread)else store.move(r.id,"trash")}){inbox()}};return@setOnTouchListener true}}
            };false}
            append(line,218,0,1)
        }
    }
}
fun MailActivity.refreshBox(id:Long,box:String=INBOX){work(network,{tip("同步未完成，可下拉重试")},{store.sync(id,box)}){if(current==id&&folder==box&&autosave==null)inbox()}}
fun MailActivity.settings(){
    page("账户设置"){inbox()};val u=user
    fun save(k:String,v:Any){work(task={store.option(u.id,k,v);store.users().also{list->if(k=="interval")SyncJob.schedule(this,list.first{it.id==u.id})}}){users=it;settings()}}
    fun toggle(title:String,k:String,enabled:Boolean){val r=ListItemSwitch(this);r.groupPosition=SINGLE;r.setTitle(title);r.isChecked=enabled;r.setOnCheckedChangeListener{_,on->save(k,if(!on)0 else if(k=="interval")15 else 1)};append(r,150,30,15)}
    row(u.address,u.note){ask("备注",u.note){save("note",it)}}
    toggle("同步邮件","interval",u.interval>0)
    row("同步频率",if(u.interval<1)"手动" else u.interval.toString()+" 分钟"){
        val choices=listOf(-1,5,10,15,30,60);choose("同步频率",choices.map{if(it<1)"手动" else it.toString()+" 分钟"}){save("interval",choices[it])}
    }
    row("签名",u.signature){ask("签名",u.signature){save("signature",it)}}
    for((kind,title) in listOf("quick" to "快速回复","vip" to "重要联系人","blocked" to "已屏蔽联系人"))row(title){editList(kind,title)}
    toggle("显示未读角标","badges",u.badges);toggle("邮件通知","notify",u.notify)
    row("添加账户"){welcome()}
    button("删除账户"){AlertDialog.Builder(this).setTitle("删除本机账户及其邮件？").setNegativeButton("取消",null).setPositiveButton("删除"){_,_->
        work(task={store.remove(u);getSystemService(JobScheduler::class.java)?.cancel(410000+u.id.toInt());store.users()}){users=it;current=it.firstOrNull()?.id?:0;folder=INBOX;inbox()}
    }.show()}
}
fun MailActivity.editList(kind:String,title:String){
    page(title){settings()};val id=current;val screen=root
    fun edit(old:String=""){ask(title,old){v->work(task={if(v.isNotBlank())store.listChange(id,kind,v,true);if(old.isNotBlank()&&old!=v)store.listChange(id,kind,old,false)}){editList(kind,title)}}}
    action("添加"){edit()};work(task={store.values(id,kind)}){items->if(root===screen)items.forEach{v->row(v){choose(title,listOf("编辑","删除")){if(it==0)edit(v)else work(task={store.listChange(id,kind,v,false)}){editList(kind,title)}}}}}
}
