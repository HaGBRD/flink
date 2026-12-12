package de.sash.flink

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.URLUtil
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONArray
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebResponse
import java.lang.ref.WeakReference
import kotlin.concurrent.thread

const val HOME = "resource://android/assets/start.html"
const val SEARCH = "https://duckduckgo.com/?q="   // Suchmaschine hier ändern, z. B. "https://www.google.com/search?q="

class MainActivity : AppCompatActivity() {

    private lateinit var runtime: GeckoRuntime
    private lateinit var prefs: SharedPreferences
    private lateinit var root: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var toolbar: LinearLayout
    private lateinit var progress: ProgressBar
    private lateinit var geckoView: GeckoView
    private lateinit var urlInput: EditText
    private lateinit var lockIcon: ImageView
    private lateinit var btnReload: ImageButton
    private lateinit var tabCount: TextView

    private val tabs = mutableListOf<Tab>()
    private var current: Tab? = null
    private var fullscreen = false

    // ---------- Datei-Upload für Webseiten ----------
    private var pendingFile: Pair<FilePrompt, GeckoResult<PromptResponse>>? = null
    private val filePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val (prompt, result) = pendingFile ?: return@registerForActivityResult
        pendingFile = null
        val uris = mutableListOf<Uri>()
        val data = res.data
        if (res.resultCode == RESULT_OK && data != null) {
            val clip = data.clipData
            if (clip != null) for (i in 0 until clip.itemCount) uris += clip.getItemAt(i).uri
            else data.data?.let { uris += it }
        }
        result.complete(
            when {
                uris.isEmpty() -> prompt.dismiss()
                uris.size == 1 -> prompt.confirm(this, uris[0])
                else -> prompt.confirm(this, uris.toTypedArray())
            }
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        prefs = getSharedPreferences("flink", MODE_PRIVATE)
        runtime = Gecko.runtime(this)
        Addons.browser = WeakReference(this)

        root = findViewById(R.id.root)
        topBar = findViewById(R.id.topBar)
        toolbar = findViewById(R.id.toolbar)
        progress = findViewById(R.id.progress)
        geckoView = findViewById(R.id.geckoView)
        urlInput = findViewById(R.id.urlInput)
        lockIcon = findViewById(R.id.lockIcon)
        btnReload = findViewById(R.id.btnReload)
        tabCount = findViewById(R.id.tabCount)

        // Platz für Statusleiste, Navigationsleiste und Tastatur
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsetsCompat.CONSUMED
        }
        applyToolbarPosition()

        urlInput.setOnEditorActionListener { _, id, ev ->
            if (id == EditorInfo.IME_ACTION_GO || ev?.keyCode == KeyEvent.KEYCODE_ENTER) {
                navigate(urlInput.text.toString()); true
            } else false
        }
        urlInput.setOnFocusChangeListener { _, has -> if (!has) updateUi() }

