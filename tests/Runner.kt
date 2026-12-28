package org.smartiscan.email.tests

import android.app.Instrumentation
import android.os.Bundle
import java.util.Base64
import java.util.UUID
import org.smartiscan.email.*

/** Local synthetic accounts only. Never enumerate or modify real mailbox contents. */
class Runner : Instrumentation() {
    private lateinit var args: Bundle

    override fun onCreate(arguments: Bundle) {
        args = arguments
        start()
    }

    override fun onStart() {
        val output = Bundle()
        var stage = "start"
        try {
            val store = Store.get(targetContext)
            val addr = "p412@example.invalid"
            val existing = store.users().find { it.address == addr }
            if (args.getString("mode") == "cleanup") {
                store
                    .users()
                    .filter {
                        it.note == "P412 fixture" &&
                            it.address in listOf(addr, "p412-b@example.invalid")
                    }
                    .forEach { store.remove(it) }
                check(store.users().none { it.address in listOf(addr, "p412-b@example.invalid") })
            } else {
                require(existing == null && store.users().isEmpty())
                stage = "MIME"
                val m =
                    Letter(
                        addr,
                        addr,
                        subject = "中英文 test",
                        plain = "正文",
                        files = listOf(Attachment("文档.txt", "text/plain", byteArrayOf(1, 2, 3))),
                        bcc = "private@example.invalid",
                    )
                val raw = Wire.compose(m)
                check(!String(raw).contains(m.bcc))
                val parsed = Wire.parse(raw)
                check(
                    parsed.subject == m.subject &&
                        parsed.plain == m.plain &&
                        parsed.files.single().bytes.contentEquals(byteArrayOf(1, 2, 3))
                )
                val trust = Base64.getDecoder().decode(args.getString("cert"))
                val password = UUID.randomUUID().toString()
                fun profile(pop: Boolean = false, anchor: ByteArray? = trust) =
                    Profile(
                        addr,
                        password,
                        Endpoint("127.0.0.1", if (pop) 19413 else 19412),
                        Endpoint("127.0.0.1", 19414, true),
                        pop,
                        false,
                        anchor,
                        note = "P412 fixture",
                    )
                stage = "untrusted TLS"
                check(
                    runCatching { Transport.send(profile(anchor = null)) }.exceptionOrNull()
                        is javax.net.ssl.SSLException
                )
                stage = "POP3"
                var n = 0
                Transport.pull(
                    profile(true),
                    INBOX,
                    { false },
                    { _, data, _ ->
                        Wire.parse(data)
                        n++
                    },
                    {},
                )
                check(n > 0)
                stage = "SMTP STARTTLS"
                Transport.send(profile())
                stage = "SMTP TLS and IMAP/POP STARTTLS"
                for (pop in listOf(true, false)) {
                    val upgraded =
                        Profile(
                            addr,
                            password,
                            Endpoint("127.0.0.1", if (pop) 19416 else 19417, true),
                            Endpoint("127.0.0.1", 19415),
                            pop = pop,
                            oauth = !pop,
                            anchor = trust,
                        )
                    Transport.send(upgraded)
                    var received = 0
                    Transport.pull(
                        upgraded,
                        INBOX,
                        { false },
                        { _, _, _ -> received++ },
                        { check("queue" !in it) },
                    )
                    check(received == if (pop) 1 else 3)
                }
                stage = "register"
                val id = store.register(profile())
                check(store.profile(id).secret == password)
                stage = "IMAP"
                store.sync(id)
                store.sync(id)
                val rows = store.rows(id, INBOX)
                check(rows.size == 2)
                val mail = Wire.parse(store.raw(rows.last().id).first)
                check(mail.html.isNotEmpty() && mail.files.isNotEmpty())
                stage = "large attachment and folded header"
                val longSubject = "中文 📬".repeat(35)
                val data = ByteArray(70001) { it.toByte() }
                val longMail =
                    Wire.parse(
                        Wire.compose(
                            Letter(
                                subject = longSubject,
                                files =
                                    listOf(Attachment("long.bin", "application/octet-stream", data)),
                            )
                        )
                    )
                check(
                    longMail.subject == longSubject &&
                        longMail.files.single().bytes.contentEquals(data)
                )
                stage = "VIP and preferences"
                store.listChange(id, "vip", rows[0].sender, true)
                check(store.rows(id, "vip").single().id == rows[0].id)
                store.listChange(id, "vip", rows[0].sender, false)
                store.option(id, "signature", "样例签名")
                check(store.users().single { it.id == id }.signature == "样例签名")
                store.option(id, "signature", "")
                store.listChange(id, "quick", "收到，谢谢", true)
                check("收到，谢谢" in store.values(id, "quick"))
                store.listChange(id, "quick", "收到，谢谢", false)
                stage = "scheduler"
                val u = store.users().first { it.id == id }
                val scheduler =
                    requireNotNull(
                        targetContext.getSystemService(android.app.job.JobScheduler::class.java)
                    )
                val key = 410000 + id.toInt()
                SyncJob.schedule(targetContext, u)
                check(scheduler.getPendingJob(key)?.isPersisted == true)
                SyncJob.schedule(targetContext, u.copy(interval = 0))
                check(scheduler.getPendingJob(key) == null)
                stage = "draft"
                val d = store.save(id, "draft", m, raw)
                store.save(id, "queue", m, raw, replace = d)
                store.sync(id)
                check(store.rows(id, "sent").size == 1)
                stage = "star"
                store.flags(rows[0].id, 2, true)
                check(store.rows(id, "starred").size == 1)
                store.flags(rows[0].id, 2, false)
                stage = "trash"
                store.move(rows[0].id, "trash")
                check(store.rows(id, "trash").size == 1)
                store.move(rows[0].id, INBOX)
                stage = "queue isolation"
                check(
                    runCatching { store.sync(id, "queue") }.exceptionOrNull()
                        is IllegalArgumentException
                )
                stage = "IMAP move"
                store.move(rows[0].id, "Work")
                store.sync(id)
                store.sync(id, "Work")
                check(store.rows(id, "Work").single().id == rows[0].id)
                store.move(rows[0].id, INBOX)
                store.sync(id, "Work")
                store.sync(id)
                check(store.rows(id, INBOX).size == 2)
                stage = "reply"
                val original = rows.last()
                for (forward in listOf(false, true)) {
                    val outgoing =
                        Letter(
                            addr,
                            original.sender,
                            subject = if (forward) "转发" else "回复",
                            plain = "测试回信",
                            files = if (forward) mail.files else emptyList(),
                            parent = mail.mid,
                        )
                    store.save(id, "queue", outgoing, Wire.compose(outgoing))
                    store.sync(id)
                }
                check(store.rows(id, "sent").size == 3)
                stage = "scheduled delivery"
                val delayed = scheduler.forNamespace("org.smartiscan.email.delayed")
                val due = System.currentTimeMillis() + 3600000L
                val saved = store.save(id, "scheduled", m, raw, sendAt = due)
                SyncJob.scheduleDelayed(targetContext, store, id)
                SyncJob.schedule(targetContext, u.copy(interval = 0))
                check(delayed.getPendingJob(id.toInt())?.isPersisted == true)
                check(store.nextDelayed(id) == due && store.menuCounts(id)["scheduled"] == 1)
                store.sync(id)
                store.deliverDelayed(id)
                check(store.rows(id, "sent").size == 3)
                check(store.cancelDelayed(id, saved))
                check(!store.cancelDelayed(id, saved))
                check(delayed.getPendingJob(id.toInt()) == null)
                check(store.rows(id, "draft").single().id == saved)
                val dueId = store.save(id, "scheduled", m, raw, sendAt = due)
                store.db.execSQL("UPDATE messages SET send_at=1 WHERE id=?", arrayOf<Any?>(dueId))
                repeat(2) { store.deliverDelayed(id) }
                check(store.rows(id, "sent").size == 4 && store.nextDelayed(id) == null)
                check(!store.cancelDelayed(id, dueId))
                stage = "second account"
                val second = "p412-b@example.invalid"
                val other =
                    store.register(
                        Profile(
                            second,
                            password,
                            profile().incoming,
                            profile().outgoing,
                            anchor = trust,
                            note = "P412 fixture",
                        )
                    )
                try {
                    store.sync(other)
                    check(store.rows(other, INBOX).size == 2)
                    check(store.rows(other, "sent").isEmpty())
                } finally {
                    store.remove(store.users().first { it.id == other })
                }
                stage = "blocked"
                store.listChange(id, "blocked", rows[0].sender, true)
                check(store.rows(id, "blocked").isNotEmpty())
                store.listChange(id, "blocked", rows[0].sender, false)
            }
            output.putString("result", "PASS")
            finish(-1, output)
        } catch (e: Throwable) {
            output.putString(
                "result",
                "FAIL " +
                    stage +
                    " " +
                    e.javaClass.simpleName +
                    " " +
                    e.stackTrace.take(3).joinToString(),
            )
            finish(0, output)
        }
    }
}
