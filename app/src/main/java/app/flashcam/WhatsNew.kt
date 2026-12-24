package app.flashcam

import android.app.Activity
import android.content.Context

/**
 * Release notes live in assets/whats_new.txt (newest first, "v0.46" headers, "- " bullets).
 * The same file becomes the GitHub release notes, so the update prompt can show them too.
 */
object WhatsNew {
    data class Entry(val version: String, val notes: List<String>)

    fun parse(text: String): List<Entry> {
        val out = ArrayList<Entry>()
        var ver: String? = null
        var notes = ArrayList<String>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (Regex("^v\\d+\\.\\d+").containsMatchIn(line)) {
                ver?.let { out.add(Entry(it, notes)) }
                ver = line.removePrefix("v"); notes = ArrayList()
            } else if (line.startsWith("-")) notes.add(line.removePrefix("-").trim())
        }
        ver?.let { out.add(Entry(it, notes)) }
        return out
    }

    fun all(c: Context): List<Entry> = try {
        parse(c.assets.open("whats_new.txt").bufferedReader().use { it.readText() })
    } catch (_: Throwable) { emptyList() }

    private fun ver(s: String) = Regex("(\\d+)\\.(\\d+)").find(s)?.let { it.groupValues[1].toInt() * 1000 + it.groupValues[2].toInt() } ?: 0

    fun format(entries: List<Entry>) = entries.joinToString("\n\n") { e ->
        (if (entries.size > 1) "V${e.version}\n" else "") + e.notes.joinToString("\n") { "· $it" }
    }

    /** After an update, once: what changed since the version you last opened. Not on a fresh install. */
    fun showIfUpdated(act: Activity) {
        val p = act.getSharedPreferences("flashcam", Context.MODE_PRIVATE)
        val current = Settings.versionName(act)
        val seen = p.getString("lastSeenVersion", null)
        p.edit().putString("lastSeenVersion", current).apply()
        if (seen == null) {
            // first run of this feature: a fresh install has no shots yet; an existing user gets this version's notes
            if (p.getInt("shotsTaken", 0) == 0) return
        } else if (ver(seen) >= ver(current)) return
        val fresh = all(act).filter { ver(it.version) > ver(seen ?: "0.0") && ver(it.version) <= ver(current) }.take(4)
        if (fresh.isEmpty()) return
        FlashDialog.show(act, "What's new in v$current", format(fresh), emptyList(), cancel = "NICE")
    }

    /** From Settings: the latest few versions. */
    fun showRecent(act: Activity) {
        val e = all(act).take(3)
        if (e.isNotEmpty()) FlashDialog.show(act, "What's new", format(e), emptyList(), cancel = "CLOSE")
    }
}
