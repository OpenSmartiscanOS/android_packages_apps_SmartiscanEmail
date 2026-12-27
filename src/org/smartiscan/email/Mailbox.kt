package org.smartiscan.email

import android.app.job.JobScheduler
import android.view.*
import android.widget.*
import kotlin.math.abs
import org.smartiscan.ui.app.AlertDialog
import org.smartiscan.ui.widget.*
import org.smartiscan.ui.widget.ListItem.GroupPosition.*

fun MailActivity.openResult(id: Long) {
    work(
        task = {
            store.db
                .rawQuery(
                    "SELECT account,folder FROM messages WHERE id=? AND folder NOT IN ('blocked','trash','draft','queue')",
                    arrayOf(id.toString()),
                )
                .use { c ->
                    check(c.moveToFirst())
                    val a = c.getLong(0)
                    val f = c.getString(1)
                    store.rows(a, f).first { it.id == id }
                }
        }
    ) { r ->
        current = r.account
        folder = r.folder
        open(r)
    }
}

fun MailActivity.open(r: Row) {
    work(
        task = {
            val (raw, bcc) = store.raw(r.id)
            val m = Wire.parse(raw)
            store.flags(r.id, 1, true)
            m to bcc
        }
    ) { (m, bcc) ->
        if (r.folder == "draft") compose(m, r.id, bcc) else detail(m, r)
    }
}

private fun MailActivity.transfer(ids: List<Long>) {
    val options =
        (listOf(INBOX, "trash") + user.boxes.filter(::remoteMailbox)).distinct().filterNot {
            it == folder || it in listOf("queue", "draft")
        }
    choose("移动到", options.map { folders[it] ?: it }) { i ->
        work(task = { ids.forEach { store.move(it, options[i]) } }) { inbox() }
    }
}

