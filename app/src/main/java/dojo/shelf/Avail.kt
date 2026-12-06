package dojo.shelf

import org.json.JSONObject
import java.io.File

sealed interface Avail {
    data class Playable(val n: Int, val best: Int, val rd: Boolean) : Avail
    data object NotYet : Avail
    data object Checking : Avail
    data object Unknown : Avail
}

class AvailCache(private val file: File? = null, private val now: () -> Long = System::currentTimeMillis) {
    data class Entry(val playable: Boolean, val n: Int, val best: Int, val at: Long, val rd: Boolean = false)

    private val all = HashMap<String, Entry>()

    init {
        if (file?.exists() == true) try {
            val o = JSONObject(file.readText())
            o.keys().forEach { k -> o.getJSONObject(k).let { all[k] = Entry(it.getBoolean("p"), it.getInt("n"), it.getInt("b"), it.getLong("t"), it.optBoolean("rd")) } }
            all.values.removeAll { now() - it.at > DAYS_30 }
        } catch (e: Exception) {
            all.clear()
            file.renameTo(File(file.path + ".bad"))
        }
    }

    fun get(code: String) = all[code]

    fun nowMs() = now()

    fun fresh(code: String): Boolean = all[code]?.let { now() - it.at < if (it.playable) DAYS_7 else HOURS_6 } ?: false

    fun put(code: String, e: Entry) {
        all[code] = e
    }

    fun markRd(code: String, n: Int, best: Int) {
        put(code, (all[code]?.takeIf { it.playable } ?: Entry(true, n, best, now())).copy(rd = true))
        flush()
    }

    fun flush() {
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
        const val DAYS_30 = 30 * 24 * 3_600_000L
    }
}

fun namesCode(title: String, code: String): Boolean {
    val m = Regex("""^(.*?)[-_. ]?(\d+)$""").find(code.trim()) ?: return title.contains(code, ignoreCase = true)
    val prefix = m.groupValues[1]
    val num = m.groupValues[2].trimStart('0').ifEmpty { "0" }
    val before = if (prefix.firstOrNull()?.isLetter() == true) "(?<![A-Za-z])" else "(?<![A-Za-z0-9])"
    return Regex(before + Regex.escape(prefix) + "[-_. ]?0*" + num + """(?!\d)""", RegexOption.IGNORE_CASE).containsMatchIn(title)
}
