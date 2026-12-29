package org.smartiscan.email

import android.accounts.*
import android.app.Activity
import android.content.*
import android.net.Uri
import android.os.*
import android.text.*
import android.util.TypedValue
import android.view.*
import android.widget.*
import java.util.concurrent.Executor
import org.smartiscan.sdk.theme.ThemeManager
import org.smartiscan.ui.*
import org.smartiscan.ui.app.AlertDialog
import org.smartiscan.ui.widget.*
import org.smartiscan.ui.widget.ListItem.GroupPosition.*

class EmlViewerActivity : MailActivity()

class SearchResult : MailActivity()

class AddAccountActivity : MailActivity()

class MailSettingsActivity : MailActivity()

data class MailOptions(
    val primary: Long = 0,
    val bccSelf: Boolean = false,
    val wifi: Boolean = false,
    val images: Boolean = true,
    val contacts: Boolean = true,
)

open class MailActivity : Activity() {
    var options = MailOptions()

    fun saveOptions() {
        val copy = options
        worker.execute {
            getSharedPreferences("mail", MODE_PRIVATE)
                .edit()
                .putLong("primary", copy.primary)
                .putBoolean("bccSelf", copy.bccSelf)
                .putBoolean("wifi", copy.wifi)
                .putBoolean("images", copy.images)
                .putBoolean("contacts", copy.contacts)
                .apply()
        }
    }

    val store by lazy { Store.get(this) }
    val theme by lazy { ThemeManager.from(this) }
    private val listener =
        ThemeManager.ThemeListener { window.decorView.post { if (!isDestroyed) refreshTheme() } }
    private val bindings = mutableListOf<() -> Unit>()
    var users = listOf<User>()
    var current = 0L
    val user
        get() = users.first { it.id == current }

