package org.smartiscan.email

import android.text.*
import android.view.*
import android.widget.*
import org.smartiscan.ui.app.AlertDialog
import org.smartiscan.ui.widget.*
import org.smartiscan.ui.widget.ListItem.GroupPosition.*

private val providers =
    linkedMapOf(
        "google" to "谷歌邮箱",
        "exchange" to "Exchange邮箱",
        "126" to "126邮箱",
        "163" to "163邮箱",
        "qq" to "QQ 邮箱",
        "yahoo" to "雅虎邮箱",
        "outlook" to "Outlook邮箱",
        "other" to "其他邮箱",
    )

fun MailActivity.welcome() {
    page("添加账户", up = if (users.isEmpty()) null else ({ inbox() }))
    providers.entries.forEachIndexed { i, (key, title) ->
        val item = ListItemText(this)
        item.setArrowVisible(false)
        item.contentDescription = title
        item.groupPosition =
            when (i) {
                0 -> TOP
                7 -> BOTTOM
                else -> MIDDLE
            }
        val logo = label(title, 45f, 0xff666666.toInt())
        // ListItem centers its 150 px inner container. AccountSettingPreset aligns this child to
        // the whole row.
        logo.translationY = -px(if (i == 7) 25 else 21).toFloat()
        logo.gravity = Gravity.CENTER
        logo.isDuplicateParentStateEnabled = true
        item.addView(
            logo,
            RelativeLayout.LayoutParams(-2, -2).apply { addRule(RelativeLayout.CENTER_IN_PARENT) },
        )
        if (i < 7)
            bind {
                val art = theme.getDrawable("app.email.account_" + key)
                logo.text = if (art == null) title else ""
                logo.background = art
                logo.setPadding(0, 0, 0, 0)
            }
        item.setOnClickListener {
            if (key == "exchange")
                AlertDialog.Builder(this)
                    .setTitle(title)
                    .setMessage("暂不支持 Exchange 同步，可通过其他邮箱配置 IMAP。")
                    .setPositiveButton("确定", null)
                    .show()
            else basics(key, title)
        }
        append(item, if (i == 7) 200 else 193, 30, if (i == 0) 35 else 0)
    }
}

