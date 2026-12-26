package app.wl

import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/** Turns a list of share links (or a base64 subscription) into an Xray config. */
object Links {
    private val schemes = listOf("vmess", "vless", "trojan", "ss", "hysteria2", "hy2")

    private fun b64(s: String) =
        String(Base64.decode(s.trim().replace('-', '+').replace('_', '/'), Base64.DEFAULT))

    private fun obj(vararg pairs: Pair<String, Any?>) =
        JSONObject().apply { pairs.forEach { put(it.first, it.second) } }

    private fun arr(vararg items: Any) = JSONArray().apply { items.forEach { put(it) } }

    fun toConfig(text: String): String {
        val body = if ("://" in text) text else b64(text.filterNot { it.isWhitespace() })
        return assemble(body.lineSequence().map { it.trim() }
            .filter { it.substringBefore("://", "") in schemes }
            // unsupported or broken links are skipped
            .mapNotNull { runCatching { parse(it) }.getOrNull() }.toList())
    }

    fun assemble(items: List<Pair<String, JSONObject>>): String {
        require(items.isNotEmpty()) { "не найдено поддерживаемых серверов" }
        val outbounds = JSONArray()
        items.forEachIndexed { i, (name, out) ->
            outbounds.put(out.put("tag", "srv-%03d %s".format(i + 1, name.take(40))))
        }
        val first = outbounds.getJSONObject(0).getString("tag")
        outbounds.put(obj("tag" to "direct", "protocol" to "freedom"))
        outbounds.put(obj("tag" to "block", "protocol" to "blackhole"))
        val rules = arr(
            obj("type" to "field", "ip" to arr("geoip:private", "geoip:ru"), "outboundTag" to "direct"),
            obj("type" to "field", "domain" to arr("geosite:category-ru", "regexp:.*\\.ru$"), "outboundTag" to "direct"),
            obj("type" to "field", "network" to "tcp,udp", "balancerTag" to "auto")
        )
        return obj(
            "log" to obj("loglevel" to "warning"),
            "outbounds" to outbounds,
            "routing" to obj("rules" to rules, "balancers" to arr(obj(
                "tag" to "auto", "selector" to arr("srv-"),
                "strategy" to obj("type" to "leastPing"), "fallbackTag" to first))),
            "observatory" to obj("subjectSelector" to arr("srv-"),
                "probeURL" to "https://www.gstatic.com/generate_204",
                "probeInterval" to "5m", "enableConcurrency" to true)
        ).toString()
    }

    private fun parse(line: String): Pair<String, JSONObject> {
        if (line.startsWith("vmess://")) return vmess(line.removePrefix("vmess://"))
        var uri = Uri.parse(line)
        val name = uri.fragment ?: ""
        if (uri.scheme == "ss") {
            var main = line.removePrefix("ss://").substringBefore('#')
            require("plugin=" !in main)
            main = main.substringBefore('?').trimEnd('/')
            if ('@' !in main) main = b64(main) // legacy form
            var user = Uri.decode(main.substringBeforeLast('@'))
            if (':' !in user) user = b64(user)
            val server = Uri.parse("ss://x@" + main.substringAfterLast('@'))
            return name to obj("protocol" to "shadowsocks", "settings" to obj("servers" to arr(obj(
                "address" to server.host!!.trim('[', ']'), "port" to server.port,
                "method" to user.substringBefore(':'), "password" to user.substringAfter(':')))))
        }
        val q = { key: String -> uri.getQueryParameter(key)?.takeIf { it.isNotEmpty() } }
        val host = uri.host!!.trim('[', ']')
        val port = uri.port.also { require(it > 0) }
        val secret = uri.userInfo!!
        return name to when (uri.scheme) {
            "vless" -> obj("protocol" to "vless", "settings" to obj("vnext" to arr(obj(
                "address" to host, "port" to port, "users" to arr(obj(
                    "id" to secret, "encryption" to (q("encryption") ?: "none"), "flow" to q("flow")))))),
                "streamSettings" to stream(q, q("security") ?: "none"))
            "trojan" -> obj("protocol" to "trojan", "settings" to obj("servers" to arr(obj(
                "address" to host, "port" to port, "password" to secret))),
                "streamSettings" to stream(q, q("security") ?: "tls"))
            else -> {
                require(q("obfs") == null) // Salamander is not supported yet
                obj("protocol" to "hysteria",
                    "settings" to obj("version" to 2, "address" to host, "port" to port),
                    "streamSettings" to obj("network" to "hysteria", "security" to "tls",
                        "tlsSettings" to obj("serverName" to (q("sni") ?: host), "alpn" to arr("h3")),
                        "hysteriaSettings" to obj("version" to 2, "auth" to secret)))
            }
        }
    }

