package app.wl

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.net.HttpURLConnection
import java.net.URL

object Import {
    /** Blocking (may download): call off the main thread. */
    fun load(input: String): String {
        var text = input.removePrefix("\uFEFF").trim()
        require(!text.startsWith("happ://crypt")) { "зашифрованные ссылки Happ не поддерживаются" }
        for (prefix in listOf("hiddify://import/", "happ://add/"))
            if (text.startsWith(prefix)) text = text.removePrefix(prefix).substringBefore('#')
        if (text.startsWith("v2rayng://"))
            text = Uri.parse(text).getQueryParameter("url") ?: error("в ссылке нет url")
        if (text.startsWith("http://") || text.startsWith("https://")) text = download(text).trim()
        return convert(text)
    }

    private fun download(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 15000
        c.setRequestProperty("User-Agent", "v2rayNG/1.10")
        return try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
    }

    private fun convert(text: String): String = when {
        text.startsWith("[") -> text // array of Xray profiles
        text.startsWith("{") -> {
            val out = JSONObject(text).getJSONArray("outbounds")
            if (out.getJSONObject(0).has("type")) singBox(out) else text
        }
        Regex("(?m)^proxies:").containsMatchIn(text) -> clash(text)
        else -> Links.toConfig(text)
    }

    private fun clash(text: String): String {
        val root = Yaml(SafeConstructor(LoaderOptions())).load<Any>(text) as Map<*, *>
        return Links.assemble((root["proxies"] as List<*>).mapNotNull { item ->
            runCatching {
                val p = item as Map<*, *>
                fun sub(key: String) = p[key] as? Map<*, *>
                val ws = sub("ws-opts"); val x = sub("xhttp-opts"); val reality = sub("reality-opts")
                require(p["plugin"] == null && p["obfs"] == null)
                val type = p["type"].toString()
                val values = mapOf(
                    "type" to p["network"],
                    "path" to (ws?.get("path") ?: x?.get("path")),
                    "host" to ((ws?.get("headers") as? Map<*, *>)?.get("Host") ?: x?.get("host")),
                    "mode" to x?.get("mode"),
                    "serviceName" to sub("grpc-opts")?.get("grpc-service-name"),
                    "sni" to (p["servername"] ?: p["sni"]),
                    "fp" to p["client-fingerprint"],
                    "alpn" to (p["alpn"] as? List<*>)?.joinToString(","),
                    "pbk" to reality?.get("public-key"), "sid" to reality?.get("short-id"))
                val security = when {
                    reality != null -> "reality"
                    p["tls"] == true || type == "trojan" -> "tls"
                    else -> "none"
                }
                p["name"].toString() to Links.outbound(type, p["server"].toString(),
                    p["port"].toString().toInt(), (p["uuid"] ?: p["password"]).toString(),
                    p["cipher"]?.toString(), p["flow"]?.toString(), security) { values[it]?.toString() }
            }.getOrNull()
        })
    }

    private fun singBox(out: JSONArray): String =
        Links.assemble((0 until out.length()).mapNotNull { i ->
            runCatching {
                val p = out.getJSONObject(i)
                val tls = p.optJSONObject("tls")
                val reality = tls?.optJSONObject("reality")?.takeIf { it.optBoolean("enabled") }
                val t = p.optJSONObject("transport")
                require(!p.has("obfs") && !p.has("plugin"))
                fun JSONObject?.str(key: String) = this?.optString(key)?.takeIf { it.isNotEmpty() }
                val values = mapOf(
                    "type" to t.str("type"), "path" to t.str("path"),
                    "host" to (t?.optJSONObject("headers").str("Host") ?: t.str("host")),
                    "serviceName" to t.str("service_name"),
                    "sni" to tls.str("server_name"),
                    "fp" to tls?.optJSONObject("utls").str("fingerprint"),
                    "alpn" to tls?.optJSONArray("alpn")?.let { a -> (0 until a.length()).joinToString(",") { a.getString(it) } },
                    "pbk" to reality.str("public_key"), "sid" to reality.str("short_id"))
                val security = if (reality != null) "reality" else if (tls?.optBoolean("enabled") == true) "tls" else "none"
                p.optString("tag") to Links.outbound(p.getString("type"), p.getString("server"),
                    p.getInt("server_port"), p.str("uuid") ?: p.getString("password"),
                    p.str("method") ?: p.str("security"), p.str("flow"), security) { values[it] }
            }.getOrNull()
        })
}