private fun MailActivity.basics(key: String, title: String) {
    page(title) { welcome() }
    fun entry(label: String, i: Int): TextField {
        val line = horizontal()
        val e = TextField(this)
        e.setSingleLine()
        e.isSaveEnabled = false
        e.filters = arrayOf(InputFilter.LengthFilter(254))
        embedded(e)
        editorStyle(
            line,
            when (i) {
                0 -> "top"
                3 -> "bottom"
                else -> "middle"
            },
        )
        e.imeOptions =
            if (i == 3) android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            else android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
        line.addView(label(label, 30f, 0xff999999.toInt()), px(120), -1)
        line.addView(e, LinearLayout.LayoutParams(0, px(52), 1f))
        if (i != 1) clearButton(line, e)
        if (i == 0)
            e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        if (i == 1) {
            e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            val toggle = ImageView(this)
            var shown = false
            fun render() {
                toggle.contentDescription = if (shown) "隐藏密码" else "显示密码"
                toggle.setImageDrawable(
                    theme.getDrawable(
                        if (shown) "app.settings.eye_open" else "app.settings.eye_closed"
                    ) ?: getDrawable(android.R.drawable.ic_menu_view)
                )
            }
            bind { render() }
            val eye = FrameLayout(this)
            eye.contentDescription = "显示密码"
            toggle.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            eye.addView(toggle, FrameLayout.LayoutParams(px(80), px(80), Gravity.CENTER))
            eye.setOnClickListener {
                shown = !shown
                e.transformationMethod =
                    if (shown) null
                    else android.text.method.PasswordTransformationMethod.getInstance()
                e.setSelection(e.length())
                render()
                eye.contentDescription = toggle.contentDescription
            }
            line.addView(eye, px(80), px(52))
            toggle.scaleX = 1.8f
            toggle.scaleY = 1.8f
            toggle.translationY = px(3).toFloat()
        }
        append(line, if (i == 3) 112 else 110, 30, if (i == 0) 35 else 0)
        return e
    }
    val email = entry("邮箱", 0)
    val password = entry("密码", 1)
    val name = entry("姓名", 2)
    val note = entry("备注", 3)
    if (key != "other") note.setText(title)
    val focus = email.onFocusChangeListener
    email.setOnFocusChangeListener { _, focused ->
        focus?.onFocusChange(email, focused)
        if (!focused) {
            val value = email.text.toString().trim()
            if (name.length() == 0) name.setText(value.substringBefore('@'))
            if (note.length() == 0)
                note.setText(
                    value.substringAfter('@', "").substringBefore('.').replaceFirstChar {
                        it.uppercaseChar()
                    }
                )
        }
    }
    val suffix =
        when (key) {
            "google" -> "gmail.com"
            "other" -> ""
            else -> key + ".com"
        }
    fun address(): String? {
        val text = email.text.toString().trim()
        return runCatching { addresses(if ('@' in text) text else text + "@" + suffix).single() }
            .getOrNull()
    }
    fun proceed(manual: Boolean, oauth: String? = null) {
        val user = address() ?: return tip("请输入正确的邮箱地址")
        val secret = oauth ?: password.text.toString()
        if (secret.isBlank()) return tip("请输入密码或授权码")
        val defaults = preset(user)
        val host = user.substringAfter('@')
        val p =
            Profile(
                user,
                secret,
                defaults?.first ?: Endpoint("imap." + host, 993),
                defaults?.second ?: Endpoint("smtp." + host, 465),
                oauth = oauth != null,
                name = name.text.toString(),
                note = note.text.toString(),
            )
        if (manual || defaults == null) types(p, key, title) else verify(p)
    }
    val next = SetupNextButton(this)
    next.setOnClickListener { proceed(false) }
    bar.addRightView(next)
    next.layoutParams = next.layoutParams.apply { width = px(185) }
    next.isEnabled = false
    fun enable() {
        next.isEnabled = address() != null && password.length() > 0
    }
    email.changed { enable() }
    password.changed { enable() }
    row("手动设置") { proceed(true) }
        .also { (it.layoutParams as LinearLayout.LayoutParams).topMargin = px(35) }
    if (key == "google" || key == "outlook")
        row("使用浏览器授权") {
            val a = address() ?: return@row tip("请先输入邮箱地址")
            val screen = root
            ask("OAuth 客户端 ID") { id ->
                runCatching {
                        OAuth.begin(this, a, id) { r ->
                            mainExecutor.execute {
                                if (!isDestroyed && root === screen && address() == a)
                                    r.fold({ proceed(false, it) }, { tip("授权未完成") })
                            }
                        }
                    }
                    .onFailure { tip("请检查浏览器和授权配置") }
            }
        }
    email.requestFocus()
    email.postDelayed(
        {
            if (email.isAttachedToWindow)
                email.windowInsetsController?.show(WindowInsets.Type.ime())
        },
        220,
    )
}

private fun MailActivity.types(p: Profile, key: String, title: String) {
    page("账户类型") { basics(key, title) }
    listOf("POP3", "IMAP", "Exchange").forEachIndexed { i, name ->
        val r = ListItemText(this)
        r.setTitle(name)
        r.groupPosition =
            when (i) {
                0 -> TOP
                1 -> MIDDLE
                else -> BOTTOM
            }
        r.setOnClickListener {
            if (i == 2) tip("暂不支持 Exchange 同步") else servers(p, key, title, i == 0)
        }
        append(r, 150, 30, if (i == 0) 36 else 0)
    }
    append(
        label("选择你的账户类型", 33.75f, 0xff999999.toInt()).apply { gravity = Gravity.CENTER },
        46,
        30,
        23,
    )
}