fun MailActivity.inbox() {
    if (current == 0L) {
        welcome()
        return
    }
    val a = current
    val box = folder
    val q = query
    val remote = user.boxes
    val selected = mutableSetOf<Long>()
    page(folders[box] ?: box) {
        when {
            selected.isNotEmpty() -> inbox()
            query.isNotEmpty() -> {
                query = ""
                inbox()
            }
            folder != INBOX -> {
                folder = INBOX
                inbox()
            }
            else -> finish()
        }
    }
    val page = root
    fun refresh() {
        bar.setTitle("正在同步…")
        work(
            network,
            {
                if (root === page) {
                    tip("同步失败，请检查网络和账户设置")
                    inbox()
                }
            },
            {
                store.sync(a, if (box in remote) box else INBOX)
                store.users()
            },
        ) {
            if (root === page) {
                users = it
                inbox()
            }
        }
    }
    val host = FrameLayout(this)
    val base = root
    (base.parent as ViewGroup).removeView(base)
    host.addView(base, -1, -1)
    setContentView(host)
    val shade = FrameLayout(this)
    shade.setBackgroundColor(0x66000000)
    shade.visibility = View.GONE
    host.addView(shade, -1, -1)
    val side = ScrollView(this)
    side.isFillViewport = true
    side.isClickable = true
    val menu = vertical()
    side.addView(menu, -1, -2)
    shade.addView(side, FrameLayout.LayoutParams(px(750), -1))
    side.setOnApplyWindowInsetsListener { v, insets ->
        val bars = insets.getInsets(WindowInsets.Type.systemBars())
        v.setPadding(0, bars.top, 0, bars.bottom)
        insets
    }
    bind {
        menu.background = org.smartiscan.ui.PageBackground.create(this)
        menu.setPadding(0, 0, 0, 0)
        side.setBackgroundColor(-1)
    }
    val previousBack = back
    fun closeMenu() {
        side
            .animate()
            .translationX(-px(750).toFloat())
            .setDuration(200)
            .withEndAction { shade.visibility = View.GONE }
            .start()
    }
    shade.setOnClickListener { closeMenu() }
    fun drawer() {
        if (shade.visibility == View.VISIBLE) return
        shade.visibility = View.VISIBLE
        side.requestApplyInsets()
        side.translationX = -px(750).toFloat()
        side.animate().translationX(0f).setDuration(200).start()
    }
    fun item(title: String, art: String?, active: Boolean = false, click: () -> Unit) {
        val cell = horizontal()
        cell.setPadding(px(30), 0, px(15), 0)
        cell.setBackgroundColor(if (active) 0xffe4ecf8.toInt() else -1)
        if (art != null) cell.addView(icon(art, title, click), px(90), px(90))
        val text = label(title, 37.5f)
        text.setSingleLine()
        text.ellipsize = android.text.TextUtils.TruncateAt.END
        cell.addView(text, -1, -1)
        cell.setOnClickListener { click() }
        menu.addView(cell, LinearLayout.LayoutParams(-1, px(125)).apply { topMargin = px(1) })
    }
    for (u in users) item(u.note.ifBlank { u.address }, null, u.id == current) {
        current = u.id
        folder = INBOX
        query = ""
        inbox()
    }
    for (key in (folders.keys + user.boxes).distinct()) {
        val image =
            when (key) {
                INBOX -> "inbox"
                "queue" -> "sending"
                "attached" -> "attachment"
                "draft",
                "starred",
                "unread",
                "trash",
                "vip",
                "sent" -> key
                else -> null
            }
        item(
            folders[key] ?: key,
            if (image != null) "ic_option_list_" + image else "ic_folder",
            folder == key,
        ) {
            folder = key
            query = ""
            inbox()
            if (key in user.boxes) refreshBox(a, key)
        }
    }
    item("添加账户", null) { welcome() }
    item("设置", "ic_tool_options") { settings() }
    var exposed: View? = null
    fun collapse() {
        exposed?.animate()?.translationX(0f)?.setDuration(350)?.start()
        exposed = null
    }
    back = {
        when {
            shade.visibility == View.VISIBLE -> closeMenu()
            exposed != null -> collapse()
            column.tag == true -> inbox()
            else -> previousBack()
        }
    }
    bar.removeAllLeftViews()
    bar.addLeftView(icon("ic_tool_options", "邮箱", ::drawer))
    action("编辑") {
        if (column.tag == true || selected.isNotEmpty()) {
            inbox()
        } else {
            bar.setTitle("选择邮件")
            column.tag = true
            (bar.getRightView(0) as? TextView)?.text = "取消"
        }
    }
    val bottom = horizontal()
    bottom.setBackgroundColor(-1)
    root.addView(bottom, -1, px(120))
    fun tools() {
        bottom.removeAllViews()
        fun tool(key: String, desc: String, go: () -> Unit) {
            bottom.addView(icon(key, desc, go), LinearLayout.LayoutParams(0, -1, 1f))
        }
        if (selected.isEmpty()) {
            bar.setTitle(if (column.tag == true) "选择邮件" else folders[box] ?: box)
            tool("ic_tool_refresh", "刷新", ::refresh)
            tool("ic_folder", "文件夹", ::drawer)
            tool("ic_tool_creat", "写邮件") { compose(Letter()) }
            tool("ic_tool_more", "搜索") {
                ask("搜索邮件", query) {
                    query = it
                    inbox()
                }
            }
            tool("ic_tool_options", "设置") { settings() }
        } else {
            bar.setTitle("已选择 " + selected.size + " 封")
            tool("ic_tool_mark_as_read", "标记") {
                choose("标记", listOf("已读", "未读", "星标", "取消星标")) { i ->
                    work(
                        task = {
                            selected.toList().forEach {
                                store.flags(it, if (i < 2) 1 else 2, i % 2 == 0)
                            }
                        }
                    ) {
                        inbox()
                    }
                }
            }
            tool("ic_folder", "移动") { transfer(selected.toList()) }
            tool("ic_delete", "删除") {
                work(task = { selected.toList().forEach { store.move(it, "trash") } }) { inbox() }
            }
        }
    }
    tools()
    var start = 0f
    var initial = 0f
    var atTop = false
    var inDrawer = false
    gesture = { event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                initial = event.rawX
                start = event.rawY
                atTop = scroll.scrollY == 0
                inDrawer = shade.visibility == View.VISIBLE
            }
            MotionEvent.ACTION_UP -> {
                val dx = event.rawX - initial
                val dy = event.rawY - start
                if (inDrawer) {
                    if (-dx > px(160) && -dx > abs(dy)) closeMenu()
                } else if (atTop && dy > px(180) && dy > abs(dx)) refresh()
                else if (initial < px(185) && dx > px(190) && dx > abs(dy)) drawer()
            }
        }
    }
    work(task = { store.rows(a, box, q) }) { rows ->
        if (root !== page) return@work
        if (rows.isEmpty())
            append(
                label(if (q.isBlank()) "没有邮件" else "没有搜索结果", 40f, 0xff999999.toInt()).apply {
                    gravity = Gravity.CENTER
                },
                250,
                30,
                350,
            )
        val byId = rows.filter { it.mid.isNotBlank() }.associateBy { it.mid }
        val conversations =
            rows.groupBy { msg ->
                var parent = msg
                repeat(16) { parent = byId[parent.parent] ?: parent }
                parent.id
            }
        conversations.values.forEach { thread ->
            val r = thread.first()
            val unread = thread.any { it.flags and 1 == 0 }
            val line = horizontal()
            line.setBackgroundColor(-1)
            val mark = ImageView(this)
            line.addView(mark, px(70), px(90))
            fun update() {
                mark.setImageDrawable(
                    if (selected.contains(r.id))
                        getDrawable(android.R.drawable.checkbox_on_background)
                    else if (unread) theme.getDrawable("app.email.ic_unread") else null
                )
            }
            bind { update() }
            val body = vertical()
            line.addView(body, LinearLayout.LayoutParams(0, -2, 1f))
            val title = horizontal()
            val name =
                label(r.sender + if (thread.size > 1) " (" + thread.size + ")" else "", 42.5f)
            name.setSingleLine()
            title.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            title.addView(label(r.date.take(16), 30f, 0xff888888.toInt()))
            body.addView(title)
            val subject = horizontal()
            val t = label(r.title.ifBlank { "(无主题)" })
            t.setSingleLine()
            subject.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
            if (r.attached)
                subject.addView(icon("ic_cell_attachment", "附件") { open(r) }, px(50), px(50))
            if (r.flags and 12 != 0)
                subject.addView(
                    icon(if (r.flags and 4 != 0) "ic_list_reply" else "ic_list_forward", "已处理") {
                        open(r)
                    },
                    px(50),
                    px(50),
                )
            body.addView(subject)
            body.addView(label(r.snippet, 35f, 0xff888888.toInt()).apply { setSingleLine() })
            line.addView(
                icon(if (r.flags and 2 != 0) "ic_cell_favorite" else "ic_tool_unfavorite", "星标") {
                    work(task = { store.flags(r.id, 2, r.flags and 2 == 0) }) { inbox() }
                },
                px(100),
                px(90),
            )
            fun select() {
                if (r.id in selected) selected.removeAll(thread.map { it.id }.toSet())
                else selected.addAll(thread.map { it.id })
                update()
                tools()
            }
            line.setOnLongClickListener {
                select()
                true
            }
            line.setOnClickListener {
                when {
                    selected.isNotEmpty() || column.tag == true -> select()
                    thread.size > 1 ->
                        choose("会话", thread.map { it.sender + " " + it.date }) { open(thread[it]) }
                    else -> open(r)
                }
            }
            var x = 0f
            var y = 0f
            line.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        if (exposed !== v) collapse()
                        v.animate().cancel()
                        x = e.rawX - v.translationX
                        y = e.rawY
                    }
                    MotionEvent.ACTION_MOVE ->
                        if (abs(e.rawY - y) < px(55))
                            v.translationX = (e.rawX - x).coerceIn(-px(350).toFloat(), 0f)
                    MotionEvent.ACTION_CANCEL,
                    MotionEvent.ACTION_UP -> {
                        val swipe =
                            e.actionMasked == MotionEvent.ACTION_UP && v.translationX < -px(150)
                        if (swipe) {
                            v.cancelLongPress()
                            v.isPressed = false
                            exposed = v
                            v.animate().translationX(-px(350).toFloat()).setDuration(200).start()
                            return@setOnTouchListener true
                        }
                        if (exposed === v) exposed = null
                        val moved = abs(e.rawX - x) > px(25)
                        v.animate().translationX(0f).setDuration(350).start()
                        if (moved) {
                            v.cancelLongPress()
                            v.isPressed = false
                            return@setOnTouchListener true
                        }
                    }
                }
                false
            }
            val slot = FrameLayout(this)
            val actions = horizontal()
            slot.addView(actions, FrameLayout.LayoutParams(px(350), -1, Gravity.END))
            fun reveal(name: String, color: Int, run: () -> Unit) {
                val b = label(name, 32f, -1)
                b.gravity = Gravity.CENTER
                b.setBackgroundColor(color)
                b.setOnClickListener { work(task = run) { if (root === page) inbox() } }
                actions.addView(b, LinearLayout.LayoutParams(0, -1, 1f))
            }
            reveal(if (unread) "标为已读" else "标为未读", 0xff517ad9.toInt()) {
                thread.forEach { store.flags(it.id, 1, unread) }
            }
            reveal("删除", 0xffd65050.toInt()) { thread.forEach { store.move(it.id, "trash") } }
            slot.addView(line, -1, -1)
            append(slot, 218, 0, 1)
        }
    }
}

