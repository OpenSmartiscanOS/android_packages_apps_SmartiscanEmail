package org.smartiscan.email.tests

import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.EditText
import android.widget.TextView
import java.io.File
import java.util.UUID
import kotlin.math.ceil
import org.json.JSONArray
import org.json.JSONObject
import org.smartiscan.email.AddAccountActivity
import org.smartiscan.email.MailActivity
import org.smartiscan.email.Store

/** Exercises only the account form with synthetic .invalid input, without verifying or saving it. */
internal class SetupUiTest(private val test: Instrumentation, private val session: String? = null) {
    private val results = JSONArray()
    private val evidence = File(test.targetContext.cacheDir,
        if (session == null) "p412-setup-" + UUID.randomUUID()
        else "p412-session-" + session.also { require(it.matches(Regex("[0-9a-f]{32}"))) })
    val evidencePath: String
        get() = evidence.absolutePath

    fun run(): String {
        check(Store.get(test.targetContext).users().isEmpty())
        check(evidence.mkdir())
        val activity =
            test.startActivitySync(
                Intent(test.targetContext, AddAccountActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ) as MailActivity
        try {
            await("provider list") {
                views(activity.window.decorView)
                    .filterIsInstance<TextView>()
                    .any { it.text == "添加账户" }
            }
            test.runOnMainSync {
                val other = views(activity.root).single { it.contentDescription == "其他邮箱" }
                check(other.isClickable && other.performClick())
            }
            await("basics layout") {
                activity.bar.getTitle() == "其他邮箱" &&
                    activity.bar.getRightView(0)?.let { it.isLaidOut && !it.isLayoutRequested } == true
            }
            var priorImeBottom = -1
            var stableIme = 0
            await("stable keyboard") {
                val insets = activity.root.rootWindowInsets
                val bottom = insets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0
                stableIme =
                    if (insets?.isVisible(WindowInsets.Type.ime()) == true &&
                        bottom > 0 && bottom == priorImeBottom) stableIme + 1 else 0
                priorImeBottom = bottom
                stableIme >= 3
            }
            record(activity, "empty", enabled = false)
            lateinit var fields: List<EditText>
            test.runOnMainSync {
                fields = views(activity.root).filterIsInstance<EditText>().toList()
                check(fields.size == 4 && fields[0].hasFocus())
                check(fields.all { it.text.isEmpty() })
                fields[0].setText("p412-ui@example.invalid")
            }
            record(activity, "address-only", enabled = false)
            test.runOnMainSync { fields[1].setText("synthetic-only") }
            record(activity, "enabled", enabled = true)
            test.runOnMainSync {
                val eye = views(activity.root).first { it.contentDescription == "显示密码" }
                check(fields[1].transformationMethod != null && eye.isClickable && eye.performClick())
                check(fields[1].transformationMethod == null)
                check(eye.contentDescription == "隐藏密码")
                check(fields[1].selectionStart == fields[1].length())
                check(eye.performClick())
                check(fields[1].transformationMethod != null)
                check(eye.contentDescription == "显示密码")
                fields[1].setText("")
            }
            record(activity, "cleared-password", enabled = false)
            test.runOnMainSync {
                fields[1].setText("synthetic-only")
                fields[0].setText("invalid")
            }
            record(activity, "invalid-address", enabled = false)
            test.runOnMainSync { fields[0].setText("p412-ui@example.invalid") }
            record(activity, "restored-input", enabled = true)
            if (session != null) {
                val pid = android.os.Process.myPid()
                val expectedEmail = "p412-ui@example.invalid"
                val expectedPassword = "synthetic-only"
                fun state(name: String): JSONObject {
                    check(fields[0].text.toString() == expectedEmail)
                    check(fields[1].text.toString() == expectedPassword)
                    check(fields[1].transformationMethod != null)
                    return JSONObject().put("phase", name).put("pid", pid)
                        .put("input_preserved", true).put("password_hidden", true)
                        .put("theme", org.smartiscan.sdk.theme.ThemeManager.from(test.targetContext).current?.id)
                }
                fun publish(name: String) {
                    val value = onMain { state(name) }
                    val tmp = File(evidence, name + ".json.tmp")
                    tmp.writeText(value.toString())
                    check(tmp.renameTo(File(evidence, name + ".json")))
                }
                onMain {
                    check(org.smartiscan.sdk.theme.ThemeManager.from(test.targetContext).current?.id ==
                        "org.smartiscan.a11.launcher.aero")
                }
                publish("aero-ready")
                for ((name, themeId) in listOf(
                    "default" to "org.smartiscan.default",
                    "aero-return" to "org.smartiscan.a11.launcher.aero")) {
                    val signal = File(evidence, "continue-" + name)
                    val deadline = SystemClock.elapsedRealtime() + 240000L
                    while (!signal.exists() && SystemClock.elapsedRealtime() < deadline)
                        SystemClock.sleep(100)
                    check(signal.readText().trim() == session)
                    await("theme " + name) {
                        org.smartiscan.sdk.theme.ThemeManager.from(test.targetContext).current?.id == themeId
                    }
                    record(activity, "session-" + name, enabled = true)
                    publish(name)
                }
            }
            test.runOnMainSync {
                val next = activity.bar.getRightView(0)!!
                check(next.isEnabled && next.performClick())
            }
            await("account types without network verification") {
                activity.bar.getTitle() == "账户类型" &&
                    views(activity.root).filterIsInstance<TextView>().any { it.text == "POP3" } &&
                    views(activity.root).filterIsInstance<TextView>().any { it.text == "IMAP" }
            }
            check(Store.get(test.targetContext).users().isEmpty())
            return JSONObject()
                .put("passed", true)
                .put("states", results)
                .put("cases", results.length())
                .put("account_created", false)
                .put("evidence", evidence.absolutePath)
                .toString()
        } finally {
            test.runOnMainSync { activity.finish() }
            test.waitForIdleSync()
        }
    }

    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        test.runOnMainSync { result = runCatching(block) }
        return requireNotNull(result).getOrThrow()
    }

