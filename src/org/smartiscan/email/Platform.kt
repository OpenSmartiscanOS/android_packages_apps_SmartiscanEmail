package org.smartiscan.email

import android.accounts.*
import android.app.*
import android.app.job.*
import android.content.*
import android.database.Cursor
import android.media.AudioAttributes
import android.net.Uri
import android.os.*
import android.provider.Settings
import java.util.concurrent.TimeUnit

class SearchProvider : ContentProvider() {
    override fun onCreate() = true

    override fun getType(uri: Uri) = "vnd.android.cursor.dir/vnd.org.smartiscan.email"

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        args: Array<out String>?,
        order: String?,
    ): Cursor {
        val c = requireNotNull(context)
        c.enforceCallingOrSelfPermission("org.smartiscan.permission.READ_EMAIL_SEARCH", "Denied")
        if (
            Binder.getCallingUserHandle() != android.os.Process.myUserHandle() ||
                callingPackage != "org.smartiscan.search"
        )
            throw SecurityException()
        require(uri == searchUri && selection == null && order == null && args == null)
        val cols = arrayOf("_id", "subject", "sender")
        require(projection == null || projection.toList() == cols.toList())
        return Store.get(c)
            .db
            .rawQuery(
                "SELECT id AS _id,substr(title,1,160) AS subject,sender FROM messages WHERE folder NOT IN ('trash','blocked','draft','queue','scheduled') ORDER BY id DESC LIMIT 2048",
                null,
            )
            .also { it.setNotificationUri(c.contentResolver, uri) }
    }

    override fun insert(uri: Uri, v: ContentValues?): Uri? = throw UnsupportedOperationException()

    override fun update(
        uri: Uri,
        v: ContentValues?,
        where: String?,
        args: Array<out String>?,
    ): Int = throw UnsupportedOperationException()

    override fun delete(uri: Uri, where: String?, args: Array<out String>?): Int =
        throw UnsupportedOperationException()
}

class MailAuthenticator : Service() {
    private val auth by lazy {
        object : AbstractAccountAuthenticator(this) {
            fun no() =
                Bundle().apply {
                    putInt(
                        AccountManager.KEY_ERROR_CODE,
                        AccountManager.ERROR_CODE_UNSUPPORTED_OPERATION,
                    )
                }

            override fun addAccount(
                r: AccountAuthenticatorResponse,
                type: String,
                t: String?,
                f: Array<out String>?,
                o: Bundle?,
            ) =
                Bundle().apply {
                    putParcelable(
                        AccountManager.KEY_INTENT,
                        Intent(this@MailAuthenticator, AddAccountActivity::class.java)
                            .setAction("org.smartiscan.action.ADD_EMAIL")
                            .putExtra(AccountManager.KEY_ACCOUNT_AUTHENTICATOR_RESPONSE, r),
                    )
                }

            override fun editProperties(r: AccountAuthenticatorResponse, t: String) = no()

            override fun confirmCredentials(
                r: AccountAuthenticatorResponse,
                a: Account,
                o: Bundle?,
            ) = no()

            override fun getAuthToken(
                r: AccountAuthenticatorResponse,
                a: Account,
                t: String,
                o: Bundle?,
            ) = no()

            override fun getAuthTokenLabel(t: String) = "邮件"

            override fun updateCredentials(
                r: AccountAuthenticatorResponse,
                a: Account,
                t: String?,
                o: Bundle?,
            ) = no()

            override fun hasFeatures(
                r: AccountAuthenticatorResponse,
                a: Account,
                f: Array<out String>,
            ) = Bundle().apply { putBoolean(AccountManager.KEY_BOOLEAN_RESULT, false) }
        }
    }

    override fun onBind(i: Intent) = auth.iBinder
}

object Alerts {
    fun received(c: Context, u: User, count: Int) {
        val mgr = c.getSystemService(NotificationManager::class.java) ?: return
        val channel =
            NotificationChannel(
                "mail." + u.id + "." + u.badges,
                "新邮件",
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        channel.setShowBadge(u.badges)
        val sound =
            Settings.System.getString(c.contentResolver, "smartiscan_ringtone_email_receive")
        if (sound == "silent") channel.setSound(null, null)
        else if (sound?.startsWith("content://") == true)
            channel.setSound(
                Uri.parse(sound),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build(),
            )
        mgr.createNotificationChannel(channel)
        if (!mgr.areNotificationsEnabled()) return
        val open =
            PendingIntent.getActivity(
                c,
                u.id.toInt(),
                Intent(c, MailActivity::class.java).putExtra("account", u.id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        mgr.notify(
            u.id.toInt(),
            Notification.Builder(c, channel.id)
                .setContentTitle("新邮件")
                .setSmallIcon(android.R.drawable.ic_dialog_email)
                .setNumber(if (u.badges) count else 0)
                .setContentText(count.toString() + " 封未读邮件")
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build(),
        )
    }
}

class SyncJob : JobService() {
    companion object {
        private fun delayed(c: Context) =
            requireNotNull(c.getSystemService(JobScheduler::class.java))
                .forNamespace("org.smartiscan.email.delayed")

        fun cancelDelayed(c: Context, id: Long) = delayed(c).cancel(id.toInt())

        @Synchronized
        fun scheduleDelayed(c: Context, store: Store, id: Long) {
            val due = store.nextDelayed(id) ?: return cancelDelayed(c, id)
            val args =
                PersistableBundle().apply {
                    putLong("account", id)
                    putBoolean("delayed", true)
                }
            val job =
                JobInfo.Builder(id.toInt(), ComponentName(c, SyncJob::class.java))
                    .setPersisted(true)
                    .setMinimumLatency((due - System.currentTimeMillis()).coerceAtLeast(0L))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setExtras(args)
                    .build()
            check(delayed(c).schedule(job) == JobScheduler.RESULT_SUCCESS)
        }

        fun outbox(c: Context) =
            requireNotNull(c.getSystemService(JobScheduler::class.java))
                .forNamespace("org.smartiscan.email.outbox")

        fun schedule(c: Context, u: User, soon: Boolean = false) {
            val scheduler =
                if (soon) outbox(c) else c.getSystemService(JobScheduler::class.java) ?: return
            val key = if (soon) u.id.toInt() else 410000 + u.id.toInt()
            if (u.interval <= 0 && !soon) {
                scheduler.cancel(key)
                return
            }
            val args =
                PersistableBundle().apply {
                    putLong("account", u.id)
                    putBoolean("outbox", soon)
                }
            val delay = if (soon) 1000L else TimeUnit.MINUTES.toMillis(u.interval.toLong())
            scheduler.schedule(
                JobInfo.Builder(key, ComponentName(c, SyncJob::class.java))
                    .setPersisted(true)
                    .setMinimumLatency(delay)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setExtras(args)
                    .build()
            )
        }
    }

    override fun onStartJob(p: JobParameters): Boolean {
        network.execute {
            val id = p.extras.getLong("account")
            val s = Store.get(this)
            val delayed = p.extras.getBoolean("delayed")
            val outgoing = p.extras.getBoolean("outbox")
            val ok =
                runCatching {
                        if (outgoing) s.sendQueue(id)
                        else if (delayed) s.deliverDelayed(id) else s.sync(id)
                    }
                    .isSuccess
            val u = s.users().find { it.id == id }
            mainExecutor.execute {
                jobFinished(p, !ok && u != null)
                if (ok && !outgoing && u != null) {
                    if (delayed) worker.execute { runCatching { scheduleDelayed(this, s, id) } }
                    else schedule(this, u)
                }
            }
        }
        return true
    }

    override fun onStopJob(p: JobParameters) = true
}
