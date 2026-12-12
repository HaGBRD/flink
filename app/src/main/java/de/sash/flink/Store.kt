package de.sash.flink

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/** Ein Link mit Namen – für Startseiten-Kacheln und Lesezeichen. */
data class Link(var title: String, var url: String)

/** Speichert Startseiten-Kacheln und Lesezeichen auf dem Handy. */
object Store {
    private val DEFAULT_SHORTCUTS = listOf(
        Link("Wikipedia", "https://de.wikipedia.org"),
        Link("Tagesschau", "https://www.tagesschau.de"),
        Link("YouTube", "https://www.youtube.com"),
        Link("Add-ons", "https://addons.mozilla.org/de/android/"),
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("flink", Context.MODE_PRIVATE)

    private fun load(ctx: Context, key: String, default: List<Link>): MutableList<Link> {
        val raw = prefs(ctx).getString(key, null) ?: return default.map { it.copy() }.toMutableList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return mutableListOf()
        return MutableList(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            Link(o.optString("t"), o.optString("u"))
        }
    }

    private fun save(ctx: Context, key: String, list: List<Link>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("t", it.title).put("u", it.url)) }
        prefs(ctx).edit().putString(key, arr.toString()).apply()
    }

    fun shortcuts(ctx: Context) = load(ctx, "shortcuts", DEFAULT_SHORTCUTS)
    fun saveShortcuts(ctx: Context, list: List<Link>) = save(ctx, "shortcuts", list)

    fun bookmarks(ctx: Context) = load(ctx, "bookmarks", emptyList())
    fun saveBookmarks(ctx: Context, list: List<Link>) = save(ctx, "bookmarks", list)

    /** Startseite mit den aktuellen Kacheln und Lesezeichen (als Daten hinter dem #). */
    fun homeUrl(ctx: Context): String {
        fun arr(list: List<Link>) = JSONArray().apply {
            list.forEach { put(JSONObject().put("t", it.title).put("u", it.url)) }
        }
        val json = JSONObject().put("s", arr(shortcuts(ctx))).put("b", arr(bookmarks(ctx))).toString()
        val b64 = Base64.encodeToString(json.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP)
        return "$HOME#$b64"
    }
}
