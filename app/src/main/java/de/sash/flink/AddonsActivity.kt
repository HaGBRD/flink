package de.sash.flink

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import java.io.File
import java.lang.ref.WeakReference

/** Add-on-Verwaltung: installieren (Name, Link, .xpi-Datei), ein/aus, Einstellungen, entfernen. */
class AddonsActivity : AppCompatActivity() {

    private lateinit var list: LinearLayout
    private val dp by lazy { resources.displayMetrics.density }

    private val xpiPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) installFromFile(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        Gecko.runtime(this)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(16), px(16), px(24))
        }
        col.addView(TextView(this).apply {
            text = "Add-ons"; textSize = 26f; setTypeface(typeface, Typeface.BOLD)
            setTextColor(getColor(R.color.text)); setPadding(0, 0, 0, px(12))
        })

        col.addView(button("uBlock Origin installieren", primary = true) {
            Addons.install(Addons.resolve("ublock-origin"))
        })
        col.addView(button("Add-ons durchsuchen (addons.mozilla.org)") {
            Addons.browser?.get()?.openInNewTab("https://addons.mozilla.org/de/android/")
            finish()
        })
        col.addView(button("Per Name oder Link installieren") { askName() })
        col.addView(button("Add-ons auf Updates prüfen") { Addons.checkUpdates(manual = true) })
        col.addView(button("Aus .xpi-Datei installieren") {
            xpiPicker.launch(arrayOf("application/x-xpinstall", "application/zip", "application/octet-stream", "*/*"))
        })

        col.addView(TextView(this).apply {
            text = "Installiert"; textSize = 18f; setTypeface(typeface, Typeface.BOLD)
            setTextColor(getColor(R.color.text)); setPadding(0, px(24), 0, px(8))
        })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(getColor(R.color.bg))
            addView(col)
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        Addons.host = WeakReference(this)
        Addons.onChange = { refresh() }
        refresh()
    }

    override fun onPause() {
        Addons.onChange = null
        super.onPause()
    }

    private fun refresh() {
        Addons.controller.list().accept({ exts ->
            list.removeAllViews()
            val user = exts.orEmpty().filter { !it.isBuiltIn }
            if (user.isEmpty()) {
                list.addView(TextView(this).apply {
                    text = "Noch keine Add-ons installiert."
                    setTextColor(getColor(R.color.hint))
                })
            }
            user.forEach { list.addView(row(it)) }
        }, { })
    }

    private fun row(ext: WebExtension): LinearLayout {
        val md = ext.metaData
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(px(16), px(12), px(16), px(8))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { bottomMargin = px(10) }
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply {
            text = "${md.name ?: ext.id}  ·  ${md.version}"
            textSize = 16f; setTypeface(typeface, Typeface.BOLD)
            setTextColor(getColor(R.color.text))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        @Suppress("UseSwitchCompatOrMaterialCode")
        head.addView(Switch(this).apply {
            isChecked = md.enabled
            setOnCheckedChangeListener { _, on ->
                val src = WebExtensionController.EnableSource.USER
                val r = if (on) Addons.controller.enable(ext, src) else Addons.controller.disable(ext, src)
                if (!on) Addons.actions.remove(ext.id)
                r.accept({ e -> if (e != null && on) Addons.attach(e); refresh() }, { refresh() })
            }
        })
        card.addView(head)

        md.description?.takeIf { it.isNotBlank() }?.let { d ->
            card.addView(TextView(this).apply {
                text = d; textSize = 13f; setTextColor(getColor(R.color.hint)); maxLines = 2
            })
        }

        val buttons = LinearLayout(this).apply { gravity = Gravity.END }
        if (md.optionsPageUrl != null) {
            buttons.addView(flat("Einstellungen") {
                Addons.browser?.get()?.openAddonOptions(ext)
                finish()
            })
        }
        buttons.addView(flat("Entfernen") {
            AlertDialog.Builder(this)
                .setTitle("„${md.name ?: ext.id}“ entfernen?")
                .setPositiveButton("Entfernen") { _, _ ->
                    Addons.controller.uninstall(ext).accept({
                        Addons.actions.remove(ext.id); refresh()
                    }, { refresh() })
                }
                .setNegativeButton("Abbrechen", null)
                .show()
        })
        card.addView(buttons)
        return card
    }

    private fun askName() {
        val input = EditText(this).apply {
            hint = "z. B. darkreader oder Link zu addons.mozilla.org"
            setSingleLine()
        }
        val box = LinearLayout(this).apply { setPadding(px(20), px(8), px(20), 0); addView(input,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        AlertDialog.Builder(this)
            .setTitle("Add-on installieren")
            .setMessage("Name aus der Adresse auf addons.mozilla.org (…/addon/NAME/) oder der ganze Link.")
            .setView(box)
            .setPositiveButton("Installieren") { _, _ ->
                val t = input.text.toString()
                if (t.isNotBlank()) Addons.install(Addons.resolve(t))
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun installFromFile(uri: Uri) {
        try {
            val dir = File(cacheDir, "xpi").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val file = File(dir, "addon-${System.currentTimeMillis()}.xpi")
            contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
            Addons.install(Uri.fromFile(file).toString(), fromFile = true)
        } catch (e: Exception) {
            Addons.toast("Datei konnte nicht gelesen werden")
        }
    }

    private fun button(label: String, primary: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(getColor(R.color.text))
        backgroundTintList = ColorStateList.valueOf(getColor(if (primary) R.color.accent else R.color.urlbar))
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = px(4) }
    }

    private fun flat(label: String, onClick: () -> Unit) = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
        text = label
        isAllCaps = false
        setTextColor(getColor(R.color.accent))
        setOnClickListener { onClick() }
    }

    private fun px(v: Int) = (v * dp).toInt()
}
