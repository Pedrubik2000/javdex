package dojo.shelf

import org.json.JSONObject
import java.io.File

/** What the app knows about a title's torrents on Sukebei. */
sealed interface Avail {
    data class Playable(val n: Int, val best: Int, val rd: Boolean) : Avail
    data object NotYet : Avail
    data object Checking : Avail
    /** The last check failed (network, a page we cannot read): not the same as "not yet". */
    data object Unknown : Avail
}

/**
 * code -> last Sukebei check, in a small JSON file (same safe write as the list). A playable answer is kept 7 days,
 * a "not yet" is asked again after 6 hours; an error is never stored.
 */
class AvailCache(private val file: File? = null, private val now: () -> Long = System::currentTimeMillis) {
    data class Entry(val playable: Boolean, val n: Int, val best: Int, val at: Long, val rd: Boolean = false)

    private val all = HashMap<String, Entry>()

    init {
        if (file?.exists() == true) try {
            val o = JSONObject(file.readText())
            o.keys().forEach { k -> o.getJSONObject(k).let { all[k] = Entry(it.getBoolean("p"), it.getInt("n"), it.getInt("b"), it.getLong("t"), it.optBoolean("rd")) } }
        } catch (e: Exception) {
            all.clear()
            file.renameTo(File(file.path + ".bad"))
        }
    }

    fun get(code: String) = all[code]

    fun nowMs() = now()

    /** Still good: no new question needed. */
    fun fresh(code: String): Boolean = all[code]?.let { now() - it.at < if (it.playable) DAYS_7 else HOURS_6 } ?: false

    fun put(code: String, e: Entry) {
        all[code] = e
        save()
    }

    /** The Play sheet found [code] cached on Real-Debrid: the shelves show "RD ✓". */
    fun markRd(code: String, n: Int, best: Int) = put(code, (all[code]?.takeIf { it.playable } ?: Entry(true, n, best, now())).copy(rd = true))

    private fun save() {
        val f = file ?: return
        val o = JSONObject()
        all.forEach { (k, e) -> o.put(k, JSONObject().put("p", e.playable).put("n", e.n).put("b", e.best).put("t", e.at).put("rd", e.rd)) }
        val tmp = File(f.path + ".tmp")
        tmp.writeText(o.toString())
        java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        const val HOURS_6 = 6 * 3_600_000L
        const val DAYS_7 = 7 * 24 * 3_600_000L
    }
}

/** Does a Sukebei title really name this code? (the search is fuzzy: "ABC-123" also finds other things) */
fun namesCode(title: String, code: String) = title.replace("-", "").replace(" ", "").contains(code.replace("-", ""), ignoreCase = true)
