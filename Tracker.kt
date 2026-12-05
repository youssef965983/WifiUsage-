package com.example.wifiusage

import android.app.AppOpsManager
import android.app.PendingIntent
import android.app.usage.NetworkStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Process
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Tracker {
    private const val UNKNOWN = "شبكة غير معروفة"

    fun day(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun hasUsageAccess(c: Context): Boolean {
        val ops = c.getSystemService(AppOpsManager::class.java)
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** إجمالي ما استهلكه الهاتف على الواي فاي (كل الشبكات) منذ بداية السجل */
    private fun wifiTotal(c: Context): Long? = try {
        val nsm = c.getSystemService(NetworkStatsManager::class.java)
        @Suppress("DEPRECATION")
        val b = nsm.querySummaryForDevice(ConnectivityManager.TYPE_WIFI, null, 0L, System.currentTimeMillis() + 60_000)
        b.rxBytes + b.txBytes
    } catch (e: Exception) { null }

    @Suppress("DEPRECATION")
    private fun currentSsid(c: Context): String? {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return null
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return null
        val wm = c.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val s = wm.connectionInfo?.ssid?.trim('"')
        return if (s.isNullOrBlank() || s == "<unknown ssid>") UNKNOWN else s
    }

    /** يحسب الفرق منذ آخر قراءة وينسبه للشبكة التي كان متصلًا بها */
    @Synchronized
    fun sample(c: Context) {
        if (!hasUsageAccess(c)) return
        val total = wifiTotal(c) ?: return
        val p = c.getSharedPreferences("t", Context.MODE_PRIVATE)
        val last = p.getLong("total", -1L)
        val lastSsid = p.getString("ssid", null)
        val delta = total - last
        if (last >= 0 && delta > 0 && lastSsid != null) Db.get(c).add(day(), lastSsid, delta)
        p.edit().putLong("total", total).putString("ssid", currentSsid(c)).apply()
    }

    /** يوقظ التطبيق عند اتصال أو انقطاع أي شبكة واي فاي */
    fun register(c: Context) {
        try {
            val cm = c.getSystemService(ConnectivityManager::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(c, 1, Intent(c, NetReceiver::class.java), flags)
            val req = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
            cm.registerNetworkCallback(req, pi)
        } catch (e: Exception) { }
    }
}

class NetReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = Tracker.sample(c)
}

class SampleWorker(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result {
        Tracker.register(applicationContext)
        Tracker.sample(applicationContext)
        return Result.success()
    }
}
