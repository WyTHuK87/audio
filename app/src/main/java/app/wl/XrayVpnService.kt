package app.wl

import android.app.*
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import java.io.File
import java.util.concurrent.Executors

class XrayVpnService : VpnService(), CoreCallbackHandler {
    companion object {
        @Volatile var status = "Отключено"
    }

    private val worker = Executors.newSingleThreadExecutor()
    private var tun: ParcelFileDescriptor? = null
    private var core: CoreController? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            worker.execute { disconnect("Отключено"); stopSelf() }
            return START_NOT_STICKY
        }
        showNotification()
        val server = intent?.getStringExtra("server")
        worker.execute {
            try {
                disconnect("Подключение…")
                connect(server)
                status = "Подключено: ${server ?: "авто"}"
            } catch (e: Exception) {
                disconnect("Ошибка: ${e.message}")
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    // Xray reads geo files from disk, so copy them out of the APK
    private fun copyGeoFiles() {
        for (name in listOf("geoip.dat", "geosite.dat")) {
            val temp = File(filesDir, "$name.tmp")
            assets.open(name).use { input -> temp.outputStream().use { input.copyTo(it) } }
            check(temp.renameTo(File(filesDir, name))) { "не удалось сохранить $name" }
        }
    }

    private fun connect(server: String?) {
        val config = Config.build(File(filesDir, "config.json").readText(), server)
        copyGeoFiles()
        Libv2ray.initCoreEnv(filesDir.absolutePath, "")
        val builder = Builder()
            .setSession("WL Client")
            .setMtu(1500)
            .addAddress("10.10.0.2", 32)
            .addAddress("fd00::2", 128)
            .addRoute("0.0.0.0", 0)
            .addRoute("::", 0)
            .addDnsServer("1.1.1.1")
            .addDisallowedApplication(packageName) // prevents a routing loop
        val bypass = getSharedPreferences("app", MODE_PRIVATE).getStringSet("bypass", emptySet())!!
        // an app may have been removed since it was chosen
        bypass.forEach { runCatching { builder.addDisallowedApplication(it) } }
        tun = builder.establish() ?: error("нет разрешения VPN")
        core = Libv2ray.newCoreController(this).also { it.startLoop(config, tun!!.fd) }
    }

    private fun disconnect(newStatus: String) {
        runCatching { core?.stopLoop() }
        runCatching { tun?.close() }
        core = null
        tun = null
        status = newStatus
    }

    private fun showNotification() {
        if (Build.VERSION.SDK_INT < 26) return
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("vpn", "VPN", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, Notification.Builder(this, "vpn")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("WL Client работает").build())
    }

    override fun onRevoke() { worker.execute { disconnect("Отключено"); stopSelf() } }

    override fun onDestroy() {
        worker.execute { disconnect(if (status.startsWith("Ошибка")) status else "Отключено") }
        worker.shutdown()
        super.onDestroy()
    }

    override fun startup(): Long = 0
    override fun shutdown(): Long = 0
    override fun onEmitStatus(p0: Long, p1: String?): Long = 0
}