internal fun MailActivity.servers(
    p: Profile,
    key: String,
    title: String,
    pop: Boolean,
    existing: Long = 0,
) {
    page("服务器与密码") { if (existing == 0L) types(p, key, title) else accountSettings() }
    var anchor: ByteArray? = p.anchor
    fun section(text: String) {
        append(label(text, 33.75f, 0xff888888.toInt()), 46, 75, 38)
    }
    fun entry(hint: String, initial: String, pos: String, secret: Boolean = false): TextField {
        val box = horizontal()
        val e = TextField(this)
        embedded(e)
        e.hint = hint
        e.isSaveEnabled = false
        e.setSingleLine()
        e.filters = arrayOf(InputFilter.LengthFilter(512))
        e.setText(initial)
        if (secret)
            e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        editorStyle(box, pos)
        box.addView(e, LinearLayout.LayoutParams(0, px(52), 1f))
        if (!secret) clearButton(box, e)
        append(
            box,
            when (pos) {
                "single" -> 114
                "bottom" -> 112
                else -> 110
            },
            30,
            if (pos == "bottom") 0 else 15,
        )
        return e
    }
    section("邮箱")
    val address = entry("邮箱", p.address, "single")
    section("接收服务器用户名与密码")
    address.isEnabled = existing == 0L
    val username = entry("用户名", p.login, "top")
    val password = entry("密码", if (existing == 0L) p.secret else "", "bottom", true)
    section("接收服务器与端口")
    val incoming =
        entry(
            "接收服务器",
            if (pop && existing == 0L) "pop." + p.address.substringAfter('@') else p.incoming.host,
            "top",
        )
    val port =
        entry("端口", if (pop && existing == 0L) "995" else p.incoming.port.toString(), "bottom")
    fun security(initial: Boolean, field: TextField, receive: Boolean): () -> Boolean {
        var upgrade = initial
        val modes = listOf("SSL/TLS", "STARTTLS")
        val view = row(modes[if (initial) 1 else 0]) {}
        view.setOnClickListener {
            choose("安全类型", modes) { i ->
                upgrade = i == 1
                view.setTitle(modes[i])
                field.setText(
                    when {
                        !receive -> if (upgrade) "587" else "465"
                        pop -> if (upgrade) "110" else "995"
                        else -> if (upgrade) "143" else "993"
                    }
                )
            }
        }
        return { upgrade }
    }
    section("接收服务器安全类型")
    val startIn = security(p.incoming.upgrade, port, true)
    if (!pop) section("接收服务器路径前缀")
    val prefix = if (!pop) entry("可选", p.prefix, "single") else null
    section("发送服务器与端口")
    val outgoing = entry("发送服务器", p.outgoing.host, "top")
    val smtp = entry("端口", p.outgoing.port.toString(), "bottom")
    section("发送服务器安全类型")
    val startOut = security(p.outgoing.upgrade, smtp, false)
    val trust = row("指定服务器证书", if (anchor == null) "系统默认" else "已指定") {}
    trust.setOnClickListener {
        pickFiles { uris ->
            work(task = { readUri(uris.first(), 65536) }) { cert ->
                val encoded =
                    runCatching {
                            java.security.cert.CertificateFactory.getInstance("X.509")
                                .generateCertificate(cert.inputStream())
                                .encoded
                        }
                        .getOrElse {
                            tip("无法读取证书")
                            return@work
                        }
                val digest =
                    java.security.MessageDigest.getInstance("SHA-256").digest(encoded).joinToString(
                        ":"
                    ) {
                        "%02X".format(it)
                    }
                AlertDialog.Builder(this)
                    .setTitle("仅为此账户信任证书？")
                    .setMessage("请核实 SHA-256 指纹\n" + digest)
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确认") { _, _ ->
                        anchor = encoded
                        trust.setSubtitle("已指定")
                    }
                    .show()
            }
        }
    }
    address.requestFocus()
    address.setSelection(address.length())
    address.postDelayed(
        {
            if (address.isAttachedToWindow)
                address.windowInsetsController?.show(WindowInsets.Type.ime())
        },
        220,
    )
    action("下一步") {
        fun endpoint(host: TextView, port: TextView, upgrade: Boolean) =
            Endpoint(host.text.toString().trim(), port.text.toString().toInt(), upgrade)
        runCatching {
                val login = username.text.toString().trim()
                require(login.isNotEmpty() && password.length() > 0)
                verify(
                    Profile(
                        addresses(address.text.toString()).single(),
                        password.text.toString(),
                        endpoint(incoming, port, startIn()),
                        endpoint(outgoing, smtp, startOut()),
                        pop,
                        false,
                        anchor,
                        p.name,
                        p.note,
                        login,
                        prefix?.text?.toString().orEmpty(),
                    ),
                    existing,
                )
            }
            .onFailure { tip("请检查地址、用户名和端口") }
    }
}

private fun MailActivity.verify(p: Profile, existing: Long = 0) {
    if (verifying) return
    val currentPage = root
    verifying = true
    bar.setTitle("正在验证账户…")
    work(
        network,
        fail = {
            verifying = false
            if (root === currentPage) bar.setTitle("添加账户")
            tip(if (p.address.endsWith("@qq.com")) "请开启邮箱服务并使用 QQ 邮箱授权码" else "验证失败，请检查账号、证书和服务器设置")
        },
        task = {
            val active = OAuth.active(store, 0, p)
            Transport.send(active)
            Transport.pull(active, INBOX, { true }, { _, _, _ -> }, {})
            check(!isFinishing && !isDestroyed && root === currentPage)
            val id =
                if (existing == 0L) store.register(p)
                else {
                    store.updateServer(existing, p)
                    existing
                }
            SyncJob.schedule(this, store.users().first { it.id == id })
            id
        },
    ) { id ->
        verifying = false
        if (existing == 0L) added(id) else accountSettings()
    }
}
