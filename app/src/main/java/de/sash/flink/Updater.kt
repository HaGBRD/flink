package de.sash.flink

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Update von Flink selbst: Fragt bei GitHub nach der neuesten Version
 * (gebaut von der GitHub-Action), lädt die APK und installiert sie.
 */
object Updater {

    data class Release(val code: Long, val title: String, val notes: String, val apkUrl: String)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("flink", Context.MODE_PRIVATE)

    fun repo(ctx: Context) = prefs(ctx).getString("updateRepo", "").orEmpty()

    fun currentVersion(ctx: Context): Long =
        PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(ctx.packageName, 0))

    /** manual = über das Menü gestartet (zeigt auch "ist aktuell" und Fehler). */
    fun check(act: MainActivity, manual: Boolean) {
        val repo = repo(act)
        if (repo.isBlank()) {
            if (manual) askRepo(act) { check(act, true) }
            return
        }
        val now = System.currentTimeMillis()
        if (!manual && now - prefs(act).getLong("updateCheck", 0) < 24 * 3600 * 1000L) return
        prefs(act).edit().putLong("updateCheck", now).apply()
        if (manual) Toast.makeText(act, "Suche nach Updates …", Toast.LENGTH_SHORT).show()

        thread {
            val result = runCatching { fetchLatest(repo) }
            act.runOnUiThread {
                if (act.isFinishing) return@runOnUiThread
                val rel = result.getOrNull()
                val current = currentVersion(act)
                when {
                    rel != null && rel.code > current -> offer(act, rel)
                    !manual -> Unit
                    result.isFailure -> info(act, "Keine Verbindung zu GitHub ($repo).\n${result.exceptionOrNull()?.message.orEmpty()}")
                    rel == null -> info(act, "Bei $repo wurde noch keine Flink-Version gefunden.")
                    else -> info(act, "Flink ist aktuell.\n\nVersion 1.$current\n${rel.title}")
                }
            }
        }
    }

    private fun fetchLatest(repo: String): Release? {
        val c = URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        try {
            if (c.responseCode == 404) return null
            if (c.responseCode != 200) throw IllegalStateException("GitHub antwortet mit ${c.responseCode}")
            val j = JSONObject(c.inputStream.bufferedReader().readText())
            val code = j.getString("tag_name").removePrefix("v").toLongOrNull() ?: return null
            val assets = j.getJSONArray("assets")
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.getString("name").endsWith(".apk")) {
                    return Release(code, j.optString("name"), j.optString("body"), a.getString("browser_download_url"))
                }
            }
            return null
        } finally {
            c.disconnect()
        }
    }

    private fun offer(act: MainActivity, rel: Release) {
        AlertDialog.Builder(act)
            .setTitle("Update verfügbar")
            .setMessage("${rel.title}\n\n${rel.notes}".trim())
            .setPositiveButton("Jetzt installieren") { _, _ -> install(act, rel) }
            .setNegativeButton("Später", null)
            .show()
    }

    private fun info(act: MainActivity, msg: String) {
        AlertDialog.Builder(act)
            .setTitle("Flink-Update")
            .setMessage(msg)
            .setPositiveButton("OK", null)
            .setNeutralButton("Quelle ändern") { _, _ -> askRepo(act) { check(act, true) } }
            .show()
    }

    /** Fragt, aus welchem GitHub-Projekt die Updates kommen (z. B. "sash123/flink"). */
    fun askRepo(act: MainActivity, then: () -> Unit) {
        val pad = (20 * act.resources.displayMetrics.density).toInt()
        val input = EditText(act).apply {
            hint = "GitHub-Name/flink"
            setText(repo(act))
            setSingleLine()
        }
        val box = LinearLayout(act).apply { setPadding(pad, pad / 2, pad, 0); addView(input) }
        AlertDialog.Builder(act)
            .setTitle("Woher kommen die Updates?")
            .setMessage("Dein GitHub-Projekt, in dem Flink gebaut wird, z. B. „sash123/flink“.")
            .setView(box)
            .setPositiveButton("Speichern") { _, _ ->
                val r = input.text.toString().trim()
                    .removePrefix("https://").removePrefix("github.com/").trim('/')
                if (r.contains('/')) {
                    prefs(act).edit().putString("updateRepo", r).apply()
                    then()
                }
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun install(act: MainActivity, rel: Release) {
        // Einmalig: Erlaubnis "Unbekannte Apps installieren" für Flink
        if (!act.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(act)
                .setTitle("Erlaubnis nötig")
                .setMessage("Damit Flink sich selbst aktualisieren kann, erlaube im nächsten Fenster „Aus dieser Quelle zulassen“. Danach noch einmal auf „Nach Updates suchen“ tippen.")
                .setPositiveButton("Weiter") { _, _ ->
                    act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
                }
                .setNegativeButton("Abbrechen", null)
                .show()
            return
        }

        val pad = (20 * act.resources.displayMetrics.density).toInt()
        val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        val label = TextView(act).apply { text = "Lade herunter …" }
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, 0)
            addView(label); addView(bar)
        }
        val dialog = AlertDialog.Builder(act).setTitle("Flink wird aktualisiert").setView(box).setCancelable(false).show()

        thread {
            try {
                val conn = URL(rel.apkUrl).openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = true
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                val total = conn.contentLengthLong
                val installer = act.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                if (Build.VERSION.SDK_INT >= 31) {
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    session.openWrite("flink.apk", 0, total).use { out ->
                        conn.inputStream.use { inp ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var lastPct = -1
                            while (true) {
                                val n = inp.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                if (total > 0) {
                                    val pct = (done * 100 / total).toInt()
                                    if (pct != lastPct) {
                                        lastPct = pct
                                        act.runOnUiThread {
                                            bar.progress = pct
                                            label.text = "Lade herunter … ${done / 1_048_576} von ${total / 1_048_576} MB"
                                        }
                                    }
                                }
                            }
                        }
                        session.fsync(out)
                    }
                    act.runOnUiThread { label.text = "Installiere …" }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val pi = PendingIntent.getBroadcast(act, id, Intent(act, InstallReceiver::class.java), flags)
                    session.commit(pi.intentSender)
                }
                act.runOnUiThread { dialog.dismiss() }
            } catch (e: Exception) {
                act.runOnUiThread {
                    dialog.dismiss()
                    Toast.makeText(act, "Update fehlgeschlagen: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}

/** Bekommt das Ergebnis der Installation vom System. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Android fragt: "Diese App aktualisieren?"
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let {
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(it)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit   // Flink startet neu
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                Toast.makeText(ctx, "Update nicht installiert $msg", Toast.LENGTH_LONG).show()
            }
        }
    }
}
