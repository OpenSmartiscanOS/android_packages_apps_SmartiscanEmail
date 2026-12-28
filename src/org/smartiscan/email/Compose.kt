package org.smartiscan.email

import android.content.*
import android.net.*
import android.provider.*
import android.text.*
import android.view.*
import android.widget.*
import java.util.UUID
import org.smartiscan.contacts.common.ContactMatcher
import org.smartiscan.ui.widget.TextField

fun MailActivity.readUri(uri: Uri, max: Int): ByteArray {
    require(
        uri.scheme == "content" &&
            uri.authority != null &&
            uri.authority != "org.smartiscan.email.search"
    )
    require(
        checkUriPermission(
            uri,
            android.os.Process.myPid(),
            android.os.Process.myUid(),
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
        ) == 0
    )
    return requireNotNull(contentResolver.openInputStream(uri)).limited(max)
}

private fun MailActivity.attachments(uris: List<Uri>, limit: Int): List<Attachment> {
    var remain = limit
    require(uris.size <= 32)
    return uris.map { u ->
        val bytes = readUri(u, remain)
        remain -= bytes.size
        val name =
            contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        Attachment(
            single(name ?: "附件").take(150),
            contentResolver.getType(u) ?: "application/octet-stream",
            bytes,
        )
    }
}

fun MailActivity.external(): Letter {
    val i = intent
    val mail = i.data?.takeIf { it.scheme == "mailto" }?.toString().orEmpty().take(32768)
    val args =
        if (mail.isEmpty()) null else Uri.parse("https://local/?" + mail.substringAfter('?', ""))
    fun param(k: String) = args?.getQueryParameter(k).orEmpty()
    fun persons(name: String, k: String) =
        (listOf(
                if (k == "to") Uri.decode(mail.substringAfter(':', "").substringBefore('?'))
                else "",
                param(k),
            ) + i.getStringArrayExtra(name).orEmpty().take(100))
            .filter { it.isNotBlank() }
            .joinToString(", ")
            .let(::single)
    val docs =
        buildList {
                if (i.action == Intent.ACTION_SEND_MULTIPLE)
                    addAll(
                        i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                            .orEmpty()
                            .take(33)
                    )
                else i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)?.let { add(it) }
                i.clipData?.let { clip ->
                    repeat(minOf(33, clip.itemCount)) {
                        clip.getItemAt(it).uri?.let { u -> add(u) }
                    }
                }
            }
            .distinct()
    return Letter(
        to = persons(Intent.EXTRA_EMAIL, "to"),
        cc = persons(Intent.EXTRA_CC, "cc"),
        bcc = persons(Intent.EXTRA_BCC, "bcc"),
        subject = single(i.getStringExtra(Intent.EXTRA_SUBJECT) ?: param("subject")).take(200),
        plain =
            (i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() ?: param("body")).take(MAX_TEXT),
        files = attachments(docs, MAX_FILES),
    )
}

fun MailActivity.templates(insert: (String) -> Unit) {
    work(task = { store.values(current, "quick") }) { values ->
        if (values.isEmpty()) tip("没有快速回复") else choose("插入快速回复", values) { insert(values[it]) }
    }
}

