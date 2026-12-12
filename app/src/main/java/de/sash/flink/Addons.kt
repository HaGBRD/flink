package de.sash.flink

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import java.lang.ref.WeakReference

/** Installation und Verwaltung von Firefox-Add-ons (.xpi). */
object Addons {
    /** Aktuell sichtbare Activity – für Rückfragen-Dialoge. */
    var host: WeakReference<Activity>? = null
    /** Das Browserfenster – für Popups und neue Tabs von Add-ons. */
    var browser: WeakReference<MainActivity>? = null
    /** Wird aufgerufen, wenn sich die Add-on-Liste ändert. */
    var onChange: (() -> Unit)? = null

    /** Symbolleisten-Knöpfe der Add-ons (z. B. das uBlock-Origin-Popup). */
    val actions = LinkedHashMap<String, Pair<WebExtension, WebExtension.Action>>()

    lateinit var controller: WebExtensionController
        private set
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())

    private val NO = WebExtension.PermissionPromptResponse(false, false, false)

    fun setup(ctx: Context, runtime: GeckoRuntime) {
        app = ctx
        controller = runtime.webExtensionController
        controller.setPromptDelegate(object : WebExtensionController.PromptDelegate {
            override fun onInstallPromptRequest(
                extension: WebExtension,
                permissions: Array<String>,
                origins: Array<String>,
                dataCollectionPermissions: Array<String>
            ): GeckoResult<WebExtension.PermissionPromptResponse>? {
                val act = host?.get() ?: return GeckoResult.fromValue(NO)
                val result = GeckoResult<WebExtension.PermissionPromptResponse>()
                var answer: WebExtension.PermissionPromptResponse? = null

                val lines = (permissions.mapNotNull(::describePermission) + origins.map(::describeOrigin)).distinct()
                val pad = (20 * act.resources.displayMetrics.density).toInt()
                val info = TextView(act).apply {
                    text = if (lines.isEmpty()) "Keine besonderen Berechtigungen."
                    else "Dieses Add-on möchte:\n" + lines.joinToString("\n") { "• $it" }
                    textSize = 15f
                }
                val privateBox = CheckBox(act).apply { text = "Auch in privaten Tabs ausführen" }
                val layout = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(pad, pad / 2, pad, 0)
                    addView(info); addView(privateBox)
                }
                AlertDialog.Builder(act)
                    .setTitle("„${extension.metaData.name ?: "Add-on"}“ hinzufügen?")
                    .setView(layout)
                    .setPositiveButton("Hinzufügen") { _, _ ->
                        answer = WebExtension.PermissionPromptResponse(true, privateBox.isChecked, false)
                    }
                    .setNegativeButton("Abbrechen", null)
                    .setOnDismissListener { result.complete(answer ?: NO) }
                    .show()
                return result
            }

            // Updates mit neuen Rechten automatisch erlauben (wie bei Firefox nach Bestätigung)
            override fun onUpdatePrompt(
                extension: WebExtension,
                newPermissions: Array<String>,
                newOrigins: Array<String>,
                newDataCollectionPermissions: Array<String>
            ): GeckoResult<AllowOrDeny>? = GeckoResult.allow()

            // Optionale Rechte, die ein Add-on später anfragt
            override fun onOptionalPrompt(
                extension: WebExtension,
                permissions: Array<String>,
                origins: Array<String>,
                dataCollectionPermissions: Array<String>
            ): GeckoResult<AllowOrDeny>? {
                val act = host?.get() ?: return GeckoResult.deny()
                val result = GeckoResult<AllowOrDeny>()
                var answer = AllowOrDeny.DENY
                val lines = (permissions.mapNotNull(::describePermission) + origins.map(::describeOrigin)).distinct()
                AlertDialog.Builder(act)
                    .setTitle("„${extension.metaData.name ?: "Add-on"}“ möchte mehr Rechte")
                    .setMessage(lines.joinToString("\n") { "• $it" })
                    .setPositiveButton("Erlauben") { _, _ -> answer = AllowOrDeny.ALLOW }
                    .setNegativeButton("Ablehnen", null)
                    .setOnDismissListener { result.complete(answer) }
                    .show()
                return result
            }
        })

        // Bereits installierte Add-ons anbinden
        controller.list().accept({ list -> list?.forEach { attach(it) } }, { })
    }

    /** Verbindet ein Add-on mit der Oberfläche (Popup-Knopf, neue Tabs, Einstellungen). */
    fun attach(ext: WebExtension) {
        if (ext.isBuiltIn) return

        ext.setActionDelegate(object : WebExtension.ActionDelegate {
            override fun onBrowserAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) {
                if (session == null) actions[extension.id] = extension to action
            }

            override fun onPageAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) {
                if (session == null && !actions.containsKey(extension.id)) actions[extension.id] = extension to action
            }

            override fun onTogglePopup(extension: WebExtension, action: WebExtension.Action): GeckoResult<GeckoSession>? =
                browser?.get()?.openAddonPopup(extension)

            override fun onOpenPopup(extension: WebExtension, action: WebExtension.Action): GeckoResult<GeckoSession>? =
                browser?.get()?.openAddonPopup(extension)
        })

        ext.setTabDelegate(object : WebExtension.TabDelegate {
            override fun onNewTab(source: WebExtension, createDetails: WebExtension.CreateTabDetails): GeckoResult<GeckoSession>? {
                val b = browser?.get() ?: return null
                return GeckoResult.fromValue(b.adoptNewSession(createDetails.url ?: "", null, false, createDetails.active != false))
            }

            override fun onOpenOptionsPage(source: WebExtension) {
                browser?.get()?.openAddonOptions(source)
            }
        })
    }

    /**
     * Sucht nach neuen Versionen der installierten Add-ons.
     * manual = false: höchstens einmal pro Woche, still (meldet nur echte Updates).
     */
    fun checkUpdates(manual: Boolean) {
        val p = app.getSharedPreferences("flink", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!manual && now - p.getLong("addonCheck", 0) < 7 * 24 * 3600 * 1000L) return
        p.edit().putLong("addonCheck", now).apply()
        if (manual) toast("Suche nach Add-on-Updates …")

        controller.list().accept({ list ->
            val exts = list.orEmpty().filter { !it.isBuiltIn }
            if (exts.isEmpty()) {
                if (manual) toast("Keine Add-ons installiert")
                return@accept
            }
            var pending = exts.size
            val updated = mutableListOf<String>()
            fun done() {
                pending--
                if (pending > 0) return
                if (updated.isNotEmpty()) toast("Aktualisiert: " + updated.joinToString(", "))
                else if (manual) toast("Alle Add-ons sind aktuell")
                onChange?.invoke()
            }
            exts.forEach { ext ->
                controller.update(ext).accept({ n ->
                    if (n != null && n.metaData.version != ext.metaData.version) {
                        attach(n)
                        updated += "${n.metaData.name ?: n.id} ${n.metaData.version}"
                    }
                    done()
                }, { done() })
            }
        }, { if (manual) toast("Update-Suche fehlgeschlagen") })
    }

    /** Installiert ein Add-on von einer Adresse (.xpi-Link) oder aus einer Datei (file://). */
    fun install(uri: String, fromFile: Boolean = false) {
        toast("Add-on wird geladen …")
        val method = if (fromFile) WebExtensionController.INSTALLATION_METHOD_FROM_FILE
        else WebExtensionController.INSTALLATION_METHOD_MANAGER
        controller.install(uri, method).accept({ ext ->
            if (ext != null) {
                attach(ext)
                toast("„${ext.metaData.name ?: "Add-on"}“ wurde hinzugefügt")
                onChange?.invoke()
            }
        }, { e ->
            val msg = e?.message.orEmpty()
            toast(if (msg.contains("cancel", true)) "Installation abgebrochen" else "Installation fehlgeschlagen $msg")
        })
    }

    /**
     * Macht aus "ublock-origin", "uBlock Origin" oder einem addons.mozilla.org-Link
     * die Download-Adresse der neuesten .xpi.
     */
    fun resolve(input: String): String {
        val s = input.trim()
        if (isXpi(s) || s.contains("/downloads/")) return s
        val slug = Regex("/addon/([^/?#]+)").find(s)?.groupValues?.get(1)
            ?: s.trimEnd('/').substringAfterLast('/').trim().replace(Regex("\\s+"), "-").lowercase()
        return "https://addons.mozilla.org/firefox/downloads/latest/$slug/latest.xpi"
    }

    fun isXpi(url: String) = url.substringBefore('?').substringBefore('#').endsWith(".xpi", ignoreCase = true)

    private fun describePermission(p: String): String? = when (p) {
        "<all_urls>" -> "Auf alle Webseiten zugreifen"
        "tabs" -> "Auf Browser-Tabs zugreifen"
        "webRequest", "webRequestBlocking", "webRequestFilterResponse" -> "Netzwerkverkehr sehen und blockieren"
        "webNavigation" -> "Seitenaufrufe mitverfolgen"
        "privacy" -> "Datenschutz-Einstellungen lesen und ändern"
        "cookies" -> "Cookies lesen und ändern"
        "downloads" -> "Downloads verwalten"
        "history" -> "Chronik lesen"
        "bookmarks" -> "Lesezeichen lesen und ändern"
        "clipboardRead" -> "Zwischenablage lesen"
        "clipboardWrite" -> "In die Zwischenablage schreiben"
        "notifications" -> "Benachrichtigungen anzeigen"
        "dns" -> "DNS-Namen auflösen"
        "storage", "unlimitedStorage", "alarms", "contextMenus", "menus", "activeTab", "scripting" -> null
        else -> p
    }

    private fun describeOrigin(o: String): String =
        if (o == "<all_urls>" || o.startsWith("*://*/") || o == "http://*/*" || o == "https://*/*")
            "Auf alle Webseiten zugreifen"
        else "Daten auf $o lesen und ändern"

    fun toast(msg: String) = main.post { Toast.makeText(app, msg, Toast.LENGTH_SHORT).show() }
}
