package org.smartiscan.email.tests

import android.app.Activity
import android.content.*
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File

// The test package owns these two immutable examples. No shared storage is involved.
private val examples =
    mapOf(
        "sample.eml" to
            "From: sample@example.invalid, author@example.invalid\r\nSender: sample@example.invalid\r\nTo: p412@example.invalid, other@example.invalid\r\nSubject: EML fixture\r\nContent-Type: text/plain; charset=utf-8\r\n\r\n本地邮件正文",
        "notes.txt" to "第二个附件",
    )

class Samples : ContentProvider() {
    override fun onCreate() = true

    private fun name(uri: Uri) =
        requireNotNull(uri.lastPathSegment).also { require(it in examples) }

    override fun getType(uri: Uri) =
        if (name(uri).endsWith("eml")) "message/rfc822" else "text/plain"

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        args: Array<out String>?,
        order: String?,
    ) = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf(name(uri))) }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        require(mode == "r")
        val file = File(requireNotNull(context).cacheDir, name(uri))
        file.writeText(examples.getValue(file.name))
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException()

    override fun update(
        uri: Uri,
        values: ContentValues?,
        s: String?,
        args: Array<out String>?,
    ): Int = throw UnsupportedOperationException()

    override fun delete(uri: Uri, s: String?, args: Array<out String>?): Int =
        throw UnsupportedOperationException()
}

class SampleSender : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val app = "org.smartiscan.email"
        val uris =
            ArrayList(
                examples.keys.map {
                    Uri.parse("content://org.smartiscan.email.tests.samples/" + it)
                }
            )
        val send =
            when (intent.getStringExtra("case")) {
                "calendar" ->
                    Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:guest@example.invalid"))
                        .putExtra(Intent.EXTRA_CC, arrayOf("team@example.invalid"))
                        .putExtra(Intent.EXTRA_SUBJECT, "日历会议")
                        .putExtra(Intent.EXTRA_TEXT, "会议正文")
                "share" ->
                    Intent(Intent.ACTION_SEND_MULTIPLE)
                        .setType("*/*")
                        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                "one" ->
                    Intent(Intent.ACTION_SEND)
                        .setType("message/rfc822")
                        .putExtra(Intent.EXTRA_STREAM, uris.first())
                else -> Intent(Intent.ACTION_VIEW).setDataAndType(uris.first(), "message/rfc822")
            }
        send.setPackage(app).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(send)
        finish()
    }
}
