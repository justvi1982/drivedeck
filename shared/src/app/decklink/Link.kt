package app.decklink

import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface

/**
 * The tiny protocol between DriveDeck (front, on the TBox) and KidsDeck (back screen).
 *
 * Both sides sit on the TBox's Wi-Fi hotspot. Messages are small JSON objects sent as
 * UDP packets on [PORT]. Each side broadcasts a "here" message every few seconds so the
 * other can find it, then talks to it directly.
 *
 * Messages (field "t"). Commands from the front carry "to": the back screens they are
 * for (a JSON array of screen names, or "*" for all).
 *  - here    {role, name, …status}            either side: "I'm here". The back adds
 *            vol (0-100), muted, what ("yt-sync", "yt-solo", app package or ""), playing
 *  - yt      {v, p: positionMs, s: 1/0}       front → back, about once a second: play along
 *  - play    {v, p: startMs}                  front → back: play this YouTube video on its own
 *  - url     {url, pkg}                       front → back: open a link (Netflix, Prime…) in an app
 *  - open    {pkg}                            front → back: open this app
 *  - ps      {a: "play" | "pause"}            front → back: play or pause what's playing
 *  - vol     {v: 0-100} or {mute: true/false} front → back: volume
 *  - stop    {}                               front → back: stop playing
 *  - mirror  {id, port}                       front → back, every few seconds while mirroring:
 *            show the front screen. The back connects to the sender's address on [port]
 *            (TCP) and gets an H.264 stream, see [MirrorStream]. Same id = same session.
 *  - mirror-stop {id}                         front → back: stop showing the front screen
 *
 * Every received message gets "_from": the sender's IP address.
  */
object Link {
    const val PORT = 47811
    const val MIRROR_PORT = 47812
    const val ROLE_FRONT = "front"
    const val ROLE_BACK = "back"

    const val YOUTUBE = "com.google.android.youtube"
    const val YOUTUBE_KIDS = "com.google.android.apps.youtube.kids"
    const val NETFLIX = "com.netflix.mediaclient"
    const val PRIME = "com.amazon.avod.thirdpartyclient"
    const val PRIME_TV = "com.amazon.amazonvideo.livingroom"

    fun openSocket(): DatagramSocket = DatagramSocket(null).apply {
        reuseAddress = true
        broadcast = true
        bind(InetSocketAddress(PORT))
    }

    fun msg(type: String, role: String): JSONObject = JSONObject().put("t", type).put("role", role)

    /** Whether a command is meant for the back screen called [name]. */
    fun isFor(msg: JSONObject, name: String): Boolean {
        val to = msg.opt("to") ?: return true
        if (to == "*") return true
        val arr = to as? org.json.JSONArray ?: return true
        for (i in 0 until arr.length()) if (arr.optString(i).equals(name, ignoreCase = true)) return true
        return false
    }

    /** The first web link in a piece of shared text. */
    fun firstUrl(text: String?): String? =
        text?.let { Regex("""https?://\S+""").find(it)?.value?.trimEnd('.', ',', ')', '"', '\'') }

    /** Which app should open a link: Netflix, Prime Video or YouTube, or null. */
    fun appForUrl(url: String): String? {
        val u = url.lowercase()
        return when {
            u.contains("netflix.com") -> NETFLIX
            u.contains("primevideo.com") || u.contains("/gp/video") || u.contains("amazon.") && u.contains("video") -> PRIME
            youtubeId(url) != null -> YOUTUBE
            else -> null
        }
    }

    /** A Netflix title link turned into a "watch" link, so it starts playing. */
    fun netflixWatchUrl(url: String): String {
        val id = Regex("""netflix\.com/(?:[a-z]{2}(?:-[a-z]{2})?/)?(?:title|watch)/(\d+)""").find(url)?.groupValues?.get(1)
        return if (id != null) "https://www.netflix.com/watch/$id" else url
    }

    /** Broadcast addresses of every active IPv4 network (e.g. 192.168.43.255 on the hotspot). */
    fun broadcastAddresses(): List<InetAddress> {
        val out = ArrayList<InetAddress>()
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return out
            for (ni in ifaces.toList()) {
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) {
                    if (ia.address is Inet4Address) ia.broadcast?.let { out.add(it) }
                }
            }
        } catch (e: Exception) {
        }
        if (out.isEmpty()) {
            try { out.add(InetAddress.getByName("255.255.255.255")) } catch (e: Exception) {}
        }
        return out.distinct()
    }

    fun send(socket: DatagramSocket?, msg: JSONObject, to: InetAddress) {
        if (socket == null) return
        val data = msg.toString().toByteArray(Charsets.UTF_8)
        try {
            socket.send(DatagramPacket(data, data.size, to, PORT))
        } catch (e: Exception) {
        }
    }

    fun broadcast(socket: DatagramSocket?, msg: JSONObject) {
        for (addr in broadcastAddresses()) send(socket, msg, addr)
    }

    fun parse(packet: DatagramPacket): JSONObject? = try {
        JSONObject(String(packet.data, packet.offset, packet.length, Charsets.UTF_8))
    } catch (e: Exception) {
        null
    }

    /** Video id from a YouTube link (watch?v=, youtu.be/, shorts/, live/, embed/), or null. */
    fun youtubeId(text: String?): String? {
        if (text == null) return null
        val patterns = listOf(
            Regex("""[?&]v=([A-Za-z0-9_-]{11})"""),
            Regex("""youtu\.be/([A-Za-z0-9_-]{11})"""),
            Regex("""/(?:shorts|live|embed)/([A-Za-z0-9_-]{11})"""),
        )
        for (p in patterns) p.find(text)?.let { return it.groupValues[1] }
        return null
    }

    /** Start time in ms from a link's t= parameter ("t=95", "t=1m35s"), or 0. */
    fun youtubeStartMs(text: String?): Long {
        val raw = text?.let { Regex("""[?&]t=([0-9hms]+)""").find(it)?.groupValues?.get(1) } ?: return 0L
        raw.toLongOrNull()?.let { return it * 1000L }
        var total = 0L
        Regex("""(\d+)([hms])""").findAll(raw).forEach {
            val n = it.groupValues[1].toLong()
            total += when (it.groupValues[2]) { "h" -> n * 3600; "m" -> n * 60; else -> n }
        }
        return total * 1000L
    }
}