fun MailActivity.refreshBox(id: Long, box: String = INBOX) {
    val page = root
    work(
        network,
        { tip("同步未完成，可下拉重试") },
        {
            store.sync(id, box)
            store.users()
        },
    ) {
        if (root === page && current == id && folder == box && autosave == null) {
            users = it
            inbox()
        }
    }
}

fun MailActivity.accountSettings() {
    page("账户设置") { settings() }
    val u = user
    fun save(k: String, v: Any) {
        work(
            task = {
                store.option(u.id, k, v)
                store.users().also { list ->
                    if (k == "interval") SyncJob.schedule(this, list.first { it.id == u.id })
                }
            }
        ) {
            users = it
            accountSettings()
        }
    }
    fun toggle(title: String, k: String, enabled: Boolean) {
        val r = ListItemSwitch(this)
        r.groupPosition = SINGLE
        r.setTitle(title)
        r.isChecked = enabled
        r.setOnCheckedChangeListener { _, on ->
            save(k, if (!on) 0 else if (k == "interval") 15 else 1)
        }
        append(r, 150, 30, 15)
    }
    row(u.address, u.note) { ask("备注", u.note) { save("note", it) } }
    toggle("同步邮件", "interval", u.interval > 0)
    row("同步频率", if (u.interval < 1) "手动" else u.interval.toString() + " 分钟") {
        val choices = listOf(-1, 5, 10, 15, 30, 60)
        choose("同步频率", choices.map { if (it < 1) "手动" else it.toString() + " 分钟" }) {
            save("interval", choices[it])
        }
    }
    row("签名", u.signature) { ask("签名", u.signature) { save("signature", it) } }
    for ((kind, title) in listOf("quick" to "快速回复", "vip" to "重要联系人", "blocked" to "已屏蔽联系人")) row(
        title
    ) {
        editList(kind, title)
    }
    toggle("显示未读角标", "badges", u.badges)
    toggle("邮件通知", "notify", u.notify)
    row("添加账户") { welcome() }
    button("删除账户") {
        AlertDialog.Builder(this)
            .setTitle("删除本机账户及其邮件？")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                work(
                    task = {
                        store.remove(u)
                        getSystemService(JobScheduler::class.java)?.cancel(410000 + u.id.toInt())
                        store.users()
                    }
                ) {
                    users = it
                    current = it.firstOrNull()?.id ?: 0
                    folder = INBOX
                    inbox()
                }
            }
            .show()
    }
}

