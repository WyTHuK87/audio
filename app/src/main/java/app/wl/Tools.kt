package app.wl

import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.Executors

object Tools {
    private fun endpoint(out: JSONObject): Pair<String, Int>? {
        if (out.optString("protocol") in setOf("freedom", "blackhole", "dns", "hysteria")) return null
        val s = out.optJSONObject("settings") ?: return null
        val node = s.optJSONArray("vnext")?.optJSONObject(0)
            ?: s.optJSONArray("servers")?.optJSONObject(0) ?: s
        val host = node.optString("address")
        return if (host.isEmpty()) null else host to node.optInt("port")
    }

    private fun first(outbounds: JSONArray) =
        (0 until outbounds.length()).firstNotNullOfOrNull { endpoint(outbounds.getJSONObject(it)) }

    /** TCP connect time in ms for each server; -1 = no answer. Blocking. */
    fun ping(raw: String): Map<String, Long> {
        val names = Config.servers(raw)
        val targets: List<Pair<String, Int>?> = if (raw.trimStart().startsWith("[")) {
            val all = JSONArray(raw)
            (0 until all.length()).map { first(all.getJSONObject(it).getJSONArray("outbounds")) }
        } else {
            val out = JSONObject(raw).getJSONArray("outbounds")
            val byTag = (0 until out.length()).map { out.getJSONObject(it) }.associateBy { it.optString("tag") }
            names.map { name -> byTag[name]?.let { endpoint(it) } }
        }
        val pool = Executors.newFixedThreadPool(16)
        try {
            val jobs = targets.map { target -> Callable {
                if (target == null) null else runCatching {
                    val start = System.nanoTime()
                    Socket().use { it.connect(InetSocketAddress(target.first, target.second), 3000) }
                    (System.nanoTime() - start) / 1_000_000
                }.getOrDefault(-1L)
            } }
            return names.zip(pool.invokeAll(jobs).map { it.get() })
                .mapNotNull { (name, ms) -> ms?.let { name to it } }.toMap()
        } finally { pool.shutdown() }
    }
}