    private fun await(label: String, condition: () -> Boolean) {
        repeat(100) {
            var ready = false
            test.runOnMainSync { ready = condition() }
            if (ready) return
            SystemClock.sleep(100)
        }
        error("Timed out waiting for " + label)
    }

    private fun record(activity: MailActivity, label: String, enabled: Boolean) {
        test.waitForIdleSync()
        if (label == "empty" || label == "enabled" || label.startsWith("session-")) capture(label)
        test.runOnMainSync {
            val next = activity.bar.getRightView(0) as TextView
            val layout = requireNotNull(next.layout)
            val where = IntArray(2)
            next.getLocationOnScreen(where)
            check(next.text.toString() == "下一步" && next.isEnabled == enabled)
            check(layout.lineCount == 1 && layout.getEllipsisCount(0) == 0) {
                "next-label-ellipsized"
            }
            check(layout.getLineStart(0) == 0 && layout.getLineEnd(0) == next.length())
            val desired = ceil(android.text.Layout.getDesiredWidth(next.text, next.paint)).toInt()
            val available = next.width - next.compoundPaddingLeft - next.compoundPaddingRight
            check(available >= desired)
            check(where[0] == activity.px(895) && where[1] == activity.px(120))
            check(next.width == activity.px(185) && next.height == activity.px(120))
            results.put(
                JSONObject()
                    .put("state", label)
                    .put("enabled", enabled)
                    .put("left", where[0])
                    .put("top", where[1])
                    .put("width", next.width)
                    .put("height", next.height)
                    .put("padding_left", next.paddingLeft)
                    .put("padding_right", next.paddingRight)
                    .put("desired_text_width", desired)
                    .put("available_text_width", available)
                    .put("ellipsis", layout.getEllipsisCount(0))
                    .put("text_size", next.textSize)
            )
        }
    }

    private fun capture(label: String) {
        val bitmap = requireNotNull(test.uiAutomation.takeScreenshot())
        try {
            File(evidence, label + ".png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun views(root: View): Sequence<View> = sequence {
        yield(root)
        if (root is ViewGroup)
            for (i in 0 until root.childCount) yieldAll(views(root.getChildAt(i)))
    }
}