fun MailActivity.editList(kind: String, title: String) {
    page(title) { if (kind == "quick") accountSettings() else settings() }
    val id = current
    val screen = root
    fun edit(old: String = "") {
        ask(title, old) { v ->
            work(
                task = {
                    if (v.isNotBlank()) store.listChange(id, kind, v, true)
                    if (old.isNotBlank() && old != v) store.listChange(id, kind, old, false)
                }
            ) {
                editList(kind, title)
            }
        }
    }
    action("添加") { edit() }
    work(task = { store.values(id, kind) }) { items ->
        if (root === screen)
            items.forEach { v ->
                row(v) {
                    choose(title, listOf("编辑", "删除")) {
                        if (it == 0) edit(v)
                        else
                            work(task = { store.listChange(id, kind, v, false) }) {
                                editList(kind, title)
                            }
                    }
                }
            }
    }
}

private val minutes = listOf(-1, 5, 10, 15, 30, 60)

private fun frequencyLabel(v: Int) =
    when (v) {
        60 -> "每小时"
        in 1..59 -> "每隔 $v 分钟"
        else -> "永不"
    }

private fun MailActivity.frequency(u: User, done: () -> Unit) {
    AlertDialog.Builder(this)
        .setTitle("自动刷新频率")
        .setSingleChoiceItems(
            minutes.map(::frequencyLabel).toTypedArray(),
            minutes.indexOf(u.interval).coerceAtLeast(0),
        ) { dialog, index ->
            dialog.dismiss()
            work(
                task = {
                    store.option(u.id, "interval", minutes[index])
                    store.users().also { all ->
                        SyncJob.schedule(this, all.first { it.id == u.id })
                    }
                }
            ) {
                users = it
                done()
            }
        }
        .setNegativeButton("取消", null)
        .show()
}