    fun outbound(type: String, host: String, port: Int, secret: String, cipher: String?,
                 flow: String?, security: String, q: (String) -> String?): JSONObject {
        fun vnext(user: JSONObject) = obj("vnext" to arr(obj("address" to host, "port" to port, "users" to arr(user))))
        fun servers(vararg extra: Pair<String, Any?>) =
            obj("servers" to arr(obj("address" to host, "port" to port, "password" to secret, *extra)))
        return when (type) {
            "vless" -> obj("protocol" to "vless", "streamSettings" to stream(q, security),
                "settings" to vnext(obj("id" to secret, "encryption" to "none", "flow" to flow)))
            "vmess" -> obj("protocol" to "vmess", "streamSettings" to stream(q, security),
                "settings" to vnext(obj("id" to secret, "security" to (cipher ?: "auto"))))
            "trojan" -> obj("protocol" to "trojan", "streamSettings" to stream(q, security), "settings" to servers())
            "ss", "shadowsocks" -> obj("protocol" to "shadowsocks", "settings" to servers("method" to cipher!!))
            "hysteria2" -> obj("protocol" to "hysteria",
                "settings" to obj("version" to 2, "address" to host, "port" to port),
                "streamSettings" to obj("network" to "hysteria", "security" to "tls",
                    "tlsSettings" to obj("serverName" to (q("sni") ?: host), "alpn" to arr("h3")),
                    "hysteriaSettings" to obj("version" to 2, "auth" to secret)))
            else -> error("протокол $type не поддерживается")
        }
    }

    private fun vmess(data: String): Pair<String, JSONObject> {
        // some links carry an extra ?fp=... after the base64 part
        val j = JSONObject(b64(data.substringBefore('?').substringBefore('#')))
        val extra = Uri.parse("x://x?" + data.substringAfter('?', ""))
        val q = { key: String ->
            val field = when (key) { "type" -> "net"; "headerType" -> "type"; "serviceName" -> "path"; else -> key }
            j.optString(field).takeIf { it.isNotEmpty() && it != "null" }
                ?: extra.getQueryParameter(key)
        }
        return j.optString("ps") to obj("protocol" to "vmess", "settings" to obj("vnext" to arr(obj(
            "address" to j.getString("add"), "port" to j.getString("port").toInt(),
            "users" to arr(obj("id" to j.getString("id"), "security" to (q("scy") ?: "auto")))))),
            "streamSettings" to stream(q, j.optString("tls").ifEmpty { "none" }))
    }

    private fun stream(q: (String) -> String?, security: String): JSONObject {
        val network = q("type") ?: "tcp"
        val result = obj("network" to network, "security" to security)
        val host = q("host")
        val path = q("path") ?: "/"
        when (network) {
            "ws" -> result.put("wsSettings", obj("path" to path, "host" to host))
            "httpupgrade" -> result.put("httpupgradeSettings", obj("path" to path, "host" to host))
            "xhttp" -> result.put("xhttpSettings", obj("path" to path, "host" to host,
                "mode" to q("mode"), "extra" to q("extra")?.let { JSONObject(it) }))
            "grpc" -> result.put("grpcSettings", obj("serviceName" to (q("serviceName") ?: "")))
            "tcp", "raw" -> require(q("headerType") != "http")
            else -> error("транспорт $network не поддерживается")
        }
        val tls = obj("serverName" to (q("sni") ?: host), "fingerprint" to q("fp"))
        when (security) {
            "tls" -> result.put("tlsSettings", tls.put("cipherSuites", q("cs"))
                .put("alpn", q("alpn")?.let { JSONArray(it.split(",")) }))
            "reality" -> result.put("realitySettings", tls.put("publicKey", q("pbk"))
                .put("shortId", q("sid") ?: "").put("spiderX", q("spx") ?: "/"))
        }
        q("fm")?.let { result.put("finalmask", JSONObject(it)) }
        return result
    }
}
