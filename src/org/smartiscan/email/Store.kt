package org.smartiscan.email

import android.accounts.*
import android.app.*
import android.content.*
import android.database.sqlite.*
import android.net.Uri
import android.security.keystore.*
import java.io.File
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.Executors
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

val worker = Executors.newSingleThreadExecutor()
val network = Executors.newSingleThreadExecutor()
const val TYPE = "org.smartiscan.email"
const val INBOX = "INBOX"
val searchUri: Uri by lazy { Uri.parse("content://org.smartiscan.email.search/messages") }
val folders =
    linkedMapOf(
        INBOX to "收件箱",
        "vip" to "重要收件箱",
        "starred" to "已加旗标",
        "unread" to "未读邮件",
        "sent" to "已发送邮件",
        "queue" to "正在发送",
        "scheduled" to "定时邮件",
        "draft" to "草稿",
        "trash" to "已删除邮件",
        "attached" to "邮件附件",
        "blocked" to "已屏蔽邮件",
    )

// Local folders and views cannot be destinations of a server-controlled fetch.
fun remoteMailbox(name: String) =
    name == INBOX || (name.length in 1..255 && name !in folders && name.none { it < ' ' })

data class User(
    val id: Long,
    val address: String,
    val note: String,
    val interval: Int,
    val signature: String,
    val notify: Boolean,
    val badges: Boolean,
    val boxes: List<String>,
    val name: String,
    val markExternal: Boolean,
)

data class Row(
    val id: Long,
    val account: Long,
    val sender: String,
    val title: String,
    val snippet: String,
    val date: String,
    val flags: Int,
    val folder: String,
    val attached: Boolean,
    val mid: String,
    val parent: String,
)

object Vault {
    @Synchronized
    private fun key(): java.security.Key {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return ks.getKey(TYPE, null)
            ?: KeyGenerator.getInstance("AES", "AndroidKeyStore")
                .apply {
                    init(
                        KeyGenParameterSpec.Builder(
                                TYPE,
                                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                            )
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .build()
                    )
                }
                .generateKey()
    }

    fun seal(user: String, value: String): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, key())
            updateAAD(user.toByteArray())
            iv + doFinal(value.toByteArray())
        }

    fun open(user: String, data: ByteArray): String =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
            updateAAD(user.toByteArray())
            String(doFinal(data, 12, data.size - 12), Charsets.UTF_8)
        }
}

