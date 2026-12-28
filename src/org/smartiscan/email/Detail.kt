package org.smartiscan.email

import android.graphics.BitmapFactory
import android.view.*
import android.webkit.*
import android.widget.*
import java.io.ByteArrayInputStream

private fun decodePhoto(f: Attachment, edge: Int): android.graphics.Bitmap {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(f.bytes, 0, f.bytes.size, opts)
    require(opts.outWidth in 1..8192 && opts.outHeight in 1..8192)
    opts.inJustDecodeBounds = false
    while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize.coerceAtLeast(1) > edge) opts
        .inSampleSize = opts.inSampleSize.coerceAtLeast(1) * 2
    return requireNotNull(BitmapFactory.decodeByteArray(f.bytes, 0, f.bytes.size, opts))
}

private fun MailActivity.preview(f: Attachment, backToMessage: () -> Unit) {
    val image = f.type.startsWith("image/")
    if (!image && !f.type.startsWith("text/")) return tip("请保存后使用对应应用打开")
    page(f.name, up = backToMessage)
    val screen = root
    if (image)
        work(task = { decodePhoto(f, 2048) }) { b ->
            if (root === screen)
                append(
                    ImageView(this).apply {
                        setImageBitmap(b)
                        adjustViewBounds = true
                    }
                )
        }
    else append(label(String(f.bytes, 0, minOf(65536, f.bytes.size), Charsets.UTF_8)))
}

