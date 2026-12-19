package app.drivedeck

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * Finds the video id of what the YouTube app is playing. The app's "now playing" session
 * only gives the title, the channel and the length, so this searches YouTube for the title
 * and picks the result that matches all three. Blocking: call it off the main thread.
 */
object YouTubeLookup {

    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val CLIENT_VERSION = "2.20241210.01.00"
    private const val TIMEOUT_MS = 6000

    private data class Hit(val id: String, val title: String, val channel: String, val seconds: Int)

    private val cache = object : LinkedHashMap<String, String>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 30
    }

    /** The video id for this title (and channel and length, if known), or null. */
    fun find(title: String, channel: String?, durationMs: Long): String? {
        if (title.isBlank()) return null
        val key = "$title|${channel.orEmpty()}"
        synchronized(cache) { cache[key]?.let { return it } }
        val query = if (channel.isNullOrBlank()) title else "$title $channel"
        val hits = try {
            searchApi(query)
        } catch (e: Exception) {
            emptyList()
        }.ifEmpty {
            try { searchPage(query) } catch (e: Exception) { emptyList() }
        }
        val best = pick(hits, title, channel, durationMs) ?: return null
        synchronized(cache) { cache[key] = best }
        return best
    }

    // ---------------------------------------------------------------- matching

    private fun pick(hits: List<Hit>, title: String, channel: String?, durationMs: Long): String? {
        val t = norm(title)
        val c = channel?.let { norm(it) }.orEmpty()
        val sec = (durationMs / 1000L).toInt()
        var bestId: String? = null
        var bestScore = 0
        for (h in hits) {
            val ht = norm(h.title)
            var score = when {
                ht == t -> 4
                ht.contains(t) || t.contains(ht) -> 2
                overlap(ht, t) >= 0.7 -> 1
                else -> 0
            }
            if (c.isNotEmpty() && norm(h.channel) == c) score += 2
            if (sec > 0 && h.seconds > 0) {
                val d = abs(h.seconds - sec)
                if (d <= 2) score += 2 else if (d <= 10) score += 1 else if (d > 60) score -= 2
            }
            if (score > bestScore) {
                bestScore = score
                bestId = h.id
            }
        }
        // An exact title, or a close title backed up by the channel or the length.
        return if (bestScore >= 4) bestId else null
    }

    private fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            .replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()

    private fun overlap(a: String, b: String): Double {
        val wa = a.split(' ').filter { it.isNotBlank() }.toSet()
        val wb = b.split(' ').filter { it.isNotBlank() }.toSet()
        if (wa.isEmpty() || wb.isEmpty()) return 0.0
        return wa.intersect(wb).size.toDouble() / maxOf(wa.size, wb.size)
    }

    // ---------------------------------------------------------------- searching

    /** YouTube's own web search API (what youtube.com uses); no key or cookies needed. */
    private fun searchApi(query: String): List<Hit> {
        val loc = Locale.getDefault()
        val body = JSONObject()
            .put("context", JSONObject().put("client", JSONObject()
                .put("clientName", "WEB")
                .put("clientVersion", CLIENT_VERSION)
                .put("hl", loc.language.ifBlank { "en" })
                .put("gl", loc.country.ifBlank { "NL" })))
            .put("query", query)
        val conn = URL("https://www.youtube.com/youtubei/v1/search?prettyPrint=false").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("X-YouTube-Client-Name", "1")
            conn.setRequestProperty("X-YouTube-Client-Version", CLIENT_VERSION)
            conn.setRequestProperty("Origin", "https://www.youtube.com")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return emptyList()
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            return collect(JSONObject(text))
        } finally {
            conn.disconnect()
        }
    }

    /** Fallback: the normal search page, which carries the same data as JSON. */
    private fun searchPage(query: String): List<Hit> {
        val q = URLEncoder.encode(query, "UTF-8")
        val conn = URL("https://www.youtube.com/results?search_query=$q").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Accept-Language", "${Locale.getDefault().toLanguageTag()},en;q=0.8")
            // Skips the cookie question YouTube asks in Europe.
            conn.setRequestProperty("Cookie", "SOCS=CAI; CONSENT=YES+")
            if (conn.responseCode !in 200..299) return emptyList()
            val html = conn.inputStream.bufferedReader().use { it.readText() }
            val start = html.indexOf("ytInitialData")
            if (start < 0) return emptyList()
            val open = html.indexOf('{', start)
            if (open < 0) return emptyList()
            val json = balanced(html, open) ?: return emptyList()
            return collect(JSONObject(json))
        } finally {
            conn.disconnect()
        }
    }

    /** The JSON object that starts at [open], or null. */
    private fun balanced(s: String, open: Int): String? {
        var depth = 0
        var inString = false
        var escape = false
        for (i in open until s.length) {
            val ch = s[i]
            if (inString) {
                if (escape) escape = false
                else if (ch == '\\') escape = true
                else if (ch == '"') inString = false
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return s.substring(open, i + 1)
                }
            }
        }
        return null
    }

    /** Every "videoRenderer" in a search response, in order. */
    private fun collect(root: Any): List<Hit> {
        val out = ArrayList<Hit>()
        fun walk(node: Any?) {
            if (out.size >= 20) return
            when (node) {
                is JSONObject -> {
                    node.optJSONObject("videoRenderer")?.let { v -> toHit(v)?.let { out.add(it) } }
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        if (k != "videoRenderer") walk(node.opt(k))
                    }
                }
                is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i))
            }
        }
        walk(root)
        return out
    }

    private fun toHit(v: JSONObject): Hit? {
        val id = v.optString("videoId")
        if (id.length != 11) return null
        val title = text(v.optJSONObject("title"))
        val channel = text(v.optJSONObject("ownerText")).ifBlank { text(v.optJSONObject("longBylineText")) }
        val length = text(v.optJSONObject("lengthText"))
        return Hit(id, title, channel, seconds(length))
    }

    private fun text(o: JSONObject?): String {
        if (o == null) return ""
        o.optString("simpleText").takeIf { it.isNotBlank() }?.let { return it }
        val runs = o.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) sb.append(runs.optJSONObject(i)?.optString("text").orEmpty())
        return sb.toString()
    }

    /** "1:02:03" → 3723. */
    private fun seconds(s: String): Int {
        val parts = s.trim().split(':').mapNotNull { it.trim().toIntOrNull() }
        if (parts.isEmpty()) return 0
        return parts.fold(0) { acc, p -> acc * 60 + p }
    }
}