class Store private constructor(val ctx: Context) : SQLiteOpenHelper(ctx, "mail.db", null, 3) {
    companion object {
        @Volatile private var instance: Store? = null

        fun get(c: Context): Store =
            instance
                ?: synchronized(this) {
                    instance ?: Store(c.applicationContext).also { instance = it }
                }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE users(id INTEGER PRIMARY KEY AUTOINCREMENT,address TEXT UNIQUE,secret BLOB,config TEXT,anchor BLOB,note TEXT,interval INTEGER DEFAULT 15,signature TEXT DEFAULT '',notify INTEGER DEFAULT 1,badges INTEGER DEFAULT 1,boxes TEXT DEFAULT '')"
        )
        db.execSQL(
            "CREATE TABLE messages(id INTEGER PRIMARY KEY AUTOINCREMENT,account INTEGER REFERENCES users ON DELETE CASCADE,source TEXT,uid TEXT,folder TEXT,sender TEXT,title TEXT,snippet TEXT,date TEXT,flags INTEGER,attached INTEGER,mid TEXT,parent TEXT,path TEXT,bcc TEXT,UNIQUE(account,source,uid))"
        )
        addSync(db)
        addSchedule(db)
        db.execSQL("CREATE INDEX by_folder ON messages(account,folder,id)")
        db.execSQL(
            "CREATE TABLE lists(account INTEGER REFERENCES users ON DELETE CASCADE,kind TEXT,value TEXT,PRIMARY KEY(account,kind,value))"
        )
    }

    private fun addSync(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN revision INTEGER NOT NULL DEFAULT 0")
    }

    private fun addSchedule(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN send_at INTEGER NOT NULL DEFAULT 0")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) addSync(db)
        if (oldVersion < 3) addSchedule(db)
    }

    val db
        get() = writableDatabase

    private fun changed() {
        ctx.contentResolver.notifyChange(searchUri, null)
    }

    fun users() =
        db.rawQuery(
                "SELECT id,address,note,interval,signature,notify,badges,boxes,config FROM users ORDER BY id",
                null,
            )
            .use { c ->
                buildList {
                    while (c.moveToNext()) {
                        // Offline search fixtures can have no transport configuration.
                        val display =
                            try {
                                JSONObject(c.getString(8) ?: "{}")
                            } catch (_: org.json.JSONException) {
                                JSONObject()
                            }
                        add(
                            User(
                                c.getLong(0),
                                c.getString(1),
                                c.getString(2),
                                c.getInt(3),
                                c.getString(4),
                                c.getInt(5) != 0,
                                c.getInt(6) != 0,
                                c.getString(7).lines().filter { it.isNotBlank() },
                                display.optString("name"),
                                display.optBoolean("markExternal"),
                            )
                        )
                    }
                }
            }

    private fun config(p: Profile) =
        JSONObject()
            .put("incoming", p.incoming.host)
            .put("inPort", p.incoming.port)
            .put("startIn", p.incoming.upgrade)
            .put("outgoing", p.outgoing.host)
            .put("outPort", p.outgoing.port)
            .put("startOut", p.outgoing.upgrade)
            .put("pop", p.pop)
            .put("oauth", p.oauth)
            .put("name", p.name)
            .put("login", p.login)
            .put("prefix", p.prefix)

    @Synchronized
    fun updateServer(id: Long, p: Profile) {
        val user = users().first { it.id == id && it.address == p.address }
        val v =
            ContentValues().apply {
                put("config", config(p).put("markExternal", user.markExternal).toString())
                put("secret", Vault.seal(p.address, p.secret))
                put("anchor", p.anchor)
            }
        check(db.update("users", v, "id=?", byId(id)) == 1)
    }

    fun register(p: Profile): Long {
        val json = config(p)
        val am = AccountManager.get(ctx)
        val a = Account(p.address, TYPE)
        require(am.addAccountExplicitly(a, null, null))
        try {
            db.beginTransaction()
            try {
                val id =
                    db.insertOrThrow(
                        "users",
                        null,
                        ContentValues().apply {
                            put("address", p.address)
                            put("note", p.note)
                            put("anchor", p.anchor)
                            put("secret", Vault.seal(p.address, p.secret))
                            put("config", json.toString())
                        },
                    )
                listOf("谢谢！", "已收到。", "稍后回复你。").forEach { listChange(id, "quick", it, true) }
                db.setTransactionSuccessful()
                return id
            } finally {
                db.endTransaction()
            }
        } catch (e: Exception) {
            am.removeAccountExplicitly(a)
            throw e
        }
    }

    fun profile(id: Long): Profile =
        db.rawQuery(
                "SELECT address,secret,config,anchor,note FROM users WHERE id=?",
                arrayOf(id.toString()),
            )
            .use { c ->
                check(c.moveToFirst())
                val user = c.getString(0)
                val j = JSONObject(c.getString(2))
                Profile(
                    user,
                    Vault.open(user, c.getBlob(1)),
                    Endpoint(j.getString("incoming"), j.getInt("inPort"), j.getBoolean("startIn")),
                    Endpoint(
                        j.getString("outgoing"),
                        j.getInt("outPort"),
                        j.getBoolean("startOut"),
                    ),
                    j.getBoolean("pop"),
                    j.getBoolean("oauth"),
                    if (c.isNull(3)) null else c.getBlob(3),
                    j.getString("name"),
                    c.getString(4),
                    j.optString("login", user),
                    j.optString("prefix", ""),
                )
            }

    fun identity(id: Long, name: String, note: String, signature: String, markExternal: Boolean) {
        db.beginTransaction()
        try {
            val config =
                db.rawQuery("SELECT config FROM users WHERE id=?", byId(id)).use { c ->
                    check(c.moveToFirst())
                    JSONObject(c.getString(0))
                }
            config.put("name", single(name)).put("markExternal", markExternal)
            db.execSQL(
                "UPDATE users SET config=?,note=?,signature=? WHERE id=?",
                arrayOf<Any>(config.toString(), single(note), signature, id),
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun option(id: Long, key: String, v: Any) {
        require(
            key in setOf("notify", "badges", "interval", "signature", "boxes", "note", "secret")
        )
        db.execSQL("UPDATE users SET " + key + "=? WHERE id=?", arrayOf<Any?>(v, id))
    }

    fun values(id: Long, kind: String) =
        db.rawQuery(
                "SELECT value FROM lists WHERE account=? AND kind=? ORDER BY rowid LIMIT 500",
                arrayOf(id.toString(), kind),
            )
            .use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    fun listChange(id: Long, kind: String, value: String, add: Boolean) {
        val v =
            if (kind == "quick") value.trim().take(2048) else addresses(value).single().lowercase()
        require(v.isNotEmpty())
        db.execSQL(
            if (add) "INSERT OR IGNORE INTO lists VALUES(?,?,?)"
            else "DELETE FROM lists WHERE account=? AND kind=? AND value=?",
            arrayOf<Any?>(id, kind, v),
        )
        if (kind == "blocked")
            db.execSQL(
                "UPDATE messages SET folder=? WHERE account=? AND folder=? AND lower(sender)=?",
                arrayOf<Any?>(if (add) kind else INBOX, id, if (add) INBOX else kind, v),
            )
        changed()
    }

    private fun dir(a: Long) = File(ctx.filesDir, "messages/" + a).apply { mkdirs() }

    private fun byId(id: Long) = arrayOf(id.toString())

    fun remove(u: User) {
        AccountManager.get(ctx).removeAccountExplicitly(Account(u.address, TYPE))
        ctx.getSystemService(NotificationManager::class.java)?.apply {
            cancel(u.id.toInt())
            for (badges in listOf(true, false)) deleteNotificationChannel(
                "mail." + u.id + "." + badges
            )
        }
        ctx.getSystemService(android.app.job.JobScheduler::class.java)
            ?.cancel(410000 + u.id.toInt())
        SyncJob.cancelDelayed(ctx, u.id)
        SyncJob.outbox(ctx).cancel(u.id.toInt())
        db.delete("users", "id=?", byId(u.id))
        dir(u.id).deleteRecursively()
        changed()
    }

    fun rows(a: Long, box: String, q: String = "", messageId: Long? = null): List<Row> {
        val where =
            when (box) {
                "unread" -> "folder='INBOX' AND flags&1=0"
                "starred" -> "flags&2!=0 AND folder NOT IN ('trash','blocked')"
                "attached" -> "attached=1 AND folder NOT IN ('trash','blocked')"
                "vip" ->
                    "folder='INBOX' AND lower(sender) IN (SELECT value FROM lists WHERE kind='vip' AND account=messages.account)"
                else -> "folder=?"
            }
        val args = mutableListOf(a.toString())
        if (where == "folder=?") args += box
        if (messageId != null) args += messageId.toString()
        args += q.take(200)
        return db.rawQuery(
                "SELECT id,account,sender,title,snippet,date,flags,folder,attached,mid,parent FROM messages WHERE account=? AND " +
                    where +
                    (if (messageId == null) ""
                    else
                        " AND id=? AND folder NOT IN ('blocked','trash','draft','queue','scheduled')") +
                    " AND instr(lower(title||sender||snippet),lower(?))>0 ORDER BY id DESC LIMIT 500",
                args.toTypedArray(),
            )
            .use { c ->
                buildList {
                    while (c.moveToNext()) add(
                        Row(
                            c.getLong(0),
                            c.getLong(1),
                            c.getString(2),
                            c.getString(3),
                            c.getString(4),
                            c.getString(5),
                            c.getInt(6),
                            c.getString(7),
                            c.getInt(8) != 0,
                            c.getString(9),
                            c.getString(10),
                        )
                    )
                }
            }
    }

    fun raw(id: Long) =
        db.rawQuery("SELECT account,path,bcc FROM messages WHERE id=?", byId(id)).use { c ->
            check(c.moveToFirst())
            File(dir(c.getLong(0)), c.getString(1)).inputStream().limited(MAX_RAW) to c.getString(2)
        }

    fun known(a: Long, box: String, uid: String) =
        db.rawQuery(
                "SELECT 1 FROM messages WHERE account=? AND source=? AND uid=?",
                arrayOf(a.toString(), box, uid),
            )
            .use { it.moveToFirst() }

    fun save(
        a: Long,
        box: String,
        m: Letter,
        raw: ByteArray,
        uid: String = UUID.randomUUID().toString(),
        flags: Int = 1,
        replace: Long = 0,
        sendAt: Long = 0,
    ): Long {
        require(if (box == "scheduled") sendAt > System.currentTimeMillis() else sendAt == 0L)
        val sender = single(m.from.substringAfterLast('<').substringBefore('>').trim()).take(254)
        val target =
            if (box == INBOX && sender.lowercase() in values(a, "blocked")) "blocked" else box
        val f = File(dir(a), UUID.randomUUID().toString())
        val v =
            ContentValues().apply {
                put("account", a)
                put("source", box)
                put("send_at", sendAt)
                put("uid", uid)
                put("folder", target)
                put("sender", sender)
                put("title", m.subject.take(512))
                put("snippet", messageSnippet(m))
                put(
                    "date",
                    if (sendAt > 0)
                        java.time.Instant.ofEpochMilli(sendAt)
                            .atZone(java.time.ZoneId.systemDefault())
                            .format(java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                    else m.date.take(80),
                )
                put("flags", flags)
                put("attached", m.files.isNotEmpty())
                put("mid", m.mid)
                put("parent", m.parent)
                put("path", f.name)
                put("bcc", m.bcc)
            }
        var old: File? = null
        val id =
            try {
                f.writeBytes(raw)
                if (replace > 0) {
                    val args = arrayOf(replace.toString(), a.toString())
                    val filter = "id=? AND account=? AND folder='draft'"
                    db.rawQuery("SELECT path FROM messages WHERE " + filter, args).use {
                        if (it.moveToFirst()) old = File(dir(a), it.getString(0))
                    }
                    check(db.update("messages", v, filter, args) == 1)
                    replace
                } else db.insertOrThrow("messages", null, v)
            } catch (e: Exception) {
                f.delete()
                throw e
            }
        old?.delete()
        changed()
        return id
    }

    fun menuCounts(a: Long) =
        db.rawQuery(
                "SELECT folder,count(*) FROM messages WHERE account=? AND folder IN ('draft','scheduled','queue') GROUP BY folder",
                byId(a),
            )
            .use { c -> buildMap { while (c.moveToNext()) put(c.getString(0), c.getInt(1)) } }

    fun nextDelayed(a: Long): Long? =
        db.rawQuery(
                "SELECT MIN(send_at) FROM messages WHERE account=? AND source='scheduled' AND folder IN ('scheduled','queue') AND send_at>0",
                byId(a),
            )
            .use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }

    fun cancelDelayed(a: Long, id: Long, destination: String = "draft"): Boolean {
        require(destination == "draft" || destination == "trash")
        val values =
            ContentValues().apply {
                put("folder", destination)
                put("source", "draft")
                put("send_at", 0L)
            }
        val canceled =
            db.update(
                "messages",
                values,
                "id=? AND account=? AND folder='scheduled' AND source='scheduled' AND send_at>0",
                arrayOf(id.toString(), a.toString()),
            ) == 1
        if (canceled) {
            changed()
            SyncJob.scheduleDelayed(ctx, this, a)
        }
        return canceled
    }

    fun move(id: Long, folder: String) {
        require(folder != "scheduled" && folder != "queue")
        db.execSQL(
            "UPDATE messages SET folder=?,revision=revision+1 WHERE id=? AND NOT (folder='scheduled' AND send_at>0)",
            arrayOf<Any?>(folder, id),
        )
        changed()
    }

    // Local conversation preference. Never upload a mute change as an IMAP flag edit.
    @Synchronized
    fun mute(account: Long, ids: List<Long>, muted: Boolean) {
        db.beginTransaction()
        try {
            for (id in ids) db.execSQL(
                "UPDATE messages SET flags=(flags&~16)|? WHERE id=? AND account=?",
                arrayOf(if (muted) 16 else 0, id, account),
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun mutedParent(account: Long, parent: String): Boolean =
        parent.isNotBlank() &&
            db.rawQuery(
                    "SELECT 1 FROM messages WHERE account=? AND mid=? AND flags&16!=0 LIMIT 1",
                    arrayOf(account.toString(), parent),
                )
                .use { it.moveToFirst() }

    fun flags(id: Long, mask: Int, set: Boolean) {
        db.execSQL(
            if (set) "UPDATE messages SET flags=flags|?,revision=revision+1 WHERE id=?"
            else "UPDATE messages SET flags=flags&~?,revision=revision+1 WHERE id=?",
            arrayOf<Any?>(mask, id),
        )
        changed()
    }

    @Synchronized
    fun deliverDelayed(id: Long) {
        val u = users().firstOrNull { it.id == id } ?: return
        val due = nextDelayed(id) ?: return
        if (due > System.currentTimeMillis()) return
        val p = OAuth.active(this, id, profile(id))
        val messages =
            db.rawQuery(
                    "SELECT id FROM messages WHERE account=? AND folder IN ('scheduled','queue') AND source='scheduled' AND sender=? AND send_at>0 AND send_at<=? ORDER BY send_at LIMIT 20",
                    arrayOf(id.toString(), u.address, System.currentTimeMillis().toString()),
                )
                .use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }
        for (message in messages) {
            // Claim the row before SMTP so cancellation and handoff cannot both win.
            val claim = ContentValues().apply { put("folder", "queue") }
            if (
                db.update(
                    "messages",
                    claim,
                    "id=? AND folder IN ('scheduled','queue') AND send_at>0 AND send_at<=?",
                    arrayOf(message.toString(), System.currentTimeMillis().toString()),
                ) != 1
            )
                continue
            try {
                deliver(p, message)
            } catch (e: Exception) {
                db.execSQL(
                    "UPDATE messages SET folder='scheduled' WHERE id=? AND folder='queue'",
                    arrayOf<Any?>(message),
                )
                throw e
            }
        }
    }

    private fun deliver(p: Profile, message: Long) {
        val (data, bcc) = raw(message)
        val m = Wire.parse(data)
        Transport.send(p, Letter(to = m.to, cc = m.cc, bcc = bcc), data)
        move(message, "sent")
    }

    @Synchronized
    fun sendQueue(id: Long) {
        drain(id, OAuth.active(this, id, profile(id)))
    }

    private fun drain(id: Long, p: Profile) {
        val outgoing =
            db.rawQuery(
                    "SELECT id FROM messages WHERE account=? AND folder='queue' AND source='queue' AND sender=? ORDER BY id LIMIT 20",
                    arrayOf(id.toString(), p.address),
                )
                .use { c -> buildList<Long> { while (c.moveToNext()) add(c.getLong(0)) } }
        for (message in outgoing) deliver(p, message)
        if (outgoing.size == 20) SyncJob.schedule(ctx, users().first { it.id == id }, true)
    }

    @Synchronized
    fun sync(id: Long, folder: String = INBOX) {
        require(remoteMailbox(folder))
        val u = users().first { it.id == id }
        val p = OAuth.active(this, id, profile(id))
        val sendFailure =
            try {
                drain(id, p)
                null
            } catch (e: Exception) {
                e
            }

        val versions = mutableMapOf<Long, Long>()
        val changes =
            db.rawQuery(
                    "SELECT id,uid,flags,folder,revision FROM messages WHERE account=? AND source=? AND folder!='blocked' AND revision>0 LIMIT 200",
                    arrayOf(id.toString(), folder),
                )
                .use { c ->
                    buildList {
                        while (c.moveToNext()) {
                            add(Change(c.getLong(0), c.getString(1), c.getInt(2), c.getString(3)))
                            versions[c.getLong(0)] = c.getLong(4)
                        }
                    }
                }
        var unread = 0
        val local = mutableMapOf<String, Int>()
        db.rawQuery(
                "SELECT uid,flags FROM messages WHERE account=? AND source=? ORDER BY id DESC LIMIT 50000",
                arrayOf(id.toString(), folder),
            )
            .use { c -> while (c.moveToNext()) local[c.getString(0)] = c.getInt(1) }

        Transport.pull(
            p,
            folder,
            { it in local || (local.size >= 50000 && known(id, folder, it)) },
            { uid, data, flags ->
                val m =
                    try {
                        Wire.parse(data)
                    } catch (_: IllegalArgumentException) {
                        return@pull
                    }
                val muted = mutedParent(id, m.parent)
                save(id, folder, m, data, uid, if (muted) flags or 16 else flags)
                if (
                    !muted &&
                        flags and 1 == 0 &&
                        m.from.substringAfterLast('<').substringBefore('>').trim().lowercase() !in
                            values(id, "blocked")
                )
                    unread++
            },
            { option(id, "boxes", it.joinToString("\n")) },
            changes,
            { uid, flags ->
                if (local[uid]?.and(3) != flags)
                    db.execSQL(
                        "UPDATE messages SET flags=(flags&~3)|? WHERE account=? AND source=? AND uid=? AND revision=0",
                        arrayOf<Any?>(flags, id, folder, uid),
                    )
            },
        ) { msg, destination, newUid ->
            if (destination != null && newUid != null)
                db.execSQL(
                    "UPDATE messages SET source=?,uid=? WHERE id=?",
                    arrayOf<Any?>(destination, newUid, msg),
                )

            db.execSQL(
                "UPDATE messages SET revision=0 WHERE id=? AND revision=?",
                arrayOf<Any?>(msg, versions[msg]),
            )
        }
        changed()
        if (unread > 0 && u.notify && folder == INBOX)
            Alerts.received(ctx, u, rows(id, "unread").size)
        sendFailure?.let { throw it }
    }
}