        findViewById<ImageButton>(R.id.btnHome).setOnClickListener { load(home()) }
        btnReload.setOnClickListener {
            val t = current ?: return@setOnClickListener
            if (t.progress in 1..99) t.session?.stop() else t.session?.reload()
        }
        tabCount.setOnClickListener { showTabs() }
        findViewById<ImageButton>(R.id.btnMenu).setOnClickListener { showMenu(it) }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val t = current
                when {
                    fullscreen -> t?.session?.exitFullScreen()
                    urlInput.hasFocus() -> { urlInput.clearFocus(); hideKeyboard() }
                    t?.canGoBack == true -> t?.session?.goBack()
                    t != null && t.parent?.let { tabs.contains(it) } == true -> closeTab(t)
                    else -> moveTaskToBack(true)
                }
            }
        })

        restoreTabs()
        val incoming = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString
        when {
            incoming != null -> openInNewTab(incoming)
            tabs.isEmpty() -> openInNewTab(home())
            else -> showTab(tabs[prefs.getInt("index", 0).coerceIn(0, tabs.size - 1)])
        }

        // Automatische Prüfungen: Flink einmal am Tag, Add-ons einmal pro Woche
        Updater.check(this, manual = false)
        Addons.checkUpdates(manual = false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_VIEW) intent.dataString?.let { openInNewTab(it) }
    }

    override fun onResume() {
        super.onResume()
        Addons.host = WeakReference(this)
        current?.session?.setActive(true)
    }

    override fun onPause() {
        // Im Hintergrund nichts rendern = Akku sparen
        current?.session?.setActive(false)
        saveTabs()
        super.onPause()
    }

    override fun onDestroy() {
        if (Addons.browser?.get() === this) Addons.browser = null
        geckoView.releaseSession()
        tabs.forEach { it.session?.close() }
        super.onDestroy()
    }

    // ---------- Tabs ----------

    private fun createSession(tab: Tab, open: Boolean): GeckoSession {
        val s = GeckoSession(
            GeckoSessionSettings.Builder()
                .usePrivateMode(tab.private)
                .userAgentMode(if (tab.desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
                .viewportMode(if (tab.desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
                .suspendMediaWhenInactive(true)   // Videos in Hintergrund-Tabs pausieren
                .build()
        )
        attachDelegates(s, tab)
        if (open) s.open(runtime)
        tab.session = s
        return s
    }

    private fun showTab(tab: Tab, attempt: Int = 0) {
        val prev = current
        if (prev != null && prev !== tab) prev.session?.setActive(false)  // Hintergrund-Tab schlafen legen
        current = tab

        var s = tab.session
        if (s == null) {
            s = createSession(tab, open = true)
            s.loadUri(if (tab.url.startsWith(HOME)) home() else tab.url)
        }
        if (!s.isOpen) {
            // Von Gecko neu erzeugte Fenster werden kurz danach geöffnet
            if (attempt < 40) {
                geckoView.postDelayed({ if (current === tab) showTab(tab, attempt + 1) }, 25)
                return
            }
            runCatching { s.open(runtime) }
        }
        if (geckoView.session !== s) {
            geckoView.releaseSession()
            geckoView.setSession(s)
        }
        s.setActive(true)
        s.setFocused(true)
        updateUi()
        saveTabs()
    }

    fun openInNewTab(url: String, private: Boolean = false, parent: Tab? = null, background: Boolean = false): Tab {
        val t = Tab(url, private).also { it.parent = parent }
        val idx = if (parent != null) tabs.indexOf(parent) + 1 else tabs.size
        tabs.add(idx.coerceIn(0, tabs.size), t)
        if (background) { updateUi(); saveTabs() } else showTab(t)
        return t
    }

    /** Für Fenster, die eine Webseite oder ein Add-on selbst öffnet (target=_blank, window.open). */
    fun adoptNewSession(url: String, parent: Tab?, private: Boolean, show: Boolean): GeckoSession {
        val t = Tab(url, private).also { it.parent = parent }
        val s = createSession(t, open = false)
        val idx = if (parent != null) tabs.indexOf(parent) + 1 else tabs.size
        tabs.add(idx.coerceIn(0, tabs.size), t)
        if (show) showTab(t) else updateUi()
        return s
    }

    private fun closeTab(t: Tab) {
        val idx = tabs.indexOf(t)
        if (idx < 0) return
        tabs.removeAt(idx)
        tabs.forEach { if (it.parent === t) it.parent = null }
        if (t === current) {
            geckoView.releaseSession()
            current = null
            t.session?.close()
            if (tabs.isEmpty()) openInNewTab(home())
            else showTab(t.parent?.takeIf { tabs.contains(it) } ?: tabs[idx.coerceAtMost(tabs.size - 1)])
        } else {
            t.session?.close()
            updateUi()
        }
        saveTabs()
    }

    private fun closeAll() {
        geckoView.releaseSession()
        tabs.forEach { it.session?.close() }
        tabs.clear()
        current = null
        openInNewTab(home())
    }

    private fun saveTabs() {
        val normal = tabs.filter { !it.private }
        val arr = JSONArray()
        normal.forEach { arr.put(it.url) }
        prefs.edit()
            .putString("tabs", arr.toString())
            .putInt("index", normal.indexOf(current).coerceAtLeast(0))
            .apply()
    }

    private fun restoreTabs() {
        val arr = runCatching { JSONArray(prefs.getString("tabs", "[]")) }.getOrNull() ?: return
        for (i in 0 until arr.length()) tabs += Tab(arr.getString(i))
    }

    // ---------- Navigation ----------

    private fun navigate(text: String) {
        urlInput.clearFocus()
        hideKeyboard()
        load(toUrl(text))
    }

    private fun load(url: String) {
        val t = current ?: run { openInNewTab(url); return }
        t.url = url
        val s = t.session
        if (s == null) showTab(t) else s.loadUri(url)
        geckoView.requestFocus()
    }

    private fun toUrl(input: String): String {
        val s = input.trim()
        if (s.isEmpty()) return home()
        val lower = s.lowercase()
        val schemes = listOf("http://", "https://", "file://", "moz-extension://", "resource://", "about:", "view-source:", "data:")
        if (schemes.any { lower.startsWith(it) }) return s
        if (!s.contains(' ') && (s.contains('.') || lower.startsWith("localhost"))) return "https://$s"
        return SEARCH + Uri.encode(s)
    }

    /** Startseite mit aktuellen Kacheln und Lesezeichen */
    private fun home() = Store.homeUrl(this)

    private fun displayUrl(url: String) = if (url.startsWith(HOME) || url == "about:blank") "" else url

    // ---------- Delegates: hier "spricht" die Engine mit der Oberfläche ----------

    private fun attachDelegates(s: GeckoSession, tab: Tab) {
        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                tab.url = url; tab.progress = 5; tab.secure = false
                if (tab === current) updateUi()
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                tab.progress = progress
                if (tab === current) updateUi()
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                tab.progress = 100
                if (tab === current) updateUi()
            }

            override fun onSecurityChange(session: GeckoSession, securityInfo: GeckoSession.ProgressDelegate.SecurityInformation) {
                tab.secure = securityInfo.isSecure
                if (tab === current) updateUi()
            }
        }

        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean
            ) {
                tab.url = url ?: ""
                if (tab === current) updateUi()
                saveTabs()
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { tab.canGoBack = canGoBack }
            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) { tab.canGoForward = canGoForward }

            override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny>? {
                val uri = request.uri
                if (uri.startsWith("flink:")) {         // Befehle von der Startseite
                    handleFlinkCommand(uri)
                    return GeckoResult.deny()
                }
                if (Addons.isXpi(uri)) {               // Klick auf eine .xpi -> als Add-on installieren
                    Addons.install(uri)
                    return GeckoResult.deny()
                }
                val internal = listOf("http:", "https:", "about:", "resource:", "moz-extension:", "data:", "blob:", "file:", "javascript:", "view-source:")
                if (internal.none { uri.startsWith(it, ignoreCase = true) }) {
                    openExternal(uri)                  // tel:, mailto:, intent:, Apps …
                    return GeckoResult.deny()
                }
                return GeckoResult.allow()
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? =
                GeckoResult.fromValue(adoptNewSession(uri, tab, tab.private, show = true))
        }

        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) { tab.title = title ?: "" }

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) { setFullscreen(fullScreen) }

            override fun onCloseRequest(session: GeckoSession) { closeTab(tab) }

            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                val type = header(response, "content-type").orEmpty()
                if (type.startsWith("application/x-xpinstall")) {
                    runCatching { response.body?.close() }
                    Addons.install(response.uri)
                } else saveDownload(response)
            }

            override fun onCrash(session: GeckoSession) = recover(tab)
            override fun onKill(session: GeckoSession) = recover(tab)

            override fun onContextMenu(session: GeckoSession, screenX: Int, screenY: Int, element: GeckoSession.ContentDelegate.ContextElement) {
                showContextMenu(tab, element)
            }
        }

        s.promptDelegate = Prompts(this)
    }

    /** Gecko hat den Tab wegen Speichermangel beendet -> beim nächsten Anzeigen neu laden. */
    private fun recover(tab: Tab) {
        if (tab === current) geckoView.releaseSession()
        tab.session?.close()
        tab.session = null
        if (tab === current) showTab(tab)
    }

    // ---------- Oberfläche ----------

    private fun updateUi() {
        val t = current ?: return
        val loading = t.progress in 1..99
        if (!urlInput.hasFocus()) urlInput.setText(displayUrl(t.url))
        lockIcon.visibility = if (t.secure && t.url.startsWith("https")) View.VISIBLE else View.GONE
        progress.progress = t.progress
        progress.visibility = if (loading) View.VISIBLE else View.INVISIBLE
        btnReload.setImageResource(if (loading) R.drawable.ic_close else R.drawable.ic_reload)
        tabCount.text = if (tabs.size > 99) "∞" else tabs.size.toString()
        val color = getColor(if (t.private) R.color.toolbar_private else R.color.toolbar)
        topBar.setBackgroundColor(color)
        root.setBackgroundColor(color)
    }

    private fun applyToolbarPosition() {
        val bottom = prefs.getBoolean("bottom", false)
        root.removeView(topBar)
        topBar.removeAllViews()
        if (bottom) {
            topBar.addView(progress); topBar.addView(toolbar)
            root.addView(topBar)
        } else {
            topBar.addView(toolbar); topBar.addView(progress)
            root.addView(topBar, 0)
        }
    }

    private fun setFullscreen(on: Boolean) {
        fullscreen = on
        topBar.visibility = if (on) View.GONE else View.VISIBLE
        val c = WindowCompat.getInsetsController(window, window.decorView)
        if (on) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else c.show(WindowInsetsCompat.Type.systemBars())
    }

    private fun showMenu(anchor: View) {
        val t = current
        val pm = PopupMenu(this, anchor)
        val m = pm.menu
        m.add(0, 1, 0, "Neuer Tab")
        m.add(0, 2, 1, "Neuer privater Tab")
        if (t?.canGoForward == true) m.add(0, 3, 2, "Vorwärts")
        m.add(0, 4, 3, "Desktop-Version").apply { isCheckable = true; isChecked = t?.desktop == true }
        m.add(0, 5, 4, "Seite teilen")
        m.add(0, 6, 5, "Add-ons verwalten")
        val isBookmarked = t != null && Store.bookmarks(this).any { it.url == t.url }
        if (t != null && !t.url.startsWith(HOME)) {
            m.add(0, 9, 6, if (isBookmarked) "★ Lesezeichen bearbeiten" else "☆ Lesezeichen hinzufügen")
            m.add(0, 11, 8, "Zur Startseite hinzufügen")
        }
        m.add(0, 10, 7, "Lesezeichen")

        // Knöpfe der installierten Add-ons (z. B. uBlock Origin)
        val actionIds = HashMap<Int, WebExtension.Action>()
        Addons.actions.values.forEachIndexed { i, (ext, action) ->
            val id = 100 + i
            actionIds[id] = action
            val name = action.title?.takeIf { it.isNotBlank() } ?: ext.metaData.name ?: "Add-on"
            m.add(1, id, 10 + i, "🧩  $name")
        }

        val bottom = prefs.getBoolean("bottom", false)
        m.add(2, 7, 90, if (bottom) "Adressleiste oben" else "Adressleiste unten")
        m.add(2, 8, 91, "about:config")
        m.add(2, 12, 92, "Nach Updates suchen (Version 1.${Updater.currentVersion(this)})")

        pm.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> { openInNewTab(home()); urlInput.requestFocus() }
                2 -> openInNewTab(home(), private = true)
                3 -> t?.session?.goForward()
                4 -> t?.let { toggleDesktop(it) }
                5 -> t?.let { share(it.url) }
                6 -> startActivity(Intent(this, AddonsActivity::class.java))
                7 -> { prefs.edit().putBoolean("bottom", !bottom).apply(); applyToolbarPosition() }
                8 -> load("about:config")
                9 -> t?.let { bookmarkCurrent(it) }
                10 -> showBookmarks()
                12 -> Updater.check(this, manual = true)
                11 -> t?.let { addShortcut(Link(it.title.ifBlank { it.url }, it.url)) }
                else -> actionIds[item.itemId]?.click()
            }
            true
        }
        pm.show()
    }

    private fun toggleDesktop(t: Tab) {
        t.desktop = !t.desktop
        t.session?.settings?.apply {
            userAgentMode = if (t.desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
            viewportMode = if (t.desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        }
        t.session?.reload()
    }

    private fun showTabs() {
        lateinit var dialog: AlertDialog
        val list = ListView(this)
        val adapter = object : BaseAdapter() {
            override fun getCount() = tabs.size
            override fun getItem(p: Int) = tabs[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, convertView: View?, parent: ViewGroup): View {
                val v = convertView ?: layoutInflater.inflate(R.layout.item_tab, parent, false)
                val t = tabs[p]
                val name = t.title.ifBlank { displayUrl(t.url).ifBlank { "Startseite" } }
                v.findViewById<TextView>(R.id.tabTitle).text = if (t.private) "🕶  $name" else name
                v.findViewById<TextView>(R.id.tabUrl).text = displayUrl(t.url)
                v.setBackgroundColor(if (t === current) getColor(R.color.urlbar) else 0)
                v.findViewById<ImageButton>(R.id.tabClose).setOnClickListener {
                    closeTab(t)
                    notifyDataSetChanged()
                    dialog.setTitle("Tabs (${tabs.size})")
                }
                return v
            }
        }
        list.adapter = adapter
        list.setOnItemClickListener { _, _, p, _ -> showTab(tabs[p]); dialog.dismiss() }
        dialog = AlertDialog.Builder(this)
            .setTitle("Tabs (${tabs.size})")
            .setView(list)
            .setPositiveButton("Neuer Tab") { _, _ -> openInNewTab(home()); urlInput.requestFocus() }
            .setNegativeButton("Privat") { _, _ -> openInNewTab(home(), private = true) }
            .setNeutralButton("Alle schließen") { _, _ -> closeAll() }
            .create()
        dialog.show()
        list.setSelection(tabs.indexOf(current).coerceAtLeast(0))
    }

    private fun showContextMenu(tab: Tab, element: GeckoSession.ContentDelegate.ContextElement) {
        val link = element.linkUri
        val src = element.srcUri
        val items = mutableListOf<Pair<String, () -> Unit>>()
        if (link != null) {
            items += "In neuem Tab öffnen" to {
                openInNewTab(link, tab.private, tab, background = true)
                Toast.makeText(this, "Tab im Hintergrund geöffnet", Toast.LENGTH_SHORT).show()
            }
            items += "In privatem Tab öffnen" to { openInNewTab(link, true, tab) }
            items += "Link kopieren" to { copy(link) }
            items += "Link teilen" to { share(link) }
        }
        if (src != null && element.type == GeckoSession.ContentDelegate.ContextElement.TYPE_IMAGE) {
            items += "Bild in neuem Tab öffnen" to { openInNewTab(src, tab.private, tab) }
            items += "Bildadresse kopieren" to { copy(src) }
        }
        if (items.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle(link ?: src)
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .show()
    }

    // ---------- Startseiten-Kacheln und Lesezeichen ----------

    private fun handleFlinkCommand(uri: String) {
        val i = Uri.parse(uri.replaceFirst("flink:", "flink://x/")).getQueryParameter("i")?.toIntOrNull()
        when {
            uri.startsWith("flink:add-shortcut") -> addShortcut(Link("", ""))
            uri.startsWith("flink:edit-shortcut") && i != null -> editShortcut(i)
            uri.startsWith("flink:edit-bookmark") && i != null -> editBookmark(i)
        }
    }

    /** Dialog mit Name + Adresse. onDelete == null -> kein Löschen-Knopf. */
    private fun linkDialog(title: String, link: Link, onSave: (Link) -> Unit, onDelete: (() -> Unit)? = null) {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val name = EditText(this).apply { hint = "Name"; setText(link.title); setSingleLine() }
        val url = EditText(this).apply {
            hint = "Adresse, z. B. heise.de"; setText(link.url); setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(name); addView(url)
        }
        val b = AlertDialog.Builder(this).setTitle(title).setView(box)
            .setPositiveButton("Speichern") { _, _ ->
                val u = url.text.toString().trim()
                if (u.isEmpty()) return@setPositiveButton
                val full = if (u.contains("://") || u.startsWith("about:")) u else "https://$u"
                val n = name.text.toString().trim().ifEmpty { Uri.parse(full).host?.removePrefix("www.") ?: full }
                onSave(Link(n, full))
            }
            .setNegativeButton("Abbrechen", null)
        if (onDelete != null) b.setNeutralButton("Löschen") { _, _ -> onDelete() }
        b.show()
    }

    private fun addShortcut(start: Link) = linkDialog("Kachel hinzufügen", start, { l ->
        val list = Store.shortcuts(this); list += l; Store.saveShortcuts(this, list)
        refreshHome()
        Toast.makeText(this, "Zur Startseite hinzugefügt", Toast.LENGTH_SHORT).show()
    })

    private fun editShortcut(i: Int) {
        val list = Store.shortcuts(this)
        val l = list.getOrNull(i) ?: return
        linkDialog("Kachel bearbeiten", l, { n ->
            list[i] = n; Store.saveShortcuts(this, list); refreshHome()
        }, {
            list.removeAt(i); Store.saveShortcuts(this, list); refreshHome()
        })
    }

    private fun bookmarkCurrent(t: Tab) {
        val list = Store.bookmarks(this)
        val i = list.indexOfFirst { it.url == t.url }
        if (i >= 0) { editBookmark(i); return }
        list += Link(t.title.ifBlank { t.url }, t.url)
        Store.saveBookmarks(this, list)
        Toast.makeText(this, "★ Lesezeichen gespeichert", Toast.LENGTH_SHORT).show()
    }

    private fun editBookmark(i: Int, after: (() -> Unit)? = null) {
        val list = Store.bookmarks(this)
        val l = list.getOrNull(i) ?: return
        linkDialog("Lesezeichen bearbeiten", l, { n ->
            list[i] = n; Store.saveBookmarks(this, list); refreshHome(); after?.invoke()
        }, {
            list.removeAt(i); Store.saveBookmarks(this, list); refreshHome(); after?.invoke()
        })
    }

    private fun showBookmarks() {
        lateinit var dialog: AlertDialog
        val list = Store.bookmarks(this)
        val view = ListView(this)
        val adapter = object : BaseAdapter() {
            override fun getCount() = list.size
            override fun getItem(p: Int) = list[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, convertView: View?, parent: ViewGroup): View {
                val v = convertView ?: layoutInflater.inflate(R.layout.item_tab, parent, false)
                v.findViewById<TextView>(R.id.tabTitle).text = list[p].title
                v.findViewById<TextView>(R.id.tabUrl).text = list[p].url
                v.findViewById<ImageButton>(R.id.tabClose).setOnClickListener {
                    list.removeAt(p); Store.saveBookmarks(this@MainActivity, list)
                    notifyDataSetChanged(); refreshHome()
                }
                return v
            }
        }
        view.adapter = adapter
        view.setOnItemClickListener { _, _, p, _ -> load(list[p].url); dialog.dismiss() }
        view.setOnItemLongClickListener { _, _, p, _ ->
            dialog.dismiss(); editBookmark(p) { showBookmarks() }; true
        }
        val b = AlertDialog.Builder(this)
            .setTitle(if (list.isEmpty()) "Noch keine Lesezeichen" else "★ Lesezeichen")
            .setView(view)
            .setNegativeButton("Schließen", null)
            .setNeutralButton("Neu") { _, _ ->
                linkDialog("Lesezeichen hinzufügen", Link("", ""), { l ->
                    val all = Store.bookmarks(this); all += l; Store.saveBookmarks(this, all); refreshHome()
                })
            }
        dialog = b.create()
        dialog.show()
    }

    /** Offene Startseiten mit den neuen Kacheln/Lesezeichen auffrischen. */
    private fun refreshHome() {
        val url = home()
        tabs.filter { it.url.startsWith(HOME) }.forEach { t ->
            t.url = url
            t.session?.loadUri(url)
        }
    }

    // ---------- Add-ons: Popup und Einstellungen ----------

    /** Zeigt das Popup eines Add-ons (z. B. den großen Ein/Aus-Knopf von uBlock Origin). */
    fun openAddonPopup(ext: WebExtension): GeckoResult<GeckoSession> {
        val s = GeckoSession()
        s.open(runtime)
        val view = GeckoView(this)
        val box = FrameLayout(this).apply {
            addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.6).toInt()))
        }
        view.setSession(s)
        val dialog = AlertDialog.Builder(this)
            .setTitle(ext.metaData.name ?: "Add-on")
            .setView(box)
            .setPositiveButton("Schließen", null)
            .setOnDismissListener { view.releaseSession(); s.close() }
            .show()
        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onCloseRequest(session: GeckoSession) { dialog.dismiss() }
        }
        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                geckoView.post { dialog.dismiss() }
                return GeckoResult.fromValue(adoptNewSession(uri, null, false, show = true))
            }
        }
        return GeckoResult.fromValue(s)
    }

    fun openAddonOptions(ext: WebExtension) {
        val url = ext.metaData.optionsPageUrl
        if (url == null) Toast.makeText(this, "Dieses Add-on hat keine Einstellungen", Toast.LENGTH_SHORT).show()
        else openInNewTab(url)
    }

    // ---------- Datei-Upload, Downloads, Helfer ----------

    fun pickFile(prompt: FilePrompt, result: GeckoResult<PromptResponse>) {
        pendingFile = prompt to result
        val mimes = prompt.mimeTypes?.filter { it.contains('/') }?.toTypedArray() ?: emptyArray()
        val i = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (mimes.size == 1) mimes[0] else "*/*"
            if (mimes.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, mimes)
            if (prompt.type == FilePrompt.Type.MULTIPLE) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        try {
            filePicker.launch(i)
        } catch (e: Exception) {
            pendingFile = null
            result.complete(prompt.dismiss())
        }
    }

    private fun header(r: WebResponse, name: String): String? =
        r.headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    /** Speichert eine Datei direkt in "Downloads" (mit Cookies/Login der Seite). */
    private fun saveDownload(r: WebResponse) {
        val body = r.body ?: return
        val mime = header(r, "content-type")?.substringBefore(';')?.trim()?.ifBlank { null } ?: "application/octet-stream"
        val name = URLUtil.guessFileName(r.uri, header(r, "content-disposition"), mime)
        if (Build.VERSION.SDK_INT < 29) {
            runCatching { body.close() }
            openExternal(r.uri)
            return
        }
        Toast.makeText(this, "Download: $name", Toast.LENGTH_SHORT).show()
        thread {
            val msg = try {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("kein Speicherplatz")
                contentResolver.openOutputStream(uri)!!.use { out -> body.use { it.copyTo(out) } }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
                "Gespeichert in Downloads: $name"
            } catch (e: Exception) {
                "Download fehlgeschlagen: ${e.message}"
            }
            runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
        }
    }

    private fun openExternal(uri: String) {
        try {
            val intent = if (uri.startsWith("intent:")) Intent.parseUri(uri, Intent.URI_INTENT_SCHEME)
            else Intent(Intent.ACTION_VIEW, Uri.parse(uri))
            intent.addCategory(Intent.CATEGORY_BROWSABLE)
            intent.component = null
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Keine App für diesen Link gefunden", Toast.LENGTH_SHORT).show()
        }
    }

    private fun share(url: String) {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"; putExtra(Intent.EXTRA_TEXT, url)
        }, "Teilen"))
    }

    private fun copy(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Link", text))
        Toast.makeText(this, "Kopiert", Toast.LENGTH_SHORT).show()
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(urlInput.windowToken, 0)
    }
}