fun MailActivity.compose(
    m: Letter,
    draft: Long = 0,
    bccValue: String = m.bcc,
    origin: Row? = null,
    flag: Int = 0,
) {
    page("") {
        autosave?.invoke()
        inbox()
    }
    column.setBackgroundColor(-1)
    val screen = root
    val account = user
    val fields = mutableListOf<TextField>()
    val files = m.files.toMutableList()
    var dirty = false
    var saving = false
    var draftId = draft
    val mid = m.mid.ifBlank { "<" + UUID.randomUUID() + "@smartiscan.local>" }
    fun address(label: String, initial: String): LinearLayout {
        val group = horizontal()
        group.setBackgroundColor(-1)
        group.setPadding(px(40), 0, px(15), 0)
        group.addView(label(label + ":", 33.75f, 0xffbbbbbb.toInt()), px(130), -1)
        val text = TextField(this)
        embedded(text)
        text.setSingleLine()
        text.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        text.filters = arrayOf(InputFilter.LengthFilter(4096))
        text.setText(initial)
        fields += text
        group.addView(text, LinearLayout.LayoutParams(0, -1, 1f))
        val plus = symbol(MailSymbol.PLUS, "添加联系人") {}
        group.addView(plus, px(90), px(90))
        append(group, 133, 0)
        val suggestions = vertical()
        append(suggestions, -2, 0)
        fun suggest(show: Boolean) {
            if (!show && !options.contacts) return
            if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != 0) {
                if (show) requestPermissions(arrayOf(android.Manifest.permission.READ_CONTACTS), 1)
                return
            }
            val before = text.text.toString()
            val key = before.substringAfterLast(',').trim()
            if (key.isEmpty() && !show) {
                suggestions.removeAllViews()
                return
            }
            work(
                task = {
                    val results = mutableListOf<Pair<String, String>>()
                    contentResolver
                        .query(
                            ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                            arrayOf("display_name", "data1"),
                            null,
                            null,
                            "display_name ASC",
                        )
                        ?.use { c ->
                            while (results.size < 6 && c.position < 2000 && c.moveToNext()) {
                                val n = c.getString(0).orEmpty()
                                val addr = c.getString(1) ?: continue
                                if (
                                    key.isEmpty() ||
                                        addr.contains(key, true) ||
                                        ContactMatcher.match(key, n, emptyList()) != null
                                )
                                    results += n to addr
                            }
                        }
                    results
                }
            ) { list ->
                if (root === screen && before == text.text.toString()) {
                    suggestions.removeAllViews()
                    for ((n, addr) in list) {
                        val v = label("  " + n + "  " + addr, 32f)
                        suggestions.addView(v, -1, px(95))
                        v.setOnClickListener {
                            text.setText(
                                before.substringBeforeLast(',', "").let {
                                    if (it.isEmpty()) "" else it + ", "
                                } + addr + ", "
                            )
                            text.setSelection(text.length())
                            suggestions.removeAllViews()
                        }
                    }
                }
            }
        }
        text.changed {
            dirty = true
            suggest(false)
        }
        plus.setOnClickListener { suggest(true) }
        return group
    }
    address("收件人", m.to)
    val cc = address("抄送", m.cc)
    val bcc = address("密送", bccValue)
    if (m.cc.isBlank() && bccValue.isBlank()) {
        cc.visibility = View.GONE
        bcc.visibility = View.GONE
    }
    divider()
    val summary = horizontal()
    summary.setPadding(px(40), px(13), px(15), 0)
    val from =
        label("", 33.75f, 0xffbbbbbb.toInt()).apply {
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
        }
    summary.addView(from, LinearLayout.LayoutParams(0, -1, 1f))
    fun updateSummary() {
        from.text = (if (cc.visibility == View.GONE) "抄送/密送，" else "") + "发件人: " + account.address
    }
    updateSummary()
    fun toggleCopy() {
        cc.visibility = if (cc.visibility == View.GONE) View.VISIBLE else View.GONE
        bcc.visibility = cc.visibility
        updateSummary()
    }
    summary.addView(symbol(MailSymbol.DOWN, "详情", ::toggleCopy), px(90), px(90))
    summary.setOnClickListener { toggleCopy() }
    append(summary, 117, 0)
    divider()
    val subjectRow = horizontal()
    subjectRow.setPadding(px(40), 0, px(15), 0)
    subjectRow.addView(label("主    题:", 33.75f, 0xffbbbbbb.toInt()), px(132), -1)
    val subject = TextField(this)
    subject.contentDescription = "主题"
    subject.setSingleLine()
    subject.filters = arrayOf(InputFilter.LengthFilter(200))
    subject.setText(m.subject)
    subject.changed { dirty = true }
    embedded(subject)
    subjectRow.addView(subject, LinearLayout.LayoutParams(0, -1, 1f))
    append(subjectRow, 128, 0)
    divider()
    val tiles = vertical()
    append(tiles, -2, 0)
    fun render() {
        tiles.removeAllViews()
        files.forEach { file ->
            val t = label("  " + file.name + "  ×")
            t.setOnClickListener {
                files.remove(file)
                dirty = true
                render()
            }
            tiles.addView(t, -1, px(96))
        }
    }
    render()
    val body = TextField(this)
    embedded(body, 30, 25, true)
    body.gravity = Gravity.TOP
    body.setSingleLine(false)
    body.minHeight = px(850)
    body.filters = arrayOf(InputFilter.LengthFilter(MAX_TEXT))
    body.setText(
        m.plain +
            if (draft == 0L && account.signature.isNotEmpty()) "\n\n" + account.signature else ""
    )
    body.changed { dirty = true }
    append(body, -2, 0)
    subjectRow.addView(
        icon("ic_add_attachment", "添加附件") {
            pickFiles(multiple = true) { uris ->
                work(
                    task = {
                        require(files.size + uris.size <= 32)
                        attachments(uris, MAX_FILES - files.sumOf { it.bytes.size })
                    }
                ) {
                    files += it
                    dirty = true
                    render()
                }
            }
        },
        px(90),
        px(90),
    )
    val send = symbol(MailSymbol.SEND, "发送") {}
    bar.addRightView(send)
    bar.addRightView(
        symbol(MailSymbol.TOOLS, "插入快速回复") {
            templates { body.text?.insert(body.selectionStart.coerceAtLeast(0), it) }
        }
    )
    var sendAt = 0L
    val timing = horizontal()
    timing.visibility = View.GONE
    root.addView(timing, -1, px(120))
    val timeLabel = label("").apply { gravity = Gravity.CENTER }
    timing.addView(timeLabel, LinearLayout.LayoutParams(0, -1, 1f))
    val clear = label("取消定时").apply { gravity = Gravity.CENTER }
    timing.addView(clear, px(200), -1)
    clear.setOnClickListener {
        sendAt = 0
        timing.visibility = View.GONE
        send.contentDescription = "发送"
    }
    fun chooseTime() {
        val initial =
            java.util.Calendar.getInstance().apply {
                if (sendAt != 0L) timeInMillis = sendAt else add(java.util.Calendar.HOUR, 1)
            }
        android.app
            .DatePickerDialog(
                this,
                { _, year, month, day ->
                    android.app
                        .TimePickerDialog(
                            this,
                            { _, hour, minute ->
                                val picked =
                                    java.util.Calendar.getInstance().apply {
                                        clear()
                                        set(year, month, day, hour, minute)
                                    }
                                if (picked.timeInMillis <= System.currentTimeMillis())
                                    tip("定时发送时间需晚于当前时间")
                                else {
                                    sendAt = picked.timeInMillis
                                    timeLabel.text =
                                        "将于" +
                                            java.text
                                                .SimpleDateFormat(
                                                    "MM/dd HH:mm",
                                                    java.util.Locale.CHINA,
                                                )
                                                .format(picked.time) +
                                            "发送"
                                    timing.visibility = View.VISIBLE
                                    send.contentDescription = "定时发送"
                                }
                            },
                            initial.get(java.util.Calendar.HOUR_OF_DAY),
                            initial.get(java.util.Calendar.MINUTE),
                            true,
                        )
                        .show()
                },
                initial.get(java.util.Calendar.YEAR),
                initial.get(java.util.Calendar.MONTH),
                initial.get(java.util.Calendar.DAY_OF_MONTH),
            )
            .apply {
                datePicker.minDate = System.currentTimeMillis()
                setTitle("定时发送")
            }
            .show()
    }
    timeLabel.setOnClickListener { chooseTime() }
    send.setOnLongClickListener {
        chooseTime()
        true
    }
    fun persist(sendNow: Boolean, exit: Boolean) {
        if (saving || (!dirty && !sendNow && !exit)) return
        val due = if (sendNow) sendAt else 0L
        if (due != 0L && due <= System.currentTimeMillis()) return tip("定时发送时间需晚于当前时间")
        val values = fields.map { it.text.toString().trim().trimEnd(',') }
        val mail =
            Letter(
                account.address,
                values[0],
                values[1],
                subject.text.toString(),
                mid = mid,
                parent = m.parent,
                plain = body.text.toString(),
                files = files.toList(),
                bcc =
                    if (sendNow && options.bccSelf)
                        (values[2] + "," + account.address).trimStart(',')
                    else values[2],
            )
        if (
            sendNow &&
                runCatching { addresses(values.joinToString(",")).isNotEmpty() }
                    .getOrDefault(false) != true
        ) {
            tip("请检查收件人地址")
            return
        }
        saving = true
        send.isEnabled = false
        dirty = false
        work(
            fail = {
                saving = false
                dirty = true
                send.isEnabled = true
                tip("无法保存，请检查邮件大小和收件人")
            },
            task = {
                val id =
                    store.save(
                        account.id,
                        if (due != 0L) "scheduled" else if (sendNow) "queue" else "draft",
                        mail,
                        Wire.compose(mail),
                        replace = draftId,
                        sendAt = due,
                    )
                if (due != 0L) {
                    try {
                        SyncJob.scheduleDelayed(this, store, account.id)
                    } catch (e: Exception) {
                        store.cancelDelayed(account.id, id)
                        throw e
                    }
                } else if (sendNow) {
                    if (origin != null) store.flags(origin.id, flag, true)
                    SyncJob.schedule(this, account, true)
                }
                id
            },
        ) { id ->
            saving = false
            send.isEnabled = true
            draftId = id
            if (dirty && !sendNow) persist(false, false)
            if (root === screen && (exit || sendNow)) {
                autosave = null
                inbox()
                tip(if (due != 0L) "定时邮件已保存" else if (sendNow) "已加入发件箱" else "草稿已保存")
            }
        }
    }
    send.setOnClickListener { persist(true, true) }
    bar.addRightView(symbol(MailSymbol.COLLAPSE, "保存草稿并折叠邮件") { persist(false, true) })
    autosave = { persist(false, false) }
    if (
        draft == 0L &&
            (m.files.isNotEmpty() ||
                m.plain.isNotBlank() ||
                m.to.isNotBlank() ||
                m.subject.isNotBlank())
    )
        dirty = true
    val pendingSave = Runnable { if (root === screen) autosave?.invoke() }
    (fields + subject + body).forEach { input ->
        input.changed {
            body.removeCallbacks(pendingSave)
            body.postDelayed(pendingSave, 2500)
        }
    }
    leave = { body.removeCallbacks(pendingSave) }
    fields.first().requestFocus()
    fields.first().setSelection(fields.first().length())
}
