package app.wl

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.*
import android.widget.*
import java.io.File

class MainActivity : Activity() {
    private lateinit var list: ListView
    private lateinit var status: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var servers = emptyList<String>()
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
        showServers()
        handler.post(object : Runnable {
            override fun run() {
                status.text = XrayVpnService.status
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
        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_single_choice,
            listOf("По умолчанию / авто") + servers)
        list.setItemChecked(0, true)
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
        importFrom { contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() } }
    }

    private fun importFrom(source: () -> String) {
        toast("Импорт…")
        Thread {
            val result = runCatching {
                val raw = Import.load(source())
                require(Config.servers(raw).isNotEmpty()) { "в файле нет серверов" }
                Config.build(raw, null)
                file.writeText(raw)
            }
            runOnUiThread {
                result.onSuccess { showServers(); toast("Серверов: ${servers.size}") }
                    .onFailure { toast("Не удалось импортировать: ${it.message}") }
            }
        }.start()
    }

    private fun askLink() {
        val input = EditText(this).apply { hint = "https://… или vless://…" }
        android.app.AlertDialog.Builder(this).setTitle("Ссылка или подписка").setView(input)
            .setPositiveButton("Импортировать") { _, _ ->
                val value = input.text.toString()
                importFrom { value }
            }
            .setNegativeButton("Отмена", null).show()
    }
}
