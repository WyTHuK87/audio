package app.wl

import org.json.JSONArray
import org.json.JSONObject

object Config {
    private fun names(profiles: JSONArray) = (0 until profiles.length()).map {
        "${it + 1}. ${profiles.getJSONObject(it).optString("remarks", "профиль")}"
    }

    private fun proxies(json: JSONObject): List<String> {
        val out = json.getJSONArray("outbounds")
        return (0 until out.length()).map { out.getJSONObject(it) }
            .filter { it.getString("protocol") !in setOf("freedom", "blackhole", "dns") }
            .map { it.optString("tag") }
    }

    fun servers(raw: String): List<String> =
        if (raw.trimStart().startsWith("[")) names(JSONArray(raw)) else proxies(JSONObject(raw))

    /** selected == null: first profile, or the config's own routing. */
    fun build(raw: String, selected: String?): String {
        // geosite:ru is not a standard category
        val text = raw.replace("\"geosite:ru\"", "\"geosite:category-ru\"")
        var server = selected
        val json = if (text.trimStart().startsWith("[")) {
            val all = JSONArray(text)
            val index = names(all).indexOf(selected).coerceAtLeast(0)
            server = null
            all.getJSONObject(index)
        } else JSONObject(text)
        // Replace local SOCKS/HTTP ports with a TUN inbound
        json.put("inbounds", JSONArray().put(JSONObject("""
            {"tag":"tun","protocol":"tun","settings":{"name":"xray0","MTU":1500},
             "sniffing":{"enabled":true,"destOverride":["http","tls","quic"],"routeOnly":true}}
        """)))
        val routing = json.optJSONObject("routing") ?: JSONObject().also { json.put("routing", it) }
        routing.put("domainStrategy", "IPIfNonMatch")
        if (server != null) {
            val tags = proxies(json)
            val rules = routing.optJSONArray("rules") ?: JSONArray()
            for (i in 0 until rules.length()) {
                val rule = rules.getJSONObject(i)
                if (rule.has("balancerTag") || rule.optString("outboundTag") in tags) {
                    rule.remove("balancerTag")
                    rule.put("outboundTag", server)
                }
            }
            // unmatched traffic goes to the first outbound
            val out = json.getJSONArray("outbounds")
            val list = (0 until out.length()).map { out.getJSONObject(it) }
                .sortedBy { if (it.optString("tag") == server) 0 else 1 }
            json.put("outbounds", JSONArray().apply { list.forEach { put(it) } })
        }
        return json.toString()
    }
}
