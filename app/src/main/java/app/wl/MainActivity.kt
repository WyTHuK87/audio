package app.wl

import android.app.Activity
import android.content.Intent
import android.net.TrafficStats
import android.net.VpnService
import android.view.Menu
import android.view.MenuItem
import android.os.*
import android.widget.*
import java.io.File

class MainActivity : Activity() {
    private lateinit var list: ListView
    private lateinit var status: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var servers = emptyList<String>()
    private var pings = emptyMap<String, Long>()
    private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }
    private val file get() = File(filesDir, "config.json")

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        status = TextView(this).apply { textSize = 20f; setPadding(32, 32, 32, 32) }
        list = ListView(this).apply { choiceMode = ListView.CHOICE_MODE_SINGLE }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
        }
        root.addView(status)
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(button("Импортировать файл") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1)
        })
        root.addView(button("Вставить ссылку") { askLink() })
        root.addView(button("Подключить") {
            if (!file.exists()) toast("Сначала импортируйте конфиг")
            else VpnService.prepare(this)?.let { startActivityForResult(it, 2) } ?: connect()
        })
        root.addView(button("Отключить") {
            startService(Intent(this, XrayVpnService::class.java).setAction("stop"))
        })
        setContentView(root)
        list.setOnItemClickListener { _, _, position, _ ->
            prefs.edit().putString("selected", servers.getOrNull(position - 1)).apply()
        }
        showServers()
        handler.post(object : Runnable {
            override fun run() {
                val down = TrafficStats.getUidRxBytes(applicationInfo.uid) / 1_048_576
                val up = TrafficStats.getUidTxBytes(applicationInfo.uid) / 1_048_576
                status.text = "${XrayVpnService.status}\n↓ $down МБ  ↑ $up МБ"
                handler.postDelayed(this, 500)
            }
        })
    }

    override fun onDestroy() { handler.removeCallbacksAndMessages(null); super.onDestroy() }

    private fun button(label: String, action: () -> Unit) =
        Button(this).apply { text = label; setOnClickListener { action() } }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun showServers() {
        servers = if (file.exists()) Config.servers(file.readText()) else emptyList()
        servers = servers.sortedBy { pings[it]?.takeIf { ms -> ms >= 0 } ?: Long.MAX_VALUE }
        val labels = servers.map { name ->
            val ms = pings[name]
            if (ms == null) name else if (ms < 0) "$name  (нет ответа)" else "$name  ($ms мс)"
        }
        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_single_choice,
            listOf("По умолчанию / авто") + labels)
        list.setItemChecked(servers.indexOf(prefs.getString("selected", null)) + 1, true)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        listOf("Проверить пинг", "Обновить подписку", "Приложения мимо VPN", "Журнал")
            .forEachIndexed { i, title -> menu.add(0, i, i, title) }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            0 -> ping()
            1 -> prefs.getString("sub", null)?.let { url -> importFrom(url) { url } }
                ?: toast("Сначала добавьте подписку через «Вставить ссылку»")
            2 -> chooseApps()
            3 -> showLog()
        }
        return true
    }

    private fun ping() {
        if (!file.exists()) return toast("Сначала импортируйте конфиг")
        toast("Проверяю…")
        val raw = file.readText()
        Thread {
            val result = runCatching { Tools.ping(raw) }
            runOnUiThread {
                result.onSuccess { pings = it; showServers() }.onFailure { toast("Ошибка: ${it.message}") }
            }
        }.start()
    }

    private fun chooseApps() {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0)
            .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
            .filter { it.second != packageName }.distinctBy { it.second }.sortedBy { it.first.lowercase() }
        val chosen = HashSet(prefs.getStringSet("bypass", emptySet())!!)
        android.app.AlertDialog.Builder(this).setTitle("Мимо VPN")
            .setMultiChoiceItems(apps.map { it.first }.toTypedArray(),
                BooleanArray(apps.size) { apps[it].second in chosen }) { _, i, on ->
                if (on) chosen.add(apps[i].second) else chosen.remove(apps[i].second)
            }
            .setPositiveButton("Сохранить") { _, _ ->
                prefs.edit().putStringSet("bypass", chosen).apply()
                toast("Переподключитесь, чтобы применить")
            }
            .setNegativeButton("Отмена", null).show()
    }

    private fun showLog() {
        val log = runCatching {
            Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "300"))
                .inputStream.bufferedReader().use { it.readText() }
        }.getOrElse { "Не удалось прочитать журнал: ${it.message}" }
        val view = TextView(this).apply { text = log; textSize = 11f; setTextIsSelectable(true) }
        android.app.AlertDialog.Builder(this).setTitle("Журнал")
            .setView(ScrollView(this).apply { addView(view) })
            .setPositiveButton("Закрыть", null).show()
    }

    private fun connect() {
        val intent = Intent(this, XrayVpnService::class.java)
            .putExtra("server", servers.getOrNull(list.checkedItemPosition - 1))
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (result != RESULT_OK) return
        if (request == 2) return connect()
        val uri = data?.data ?: return
        importFrom(null) { contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() } }
    }

    private fun importFrom(link: String?, source: () -> String) {
        toast("Импорт…")
        Thread {
            val result = runCatching {
                val raw = Import.load(source())
                require(Config.servers(raw).isNotEmpty()) { "в файле нет серверов" }
                Config.build(raw, null)
                file.writeText(raw)
            }
            runOnUiThread {
                result.onSuccess {
                    val isSub = link != null && listOf("http", "hiddify://", "happ://add", "v2rayng://")
                        .any { link.startsWith(it) }
                    prefs.edit().putString("sub", if (isSub) link else null).apply()
                    pings = emptyMap()
                    showServers()
                    toast("Серверов: ${servers.size}")
                }
                    .onFailure { toast("Не удалось импортировать: ${it.message}") }
            }
        }.start()
    }

    private fun askLink() {
        val input = EditText(this).apply { hint = "https://… или vless://…" }
        android.app.AlertDialog.Builder(this).setTitle("Ссылка или подписка").setView(input)
            .setPositiveButton("Импортировать") { _, _ ->
                val value = input.text.toString()
                importFrom(value.trim()) { value }
            }
            .setNegativeButton("Отмена", null).show()
    }
}