    lateinit var root: LinearLayout
    lateinit var bar: TitleBar
    lateinit var column: LinearLayout
    lateinit var scroll: ScrollView
    var back: () -> Unit = { finish() }
    var leave: (() -> Unit)? = null
    var autosave: (() -> Unit)? = null
    var pick: ((List<Uri>) -> Unit)? = null
    private var response: AccountAuthenticatorResponse? = null
    var gesture: ((MotionEvent) -> Unit)? = null

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val watch = gesture
        val handled = super.dispatchTouchEvent(ev)
        if (watch === gesture) watch?.invoke(ev)
        return handled
    }

    var verifying = false
    var folder = INBOX
    var query = ""
    var pending: Letter? = null

    fun px(n: Int) = Design.px(this, n.toFloat())

    fun <T> work(
        executor: Executor = worker,
        fail: () -> Unit = { tip("操作未完成，请检查设置后重试") },
        task: () -> T,
        done: (T) -> Unit = {},
    ) {
        executor.execute {
            val r = runCatching(task)
            mainExecutor.execute { if (!isDestroyed && !isFinishing) r.fold(done) { fail() } }
        }
    }

    fun tip(s: String) =
        TipToast.makeText(this, s, TipToast.DURATION_SHORT, TipToast.STYLE_STANDARD).show(this)

    fun choose(title: String, items: List<String>, action: (Int) -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(items.toTypedArray()) { _, i -> action(i) }
            .setNegativeButton("取消", null)
            .show()
    }

    fun ask(title: String, old: String = "", action: (String) -> Unit) {
        val e =
            TextField(this).apply {
                setText(old)
                filters = arrayOf(InputFilter.LengthFilter(2048))
            }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(e)
            .setPositiveButton("确定") { _, _ -> action(e.text.toString().trim()) }
            .setNegativeButton("取消", null)
            .show()
    }

    fun bindWhileAttached(view: View, f: () -> Unit) {
        view.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    bind(f)
                }

                override fun onViewDetachedFromWindow(v: View) {
                    bindings.remove(f)
                }
            }
        )
    }

    fun bind(f: () -> Unit) {
        bindings += f
        f()
    }

    fun refreshTheme() {
        bindings.toList().forEach { it() }
    }

    fun embedded(text: TextField, left: Int = 0, top: Int = 0, white: Boolean = false) {
        bind {
            text.post {
                if (white) text.setBackgroundColor(-1) else text.background = null
                text.setPadding(px(left), px(top), px(left), px(top))
            }
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { back() }
        runCatching { route() }
            .onFailure {
                tip("无法打开邮件")
                finish()
            }
    }

    override fun onStart() {
        super.onStart()
        theme.addListener(mainExecutor, listener)
        refreshTheme()
    }

    override fun onStop() {
        autosave?.invoke()
        theme.removeListener(listener)
        super.onStop()
    }

    override fun onDestroy() {
        leave?.invoke()
        if (isFinishing) response?.onError(AccountManager.ERROR_CODE_CANCELED, "取消")
        super.onDestroy()
    }

    fun route() {
        if (this is EmlViewerActivity) {
            val uri = requireNotNull(intent.data)
            work(
                task = { Wire.parse(readUri(uri, MAX_RAW)) },
                fail = {
                    tip("无法读取邮件文件")
                    finish()
                },
            ) {
                detail(it, null)
            }
            return
        }
        val add = this is AddAccountActivity
        if (add)
            response =
                intent.getParcelableExtra(
                    AccountManager.KEY_ACCOUNT_AUTHENTICATOR_RESPONSE,
                    AccountAuthenticatorResponse::class.java,
                )
        query = intent.getStringExtra("query").orEmpty().take(200)
        val write =
            intent.action in
                listOf(
                    Intent.ACTION_SEND,
                    Intent.ACTION_SENDTO,
                    Intent.ACTION_SEND_MULTIPLE,
                    "android.nfc.action.NDEF_DISCOVERED",
                    "org.smartiscan.action.CALENDAR_TO_EMAIL",
                ) || intent.data?.scheme == "mailto"
        work(
            fail = {
                tip("无法打开邮件或附件")
                finish()
            },
            task = {
                val prefs = getSharedPreferences("mail", MODE_PRIVATE)
                options =
                    MailOptions(
                        prefs.getLong("primary", 0),
                        prefs.getBoolean("bccSelf", false),
                        prefs.getBoolean("wifi", false),
                        prefs.getBoolean("images", true),
                        prefs.getBoolean("contacts", true),
                    )
                if (write) pending = external()
                store.users()
            },
        ) { all ->
            users = all
            current =
                all.find { it.id == intent.getLongExtra("account", options.primary) }?.id
                    ?: all.firstOrNull()?.id
                    ?: 0
            if (this is MailSettingsActivity) settings()
            else if (add || all.isEmpty()) welcome()
            else if (this is SearchResult) openResult(intent.getLongExtra("message", 0))
            else if (write) compose(pending.also { pending = null } ?: Letter()) else inbox()
        }
    }

    fun added(id: Long) {
        work(task = { store.users() }) { all ->
            users = all
            current = id
            folder = INBOX
            response?.let {
                it.onResult(
                    Bundle().apply {
                        putString(AccountManager.KEY_ACCOUNT_NAME, user.address)
                        putString(AccountManager.KEY_ACCOUNT_TYPE, TYPE)
                    }
                )
                response = null
                finish()
                return@work
            }
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != 0)
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 8)
            val m = pending
            pending = null
            if (m != null) compose(m)
            else {
                inbox()
                refreshBox(id)
            }
        }
    }

    fun page(title: String, bottomTools: Boolean = false, up: (() -> Unit)? = null) {
        gesture = null
        leave?.invoke()
        leave = null
        autosave = null
        bindings.clear()
        back = up ?: { finish() }
        root = vertical()
        root.clipChildren = true
        root.clipToPadding = true
        root.setOnApplyWindowInsetsListener { v, i ->
            val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            // The toolbar can extend behind a gesture handle. Keep tappable navigation,
            // cutouts and the keyboard outside the controls.
            val safe =
                i.getInsets(
                    WindowInsets.Type.tappableElement() or
                        WindowInsets.Type.displayCutout() or
                        WindowInsets.Type.ime()
                )
            val bottom = if (bottomTools && b.bottom <= px(60)) safe.bottom else b.bottom
            v.setPadding(b.left, b.top, b.right, bottom)
            i
        }
        root.setBackgroundColor(-1)
        bar = TitleBar(this)
        bar.setTitle(title)
        bar.setShadowVisible(true)
        bar.translationZ = Design.pxF(this, 1f)
        if (up != null)
            bar.addLeftIcon("widget.titlebar.back").apply {
                contentDescription = "返回"
                setOnClickListener { back() }
            }
        root.addView(bar, -1, px(120))
        column = vertical()
        scroll = ScrollView(this)
        scroll.clipChildren = true
        scroll.clipToPadding = true
        scroll.isFillViewport = true
        scroll.addView(column, -1, -2)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        bind {
            scroll.background = PageBackground.create(this)
            scroll.setPadding(0, 0, 0, 0)
        }
        setContentView(root)
    }

    fun vertical() =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

    fun horizontal() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }

    fun label(value: String, size: Float = 37.5f, color: Int = 0xff343434.toInt()) =
        TextView(this).apply {
            text = value
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, Design.textPx(context, size))
            gravity = Gravity.CENTER_VERTICAL
            bindWhileAttached(this) { typeface = Fonts.typeface(context, Fonts.WEIGHT_REGULAR) }
        }

    fun append(v: View, h: Int = -2, margin: Int = 30, top: Int = 0) {
        column.addView(
            v,
            LinearLayout.LayoutParams(-1, if (h > 0) px(h) else h).apply {
                setMargins(px(margin), px(top), px(margin), 0)
            },
        )
    }

    fun action(s: String, right: Boolean = true, click: () -> Unit): SmallButton {
        val b =
            SmallButton(this).apply {
                text = s
                if (right) buttonStyle = SmallButton.Style.HIGHLIGHT
                setOnClickListener { click() }
            }
        if (right) bar.addRightView(b) else bar.addLeftView(b)
        return b
    }

    fun row(title: String, sub: String = "", go: () -> Unit): ListItemText {
        val r = ListItemText(this)
        r.setTitle(title)
        r.setSubtitle(sub)
        r.groupPosition = SINGLE
        r.setOnClickListener { go() }
        append(r, 150, 30, 15)
        return r
    }

    fun icon(name: String, desc: String, go: () -> Unit) =
        ImageView(this).apply {
            contentDescription = desc
            bindWhileAttached(this) {
                val art = theme.getDrawable("app.email." + name)
                val inset = if (art == null && name == "ic_tool_creat") px(16) else 0
                setPadding(0, inset, 0, inset)
                setImageDrawable(
                    art
                        ?: getDrawable(
                            when (name) {
                                "ic_tool_creat" -> android.R.drawable.ic_menu_edit
                                "ic_tool_refresh" -> android.R.drawable.ic_popup_sync
                                "ic_tool_options" -> android.R.drawable.ic_menu_agenda
                                "ic_tool_mark_as_read",
                                "ic_tool_mark_as_unread" -> android.R.drawable.ic_dialog_email
                                "ic_reply",
                                "ic_tool_reply" -> android.R.drawable.ic_menu_revert
                                "ic_tool_reply_all" -> android.R.drawable.ic_menu_share
                                "ic_tool_forward" -> android.R.drawable.ic_menu_send
                                "ic_tool_favorite" -> android.R.drawable.btn_star_big_on
                                "ic_tool_unfavorite" -> android.R.drawable.btn_star_big_off
                                "ic_folder" -> android.R.drawable.ic_menu_save
                                "ic_delete" -> android.R.drawable.ic_menu_delete
                                "ic_mute" -> android.R.drawable.ic_lock_silent_mode
                                "ic_unmute" -> android.R.drawable.ic_lock_silent_mode_off
                                "ic_add_attachment" -> android.R.drawable.ic_menu_add
                                "ic_change_account" -> android.R.drawable.ic_menu_rotate
                                else -> android.R.drawable.ic_menu_more
                            }
                        )
                )
            }
            setOnClickListener { go() }
        }

    fun button(text: String, go: () -> Unit) =
        LongButton(this).also {
            it.text = text
            it.setOnClickListener { go() }
            append(it, 125, 30, 30)
        }

    fun pickFiles(save: String? = null, multiple: Boolean = false, done: (List<Uri>) -> Unit) {
        pick = done
        val i =
            Intent(if (save == null) Intent.ACTION_OPEN_DOCUMENT else Intent.ACTION_CREATE_DOCUMENT)
                .setType(if (save == null) "*/*" else "application/octet-stream")
                .addCategory(Intent.CATEGORY_OPENABLE)
        if (save != null) i.putExtra(Intent.EXTRA_TITLE, save)
        if (multiple) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        try {
            startActivityForResult(i, 9)
        } catch (_: ActivityNotFoundException) {
            tip("无法打开文件选择器")
        }
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        if (code != 9) return
        val callback = pick
        pick = null
        if (result != RESULT_OK || data == null) return
        val list =
            buildList<Uri> {
                    data.data?.let { add(it) }
                    data.clipData?.let { clip ->
                        repeat(minOf(clip.itemCount, 32)) {
                            clip.getItemAt(it).uri?.let { u -> add(u) }
                        }
                    }
                }
                .distinct()
                .filter { it.scheme == "content" }
        if (list.isNotEmpty()) callback?.invoke(list)
    }
}

fun TextView.changed(f: () -> Unit) {
    addTextChangedListener(
        object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(s: Editable?) = f()
        }
    )
}
