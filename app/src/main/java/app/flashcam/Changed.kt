package app.flashcam

import android.content.ContentUris
import android.net.Uri

/**
 * Photos rewritten in place (edits, exposure tweaks). The roll page refreshes just these
 * thumbnails when you come back, instead of reloading every one (which flashed black).
 */
object Changed {
    private val ids = HashSet<Long>()
    @Synchronized fun mark(uri: Uri) { try { ids.add(ContentUris.parseId(uri)) } catch (_: Throwable) {} }
    @Synchronized fun take(): Set<Long> = HashSet(ids).also { ids.clear() }
}