private fun MailActivity.accountBadges() {
    page("角标设置") { settings() }
    users.forEachIndexed { i, u ->
        val toggle = ListItemSwitch(this)
        toggle.setTitle(u.note.ifBlank { u.address })
        toggle.isChecked = u.badges
        toggle.groupPosition =
            when {
                users.size == 1 -> SINGLE
                i == 0 -> TOP
                i == users.lastIndex -> BOTTOM
                else -> MIDDLE
            }
        toggle.setOnCheckedChangeListener { _, enabled ->
            work(
                task = {
                    store.option(u.id, "badges", if (enabled) 1 else 0)
                    store.users()
                }
            ) {
                users = it
            }
        }
        append(toggle, 150, 30, if (i == 0) 35 else 0)
    }
    append(label("选择在桌面图标上显示未读数的账户", 33.75f, 0xff888888.toInt()), -2, 75, 20)
}

fun MailActivity.settings() {
    page("设置") { if (users.isEmpty()) finish() else inbox() }
    bar.removeAllLeftViews()
    bar.addRightIcon("widget.titlebar.complete").apply {
        contentDescription = "完成"
        setOnClickListener { back() }
    }
    val screen = root
    fun line(
        title: String,
        summary: String,
        position: ListItem.GroupPosition,
        gap: Int = 0,
        action: () -> Unit,
    ): ListItemText {
        val item = ListItemText(this)
        item.groupPosition = position
        item.setTitle(title)
        item.setSubtitle(summary)
        item.setOnClickListener { action() }
        append(item, 150, 30, gap)
        return item
    }
    fun accountAction(action: (User) -> Unit) {
        if (users.isNotEmpty()) action(user)
    }
    val section = label("账户设置", 33.75f, 0xff888888.toInt())
    bind {
        section.typeface =
            org.smartiscan.ui.Fonts.typeface(this, org.smartiscan.ui.Fonts.WEIGHT_BOLD)
    }
    append(section, 46, 75, 35)
    users.forEachIndexed { i, u ->
        line(
            u.note.ifBlank { u.address },
            if (u.note.isNotBlank()) u.address else "",
            if (i == 0) TOP else MIDDLE,
            if (i == 0) 15 else 0,
        ) {
            current = u.id
            folder = INBOX
            query = ""
            accountSettings()
        }
    }
    line("添加账户", "", if (users.isEmpty()) SINGLE else BOTTOM, if (users.isEmpty()) 15 else 0) {
            welcome()
        }
        .setArrowVisible(false)
    val vip = line("重要联系人", "无", TOP, 36) { accountAction { editList("vip", "重要联系人") } }
    val blocked = line("已屏蔽的联系人", "无", BOTTOM) { accountAction { editList("blocked", "已屏蔽的联系人") } }
    val a = current
    if (a != 0L)
        work(task = { store.values(a, "vip").size to store.values(a, "blocked").size }) { (v, b) ->
            if (root === screen) {
                if (v > 0) vip.setSubtitle(v.toString())
                if (b > 0) blocked.setSubtitle(b.toString())
            }
        }
    val defaultUser = users.find { it.id == options.primary } ?: users.firstOrNull()
    line("默认账户", defaultUser?.address.orEmpty(), TOP, 89) {
        accountAction {
            choose("默认账户", users.map { it.address }) { i ->
                options = options.copy(primary = users[i].id)
                saveOptions()
                settings()
            }
        }
    }
    fun toggle(title: String, on: Boolean, update: (Boolean) -> MailOptions) {
        val t = ListItemSwitch(this)
        t.setTitle(title)
        t.groupPosition = MIDDLE
        t.isChecked = on
        t.setOnCheckedChangeListener { _, enabled ->
            options = update(enabled)
            saveOptions()
        }
        append(t, 150, 30)
    }
    toggle("始终密送自己", options.bccSelf) { options.copy(bccSelf = it) }
    toggle("无线网络下自动加载附件", options.wifi) { options.copy(wifi = it) }
    toggle("自动显示图片", options.images) { options.copy(images = it) }
    toggle("显示常用联系人", options.contacts) { options.copy(contacts = it) }
    line("角标设置", "", MIDDLE) { accountAction { accountBadges() } }
    line("自动刷新频率", if (a == 0L) "" else frequencyLabel(user.interval), BOTTOM) {
        accountAction { frequency(it) { settings() } }
    }
    append(
        label(
                if (a == 0L) "Exchange 账户下邮件，通讯录，日历都将以此频率刷新" else "仅显示邮件内嵌图片，已拦截外部图片。",
                33.75f,
                0xff888888.toInt(),
            )
            .apply { gravity = Gravity.CENTER },
        46,
        30,
        23,
    )
}
