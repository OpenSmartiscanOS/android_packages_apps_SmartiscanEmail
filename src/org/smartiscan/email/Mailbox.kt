package org.smartiscan.email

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
                    store.rows(a, f, messageId = id).single()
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
    var exposed: SwipeRow? = null
    fun collapse() {
        exposed?.close()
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
                    icon(key, desc, click).apply {
                        if (w == 160)
                            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                                val nav =
                                    v.rootWindowInsets
                                        ?.getInsets(WindowInsets.Type.navigationBars())
                                        ?.bottom ?: 0
                                v.translationY =
                                    if (nav in 1..px(60) && root.paddingBottom == 0)
                                        -px(16).toFloat()
                                    else 0f
                            }
                    },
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
        val use24Hour = android.text.format.DateFormat.is24HourFormat(this)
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
            val muted = thread.any { it.flags and 16 != 0 }
            if (muted) indicator("ic_cell_mute", "已静音")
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
                        mailDate(r.date, use24Hour = use24Hour),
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
            val ids = thread.map { it.id }
            val slot =
                SwipeRow(
                    this,
                    line,
                    { !editing },
                    { next ->
                        if (exposed !== next) collapse()
                        exposed = next
                    },
                )
            fun change(action: () -> Unit) {
                work(task = action) { if (root === page) inbox() }
            }
            slot.button(
                if (unread) "ic_tool_mark_as_read" else "ic_tool_mark_as_unread",
                if (unread) "标为已读" else "标为未读",
                41,
            ) {
                change { ids.forEach { store.flags(it, 1, unread) } }
            }
            slot.button("ic_reply", "回复", 150, 100) {
                work(task = { Wire.parse(store.raw(r.id).first) }) {
                    if (root === page) respond(it, r)
                }
            }
            slot.button("ic_folder", "移动", 269, 91) {
                if (r.folder == "scheduled") tip("请先取消定时") else transfer(ids)
            }
            val star = r.flags and 2 != 0
            slot.button(
                if (star) "ic_tool_favorite" else "ic_tool_unfavorite",
                if (star) "取消旗标" else "标注旗标",
                379,
            ) {
                change { ids.forEach { store.flags(it, 2, !star) } }
            }
            slot.button("ic_delete", "删除", 488) { change { ids.forEach { trash(it) } } }
            slot.button(
                if (muted) "ic_unmute" else "ic_mute",
                if (muted) "取消静音" else "静音",
                if (muted) 925 else 910,
                if (muted) 90 else 120,
            ) {
                change { store.mute(a, ids, !muted) }
            }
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
    val screen = root
    column.isFocusableInTouchMode = true
    column.requestFocus()
    fun section(title: String, gap: Int) {
        val heading = label(title, 33.75f, 0xff888888.toInt())
        bindWhileAttached(heading) {
            heading.typeface =
                org.smartiscan.ui.Fonts.typeface(this, org.smartiscan.ui.Fonts.WEIGHT_BOLD)
        }
        append(heading, 46, 75, gap)
    }
    fun input(title: String, initial: String, position: String): TextField {
        val single = position != "single"
        val line = horizontal()
        editorStyle(line, position, 45)
        if (single) line.addView(label(title, 30f, 0xff999999.toInt()), px(120), -1)
        val field = TextField(this)
        embedded(field)
        field.contentDescription = title
        field.setSingleLine(single)
        field.filters =
            arrayOf(android.text.InputFilter.LengthFilter(if (single) 254 else MAX_TEXT))
        field.setText(initial)
        if (!single) field.gravity = Gravity.TOP or Gravity.START
        line.addView(field, LinearLayout.LayoutParams(0, px(if (single) 52 else 238), 1f))
        if (single) clearButton(line, field)
        append(
            line,
            when (position) {
                "single" -> 300
                "top" -> 110
                else -> 112
            },
            30,
            if (position == "bottom") 0 else 10,
        )
        return field
    }
    section("账户信息", 38)
    val name = input("姓名", u.name, "top")
    val note = input("备注", u.note, "bottom")
    section("邮件签名", 38)
    val signature = input("邮件签名", u.signature, "single")
    val external = ListItemSwitch(this)
    external.setTitle("标记非本域名的邮件地址")
    external.isChecked = u.markExternal
    external.groupPosition = SINGLE
    var busy = false
    fun save(next: () -> Unit) {
        if (busy) return
        busy = true
        val data =
            u.copy(
                name = name.text.toString().trim(),
                note = note.text.toString().trim(),
                signature = signature.text.toString(),
                markExternal = external.isChecked,
            )
        work(
            fail = {
                busy = false
                tip("账户设置保存失败")
            },
            task = {
                if (data != u)
                    store.identity(u.id, data.name, data.note, data.signature, data.markExternal)
                store.users()
            },
        ) {
            busy = false
            users = it
            if (root === screen) next()
        }
    }
    back = { save { settings() } }
    section("服务器与密码", 35)
    fun item(title: String, gap: Int, go: () -> Unit) {
        val cell = ListItemText(this)
        cell.groupPosition = SINGLE
        cell.setTitle(title)
        cell.setOnClickListener { save(go) }
        append(cell, 150, 30, gap)
    }
    item("邮件服务器", 15) {
        work(task = { store.profile(u.id) }) { p ->
            if (root === screen) {
                if (p.oauth) tip("请通过授权服务管理此账户") else servers(p, "other", "其他邮箱", p.pop, u.id)
            }
        }
    }
    section("辅助功能", 35)
    append(external, 150, 30, 15)
    append(
        label("开启此功能后，对非本域名的邮件地址，将给出特别标记，帮助你识别公司对外业务邮件和可能的欺诈邮件", 33.75f, 0xff888888.toInt()),
        121,
        75,
        42,
    )
    val delete = LongButton(this)
    delete.buttonStyle = LongButton.Style.RED
    delete.text = "删除此账户"
    delete.setOnClickListener {
        AlertDialog.Builder(this)
            .setTitle("确定要删除此账户？")
            .setNegativeButton("取消", null)
            .setPositiveButton("确认删除") { _, _ ->
                work(
                    task = {
                        store.remove(u)
                        store.users()
                    }
                ) {
                    users = it
                    current = it.firstOrNull()?.id ?: 0
                    folder = INBOX
                    query = ""
                    settings()
                }
            }
            .show()
    }
    append(delete, 150, 30)
    // Keep per-account controls below the original first screen.
    item("快速回复", 545) { editList("quick", "快速回复") }
    item("同步频率", 15) { frequency(user) { accountSettings() } }
    val alerts = ListItemSwitch(this)
    alerts.groupPosition = SINGLE
    alerts.setTitle("邮件通知")
    alerts.isChecked = u.notify
    alerts.setOnCheckedChangeListener { _, enabled ->
        work(task = { store.option(u.id, "notify", if (enabled) 1 else 0) })
    }
    append(alerts, 150, 30, 15)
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
    bar.addRightView(symbol(MailSymbol.PLUS, "添加") { edit() })
    work(task = { store.values(id, kind) }) { items ->
        if (root !== screen) return@work
        if (items.isEmpty() && kind != "quick") {
            val vip = kind == "vip"
            val image = ImageView(this)
            bindWhileAttached(image) {
                val empty = theme.getDrawable("app.email.ic_contact_empty")
                image.setImageDrawable(empty ?: getDrawable(android.R.drawable.ic_menu_myplaces))
                image.imageAlpha = if (empty == null) 48 else 255
            }
            append(image, 300, 390, if (vip) 764 else 784)
            append(
                label(if (vip) "暂未设置重要联系人" else "暂未添加屏蔽的联系人", 50f, 0xffcdcdcd.toInt()).apply {
                    gravity = Gravity.CENTER
                },
                67,
                30,
                45,
            )
            append(
                label(
                        if (vip) "重要联系人的邮件在列表里会有星标提示，在通知栏会单独展示" else "邮件列表将不再展示被屏蔽的联系人发来的邮件",
                        33.75f,
                        0xffcdcdcd.toInt(),
                    )
                    .apply { gravity = Gravity.CENTER },
                if (vip) 86 else 46,
                150,
                13,
            )
        }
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
    val screen = root
    val checks = mutableListOf<ListItemCheck>()
    fun refresh() {
        checks[0].isChecked = users.all { it.badges }
        users.forEachIndexed { i, u -> checks[i + 1].isChecked = u.badges }
    }
    (listOf("所有账户") + users.map { it.address }).forEachIndexed { i, name ->
        val cell = ListItemCheck(this)
        checks += cell
        cell.setTitle(name)
        cell.groupPosition =
            when (i) {
                0 -> TOP
                users.size -> BOTTOM
                else -> MIDDLE
            }
        cell.setOnClickListener {
            val enable = if (i == 0) !users.all { it.badges } else !users[i - 1].badges
            val targets = if (i == 0) users else listOf(users[i - 1])
            checks.forEach { it.isEnabled = false }
            work(
                fail = {
                    checks.forEach { it.isEnabled = true }
                    refresh()
                    tip("角标设置保存失败")
                },
                task = {
                    store.db.beginTransaction()
                    try {
                        targets.forEach { store.option(it.id, "badges", if (enable) 1 else 0) }
                        store.db.setTransactionSuccessful()
                    } finally {
                        store.db.endTransaction()
                    }
                    store.users()
                },
            ) {
                users = it
                if (root === screen) {
                    checks.forEach { it.isEnabled = true }
                    refresh()
                }
            }
        }
        append(cell, 150, 30, if (i == 0) 48 else 0)
    }
    refresh()
    append(
        label("邮件图标的角标将显示所选账户未读邮件的数量总和", 33.75f, 0xff888888.toInt()).apply {
            gravity = Gravity.CENTER
        },
        46,
        30,
        23,
    )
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