fun MailActivity.detail(m: Letter, row: Row?) {
    page(if (row == null) "邮件" else "", bottomTools = row != null) {
        if (row == null) finish() else inbox()
    }
    column.setBackgroundColor(-1)
    column.isFocusableInTouchMode = true
    column.requestFocus()
    fun participant(name: String, value: String) {
        val group = horizontal()
        group.setPadding(px(40), 0, px(40), 0)
        group.addView(label(name + ":", 33.75f, 0xffbbbbbb.toInt()), px(130), -1)
        val chip = label(mailName(value) + "  ›", 37.5f, 0xff4876d9.toInt())
        chip.setSingleLine()
        chip.ellipsize = android.text.TextUtils.TruncateAt.END
        chip.setPadding(px(25), 0, px(24), 0)
        chip.background =
            android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = px(38).toFloat()
                setColor(0xffe7efff.toInt())
                setStroke(px(2), 0xffcbdcff.toInt())
            }
        chip.contentDescription = value
        chip.setOnClickListener {
            org.smartiscan.ui.app.AlertDialog.Builder(this)
                .setTitle(name)
                .setMessage(value)
                .setPositiveButton("确定", null)
                .show()
        }
        group.addView(chip, -2, px(61))
        append(group, 88, 0, if (name == "发件人") 18 else 0)
    }
    participant("发件人", m.from)
    participant("收件人", m.to)
    if (m.cc.isNotBlank()) participant("抄送", m.cc)
    append(Space(this), 35, 0)
    divider()
    val subject = horizontal()
    subject.setPadding(px(40), 0, px(28), 0)
    val title =
        label(m.subject.ifEmpty { "(无主题)" }, 40f).apply {
            minHeight = px(90)
            setPadding(0, 0, 0, px(16))
        }
    subject.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
    append(subject, -2, 0)
    append(label(mailDate(m.date, true), 33.75f, 0xffbbbbbb.toInt()), 46, 40)
    append(Space(this), 8, 0)
    divider()
    val screen = root
    m.files.forEachIndexed { index, file ->
        val item =
            row(file.name, file.bytes.size.toString() + " B") {
                choose("附件", listOf("预览", "保存附件")) { i ->
                    if (i == 0) preview(file) { detail(m, row) }
                    else
                        pickFiles(file.name) { uris ->
                            work(
                                task = {
                                    requireNotNull(
                                            contentResolver.openOutputStream(uris.first(), "w")
                                        )
                                        .use { it.write(file.bytes) }
                                }
                            ) {
                                tip("附件已保存")
                            }
                        }
                }
            }
        if (options.wifi && index < 12 && file.type.startsWith("image/"))
            work(
                task = {
                    val manager =
                        getSystemService(android.net.ConnectivityManager::class.java)
                            ?: return@work null
                    val caps =
                        manager.getNetworkCapabilities(manager.activeNetwork) ?: return@work null
                    if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI))
                        runCatching { decodePhoto(file, 180) }.getOrNull()
                    else null
                }
            ) { photo ->
                if (photo != null && root === screen)
                    item.setIcon(android.graphics.drawable.BitmapDrawable(resources, photo))
            }
    }
    if (m.html.isBlank()) append(label(m.plain).apply { setTextIsSelectable(true) }, -2, 40, 40)
    else {
        val web = WebView(this)
        web.isFocusable = false
        web.isFocusableInTouchMode = false
        web.settings.apply {
            javaScriptEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
            blockNetworkImage = true
            loadsImagesAutomatically = options.images
            domStorageEnabled = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(false)
        }
        web.webViewClient =
            object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true

                override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest) =
                    WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(byteArrayOf()))
            }
        val policy =
            "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; img-src data:; style-src 'unsafe-inline'; form-action 'none'; base-uri 'none'; frame-src 'none'\">"
        web.loadDataWithBaseURL(null, policy + m.html, "text/html", "UTF-8", null)
        append(web, -2, 25, 35)
        val content = column
        val viewer = scroll
        viewer.isVerticalScrollBarEnabled = false
        viewer.post { viewer.scrollTo(0, 0) }
        leave = {
            content.removeView(web)
            web.stopLoading()
            web.destroy()
        }
    }
    if (row == null) return
    val a = row.account
    val id = row.id
    subject.addView(
        icon(
                if (row.flags and 2 == 0) "ic_tool_unfavorite" else "ic_tool_favorite",
                if (row.flags and 2 == 0) "加注旗标" else "取消旗标",
            ) {
                work(task = { store.flags(id, 2, row.flags and 2 == 0) }) {
                    if (root === screen) open(row.copy(flags = row.flags xor 2))
                }
            }
            .apply { if (row.flags and 2 == 0) alpha = .20f },
        px(90),
        px(90),
    )
    bar.addRightView(
        icon("ic_delete", "删除") {
                work(task = { store.move(id, "trash") }) { if (root === screen) inbox() }
            }
            .apply {
                layoutParams = RelativeLayout.LayoutParams(px(90), px(90))
                imageTintList = android.content.res.ColorStateList.valueOf(0xffff4848.toInt())
                background =
                    android.graphics.drawable
                        .GradientDrawable()
                        .apply {
                            cornerRadius = px(15).toFloat()
                            setColor(0xffffe7e7.toInt())
                        }
                        .let { android.graphics.drawable.InsetDrawable(it, 0, px(7), 0, px(7)) }
            }
    )
    val tools = horizontal()
    root.addView(tools, -1, px(120))
    fun tool(n: String, d: String, f: () -> Unit) {
        val cell = FrameLayout(this)
        cell.addView(icon(n, d, f), FrameLayout.LayoutParams(px(90), px(90), Gravity.CENTER))
        cell.setOnClickListener { f() }
        tools.addView(cell, LinearLayout.LayoutParams(0, -1, 1f))
    }
    fun reply(all: Boolean = false, forward: Boolean = false, quick: String = "") {
        val to = if (forward) "" else m.reply.ifBlank { m.from }
        val cc =
            if (all)
                runCatching {
                        addresses(m.to + "," + m.cc)
                            .filterNot { it.equals(user.address, true) || to.contains(it, true) }
                            .distinct()
                            .joinToString(", ")
                    }
                    .getOrDefault("")
            else ""
        val content =
            if (m.plain.isNotBlank()) m.plain else m.html.replace(Regex("<[^>]{0,500}>"), "")
        compose(
            Letter(
                to = to,
                cc = cc,
                subject = (if (forward) "转发：" else "回复：") + m.subject,
                parent = if (forward) "" else m.mid,
                plain =
                    quick + "\n\n" + m.from + "：\n> " + content.take(100000).replace("\n", "\n> "),
                files = if (forward) m.files else emptyList(),
            ),
            origin = row,
            flag = if (forward) 8 else 4,
        )
    }
    bar.addRightView(symbol(MailSymbol.TOOLS, "快速回复") { templates { reply(quick = it) } })
    bar.addRightView(
        symbol(MailSymbol.TASK, "添加任务") {
            val intent =
                android.content
                    .Intent(
                        android.content.Intent.ACTION_INSERT,
                        android.provider.CalendarContract.Events.CONTENT_URI,
                    )
                    .putExtra(android.provider.CalendarContract.Events.TITLE, m.subject)
            try {
                startActivity(intent)
            } catch (_: android.content.ActivityNotFoundException) {
                tip("没有可用的日历应用")
            }
        }
    )
    tool("ic_tool_mark_as_unread", "标为未读") {
        work(task = { store.flags(id, 1, false) }) { if (root === screen) inbox() }
    }
    tool("ic_tool_reply", "回复") { reply() }
    tool("ic_tool_reply_all", "回复全部") { reply(all = true) }
    tool("ic_tool_forward", "转发") { reply(forward = true) }
    tool("ic_tool_more", "更多") {
        choose("更多", listOf("快速回复", "添加重要联系人", "屏蔽发件人", "标为未读")) { i ->
            when (i) {
                0 -> templates { reply(quick = it) }
                1,
                2 ->
                    work(
                        task = {
                            store.listChange(a, if (i == 1) "vip" else "blocked", m.from, true)
                        }
                    ) {
                        inbox()
                    }
                else -> work(task = { store.flags(id, 1, false) }) { inbox() }
            }
        }
    }
}
