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
                    "SELECT account,folder FROM messages WHERE id=? AND folder NOT IN ('blocked','trash','draft','queue','scheduled')",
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
    if (r.folder == "scheduled") {
        choose("将于" + mailDate(r.date, true) + "发送", listOf("取消定时并编辑", "删除定时邮件")) { i ->
            work(
                task = { store.cancelDelayed(r.account, r.id, if (i == 0) "draft" else "trash") }
            ) { canceled ->
                if (canceled && i == 0) open(r.copy(folder = "draft"))
                else {
                    if (!canceled) tip("邮件已开始发送")
                    inbox()
                }
            }
        }
        return
    }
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
    val remote = user.boxes.filter(::remoteMailbox)
    var counts = emptyMap<String, Int>()
    val scheduledIds = mutableSetOf<Long>()
    fun trash(id: Long) {
        if (id in scheduledIds) check(store.cancelDelayed(a, id, "trash"))
        else store.move(id, "trash")
    }
    val selected = mutableSetOf<Long>()
    var editing = false
    page(folders[box] ?: box, bottomTools = true) {
        when {
            editing -> inbox()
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
    val accountLabel = user.note.ifBlank { user.address }
    fun heading(value: String, size: Float) =
        label(value, size, 0xff666666.toInt()).apply {
            setSingleLine()
            ellipsize = android.text.TextUtils.TruncateAt.END
            paint.isFakeBoldText = true
            maxWidth = px(370)
        }
    val caption = horizontal().apply { isBaselineAligned = false }
    caption.addView(heading(folders[box] ?: box, 50f))
    caption.addView(
        View(this).apply { setBackgroundColor(0xff666666.toInt()) },
        LinearLayout.LayoutParams(px(7), px(7)).apply { setMargins(px(13), px(10), px(13), 0) },
    )
    caption.addView(
        heading(accountLabel, 36f).apply {
            bindWhileAttached(this) {
                typeface =
                    org.smartiscan.ui.Fonts.typeface(context, org.smartiscan.ui.Fonts.WEIGHT_BOLD)
            }
        },
        LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(8) },
    )
    fun searchMail() {
        ask("搜索邮件", query) {
            query = it
            inbox()
        }
    }
    caption.setOnClickListener { searchMail() }
    val previousBack = back
    fun drawer() {
        if (root !== page || editing || leave != null) return
        val sheet = android.app.Dialog(this, android.R.style.Theme_DeviceDefault_Light_NoActionBar)
        val panel = vertical()
        panel.background =
            android.graphics.drawable.GradientDrawable().apply {
                setColor(-1)
                val radius = px(40).toFloat()
                cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
            }
        panel.clipToOutline = true
        val top = TitleBar(this)
        top.setCenterView(
            heading(accountLabel, 33.75f).apply {
                bindWhileAttached(this) {
                    typeface =
                        org.smartiscan.ui.Fonts.typeface(
                            context,
                            org.smartiscan.ui.Fonts.WEIGHT_BOLD,
                        )
                }
            }
        )
        top.addRightIcon("widget.menu.cancel").apply {
            contentDescription = "取消"
            setOnClickListener { sheet.dismiss() }
        }
        panel.addView(top, -1, px(120))
        val menu = vertical()
        val viewport = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        viewport.addView(menu, -1, -2)
        panel.addView(
            viewport,
            -1,
            minOf(
                px(1410),
                (root.height - root.paddingTop - root.paddingBottom - px(120)).coerceAtLeast(
                    px(120)
                ),
            ),
        )
        fun item(title: String, art: String?, count: Int = 0, click: () -> Unit) {
            val cell = horizontal()
            cell.setPadding(px(38), 0, px(45), px(4))
            val image = ImageView(this)
            if (art != null)
                bindWhileAttached(image) {
                    image.setImageDrawable(theme.getDrawable("app.email." + art))
                }
            cell.addView(image, px(45), px(45))
            val text = label(title, 40f)
            text.translationY = -px(2).toFloat()
            bindWhileAttached(text) {
                text.typeface =
                    org.smartiscan.ui.Fonts.typeface(this, org.smartiscan.ui.Fonts.WEIGHT_BOLD)
            }
            text.setSingleLine()
            text.ellipsize = android.text.TextUtils.TruncateAt.END
            cell.addView(text, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = px(38) })
            if (count > 0) {
                val badge =
                    label(count.toString(), 30f, -1).apply {
                        gravity = Gravity.CENTER
                        background =
                            android.graphics.drawable.GradientDrawable().apply {
                                setColor(0xffdedede.toInt())
                                cornerRadius = px(23).toFloat()
                            }
                    }
                cell.addView(badge, px(65), px(46))
            }
            cell.setOnClickListener {
                sheet.dismiss()
                click()
            }
            menu.addView(cell, -1, px(117))
            menu.addView(View(this).apply { setBackgroundColor(0xfff1f1f1.toInt()) }, -1, px(3))
        }
        if (users.size > 1)
            for (u in users) item(u.note.ifBlank { u.address }, null) {
                current = u.id
                folder = INBOX
                query = ""
                inbox()
            }
        for (key in ((folders.keys - "blocked") + remote + "blocked").distinct()) {
            if (key == "blocked") menu.addView(Space(this), -1, px(90))
            val image =
                when (key) {
                    INBOX -> "inbox"
                    "queue" -> "sending"
                    "scheduled" -> "timer"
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
                counts[key] ?: 0,
            ) {
                folder = key
                query = ""
                inbox()
                if (key in remote) refreshBox(a, key)
            }
        }
        item("搜索邮件", null) { searchMail() }
        item("添加账户", null) { welcome() }
        val shade =
            FrameLayout(this).apply {
                setBackgroundColor(0x99000000.toInt())
                setPadding(root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom)
                setOnClickListener { sheet.dismiss() }
                panel.isClickable = true
                addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            }
        sheet.setContentView(shade)
        sheet.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
            setLayout(-1, -1)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setWindowAnimations(android.R.style.Animation_InputMethod)
        }
        sheet.setCanceledOnTouchOutside(true)
        val close: () -> Unit = { sheet.dismiss() }
        sheet.setOnDismissListener { if (leave === close) leave = null }
        leave = close
        sheet.show()
    }
    var exposed: View? = null
    fun collapse() {
        exposed?.animate()?.translationX(0f)?.setDuration(350)?.start()
        exposed = null
    }
    back = {
        when {
            exposed != null -> collapse()
            else -> previousBack()
        }
    }
    bar.removeAllLeftViews()
    bar.addLeftIcon("widget.titlebar.settings").apply {
        contentDescription = "设置"
        setOnClickListener { settings() }
    }
    val bottom = horizontal()
    bottom.setBackgroundColor(-1)
    root.addView(bottom, -1, px(120))
    fun tools() {
        bottom.removeAllViews()
        fun tool(key: String, desc: String, go: () -> Unit) {
            val button = icon(key, desc, go)
            button.isEnabled = selected.isNotEmpty()
            button.alpha = if (button.isEnabled) 1f else .4f
            bottom.addView(button, LinearLayout.LayoutParams(0, -1, 1f))
        }
        if (!editing) {
            bar.setCenterView(caption)
            bottom.setPadding(px(54), 0, px(54), 0)
            fun control(key: String, desc: String, w: Int, h: Int, click: () -> Unit) {
                val frame = FrameLayout(this)
                frame.addView(
                    icon(key, desc, click),
                    FrameLayout.LayoutParams(px(w), px(h), Gravity.CENTER),
                )
                frame.setOnClickListener { click() }
                bottom.addView(frame, px(if (w == 160) 216 else 120), -1)
            }
            fun space() {
                bottom.addView(Space(this), LinearLayout.LayoutParams(0, -1, 1f))
            }
            control("ic_tool_options", "邮件菜单", 90, 90, ::drawer)
            space()
            control("ic_tool_creat", "写邮件", 160, 120) { compose(Letter()) }
            space()
            control("ic_tool_refresh", "刷新", 90, 90, ::refresh)
        } else {
            bottom.setPadding(0, 0, 0, 0)
            bar.setTitle(if (selected.isEmpty()) "选择邮件" else "已选择 " + selected.size + " 封")
            val ids = selected.toList()
            tool("ic_tool_mark_as_read", "标记") {
                choose("标记", listOf("已读", "未读", "星标", "取消星标")) { i ->
                    work(
                        task = { ids.forEach { store.flags(it, if (i < 2) 1 else 2, i % 2 == 0) } }
                    ) {
                        inbox()
                    }
                }
            }
            tool("ic_folder", "移动") {
                if (ids.any { it in scheduledIds }) tip("请先取消定时") else transfer(ids)
            }
            tool("ic_delete", "删除") { work(task = { ids.forEach { trash(it) } }) { inbox() } }
        }
    }
    fun beginEdit() {
        if (editing) return
        collapse()
        editing = true
        bar.removeAllRightViews()
        action("取消") { inbox() }
    }
    bar.addRightView(
        symbol(MailSymbol.EDIT, "编辑") {
            beginEdit()
            tools()
        }
    )
    tools()
    var start = 0f
    var initial = 0f
    var atTop = false
    gesture = letGesture@{ event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                initial = event.rawX
                start = event.rawY
                atTop = scroll.scrollY == 0
            }
            MotionEvent.ACTION_UP -> {
                val dx = event.rawX - initial
                val dy = event.rawY - start
                if (editing) return@letGesture
                if (atTop && dy > px(180) && dy > abs(dx)) refresh()
                else if (initial < px(185) && dx > px(190) && dx > abs(dy)) drawer()
            }
        }
    }
    work(task = { store.rows(a, box, q) to store.menuCounts(a) }) { (rows, totals) ->
        counts = totals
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
        val byId =
            rows
                .filter {
                    it.mid.isNotBlank() && it.folder !in listOf("draft", "scheduled", "queue")
                }
                .associateBy { it.mid }
        val conversations =
            rows.groupBy { msg ->
                var parent = msg
                if (msg.folder !in listOf("draft", "scheduled", "queue"))
                    repeat(16) { parent = byId[parent.parent] ?: parent }
                parent.id
            }
        conversations.values.forEach { thread ->
            val r = thread.first()
            if (r.folder == "scheduled") scheduledIds += r.id
            val unread = thread.any { it.flags and 1 == 0 }
            val line = horizontal()
            line.setBackgroundColor(-1)
            val mark = ImageView(this)
            line.addView(
                mark,
                LinearLayout.LayoutParams(px(30), px(30)).apply {
                    setMargins(px(25), px(7), px(25), 0)
                },
            )
            fun update() {
                mark.setImageDrawable(
                    if (selected.contains(r.id))
                        getDrawable(android.R.drawable.checkbox_on_background)
                    else if (unread)
                        theme.getDrawable("app.email.ic_unread")
                            ?: android.graphics.drawable.GradientDrawable().apply {
                                shape = android.graphics.drawable.GradientDrawable.OVAL
                                setColor(0xff6894ec.toInt())
                            }
                    else null
                )
            }
            bind { update() }
            val body = vertical()
            line.addView(body, LinearLayout.LayoutParams(0, -2, 1f))
            fun oneLine(value: String, size: Float, color: Int) =
                label(value, size, color).apply {
                    setSingleLine()
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
            val title = horizontal()
            val name =
                oneLine(
                    mailName(r.sender) + if (thread.size > 1) " (" + thread.size + ")" else "",
                    45f,
                    0xff343434.toInt(),
                )
            name.contentDescription = r.sender
            name.translationY = px(1).toFloat()
            title.addView(name, LinearLayout.LayoutParams(0, -1, 1f))
            fun indicator(art: String, desc: String) {
                val iv = ImageView(this).apply { translationY = px(3).toFloat() }
                iv.contentDescription = desc
                bind { iv.setImageDrawable(theme.getDrawable("app.email." + art)) }
                title.addView(
                    iv,
                    LinearLayout.LayoutParams(px(30), px(30)).apply { rightMargin = px(15) },
                )
            }
            if (r.flags and 2 != 0) indicator("ic_cell_favorite", "已加旗标")
            if (r.flags and 12 != 0)
                indicator(
                    when (r.flags and 12) {
                        12 -> "ic_list_forward_and_replay"
                        4 -> "ic_list_reply"
                        else -> "ic_list_forward"
                    },
                    "已处理",
                )
            if (r.attached) indicator("ic_cell_attachment", "附件")
            title.addView(
                oneLine(
                        mailDate(r.date),
                        33.75f,
                        if (unread) 0xff4876d9.toInt() else 0xff999999.toInt(),
                    )
                    .apply {
                        maxWidth = px(265)
                        translationY = px(5).toFloat()
                    }
            )
            body.addView(title, -1, px(57))
            body.addView(
                oneLine(r.title.ifBlank { "(无主题)" }, 37.5f, 0xff7f7f7f.toInt()).apply {
                    translationY = px(2).toFloat()
                },
                -1,
                px(54),
            )
            body.addView(
                oneLine(r.snippet, 33.75f, 0xff999999.toInt()).apply {
                    translationY = px(4).toFloat()
                },
                -1,
                px(54),
            )
            val arrow =
                ImageView(this).apply {
                    translationX = -px(5).toFloat()
                    translationY = px(1).toFloat()
                }
            bind { arrow.setImageDrawable(theme.getDrawable("widget.list.arrow")) }
            line.addView(
                arrow,
                LinearLayout.LayoutParams(px(55), px(67)).apply { rightMargin = px(10) },
            )
            fun select() {
                beginEdit()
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
                    editing -> select()
                    thread.size > 1 ->
                        choose("会话", thread.map { it.sender + " " + it.date }) { open(thread[it]) }
                    else -> open(r)
                }
            }
            var x = 0f
            var y = 0f
            line.setOnTouchListener { v, e ->
                if (editing) return@setOnTouchListener false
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
            reveal("删除", 0xffd65050.toInt()) { thread.forEach { trash(it.id) } }
            slot.addView(line, -1, -1)
            append(slot, 208, 0)
            divider()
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
    bindWhileAttached(section) {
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
    line("默认账户", defaultUser?.let { it.note.ifBlank { it.address } }.orEmpty(), TOP, 89) {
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
