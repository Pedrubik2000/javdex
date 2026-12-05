package dojo.shelf

import org.json.JSONArray
import org.json.JSONObject

/** A fake ThePornDB, Sukebei and Real-Debrid in one Http, with fake titles only. */
class FakeNet(
    val titles: List<Title> = emptyList(),
    val sukebei: String = "",
    val sukebeiStatus: Int = 200,
    val sukebeiBy: (String) -> String = { sukebei },
    val cachedHashes: Set<String> = emptySet(),
    val failSelect: Boolean = false,
    val lag: (String) -> Long = { 0 },
    var converting: Int = 0, // info answers magnet_conversion this many times first
    val rdInfo: (String) -> String = { id -> """{"status":"downloaded","progress":100,"files":[{"path":"/a.nfo","bytes":10,"selected":1},{"path":"/big.mkv","bytes":900,"selected":1},{"path":"/small.mp4","bytes":50,"selected":1}],"links":["L1","L2","L3"]}""" },
) : Http {
    val calls = mutableListOf<String>()
    var inFlight = 0
    var maxInFlight = 0

    override suspend fun call(method: String, url: String, headers: Map<String, String>, form: Map<String, String>): Pair<Int, String> {
        calls += "$method $url"
        lag(url).let { if (it > 0) kotlinx.coroutines.delay(it) }
        return when {
            "api.theporndb.net" in url -> tpdb(url, headers)
            "sukebei" in url -> {
                inFlight++
                maxInFlight = maxOf(maxInFlight, inFlight)
                kotlinx.coroutines.delay(5) // long enough for a parallel caller to overlap
                inFlight--
                sukebeiStatus to if (sukebeiStatus == 200) sukebeiBy(java.net.URLDecoder.decode(Regex("[?&]q=([^&]*)").find(url)!!.groupValues[1], "UTF-8")) else ""
            }
            "/torrents/addMagnet" in url -> 201 to """{"id":"${form.getValue("magnet").substringAfterLast(':')}"}"""
            "/torrents/selectFiles" in url -> if (failSelect) 500 to "{}" else 204 to ""
            "/torrents/info/" in url -> {
                val id = url.substringAfterLast('/')
                if (converting > 0) { converting--; return 200 to """{"status":"magnet_conversion","progress":0}""" }
                200 to if (id in cachedHashes) rdInfo(id) else """{"status":"downloading","progress":12}"""
            }
            "/torrents/delete" in url -> 204 to ""
            "/unrestrict/link" in url -> 200 to """{"download":"https://dl.example/${form.getValue("link")}.mkv","filename":"${if ("rar" in form.getValue("link")) "x.rar" else "x.mkv"}"}"""
            else -> 404 to "{}"
        }
    }

    private fun tpdb(url: String, headers: Map<String, String>): Pair<Int, String> {
        if (headers["Authorization"] != "Bearer good") return 401 to """{"message":"Unauthenticated."}"""
        fun arg(k: String) = Regex("[?&]$k=([^&]*)").find(url)?.groupValues?.get(1)
        val per = arg("per_page")!!.toInt()
        val page = arg("page")?.toInt() ?: 1
        val sorted = if (arg("orderBy") == "recently_released") titles.sortedByDescending { it.date } else titles
        val q = arg("q")?.let { java.net.URLDecoder.decode(it, "UTF-8").lowercase() }
        val upTo = arg("date")?.takeIf { arg("date_operation") == "%3C%3D" } // TPDB's "on or before"
        val hit = sorted.filter { (q == null || q in (it.code + it.name + it.actresses).lowercase()) && (upTo == null || it.date <= upTo) }
        val slice = hit.drop((page - 1) * per).take(per)
        val last = (hit.size + per - 1) / per
        return 200 to JSONObject().put("data", JSONArray(slice.map { json(it) }))
            .put("meta", JSONObject().put("current_page", page).put("last_page", last)).toString()
    }

    companion object {
        fun json(t: Title) = JSONObject().put("id", t.id).put("external_id", t.code.lowercase()).put("title", "${t.code}: ${t.name}")
            .put("date", t.date).put("poster", JSONObject.NULL).put("duration", t.minutes * 60).put("site", JSONObject().put("name", t.studio))
            .put("performers", JSONArray(t.actresses.map { JSONObject().put("name", it) }))
            .put("tags", JSONArray(t.tags.map { JSONObject().put("name", it) }))

        private val tagPool = listOf("Drama", "Office", "Romance", "Comedy", "Period", "Sci-Fi", "4K", "VR")

        /** [n] fake titles dated newest first from 2026-11-28 downwards, placeholder art (no poster url). */
        fun fakeTitles(n: Int, future: Int = 0) = List(n) { i ->
            val code = listOf("SSIS", "IPX", "ABP", "MIDV", "STARS", "PRED", "SSNI", "CAWD", "JUL", "DASS", "MIAA", "FSDSS")[i % 12] + "-%03d".format(100 + i * 7)
            val date = if (i < future) "2027-01-%02d".format(10 - i % 9) else java.time.LocalDate.of(2026, 11, 28).minusDays((i - future).toLong()).toString()
            Title("id-$i", code, "Sample title ${i + 1}", date, null, 90 + i, "Studio Placeholder",
                listOf("Actress ${'A' + i % 6}"), listOf(tagPool[i % 8], tagPool[(i + 3) % 8]))
        }
    }
}
