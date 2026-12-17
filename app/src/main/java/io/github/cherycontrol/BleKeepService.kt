package io.github.cherycontrol

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/** 保持蓝牙钥匙连接不被手表系统冻结/回收的前台服务。 */
class BleKeepService : Service() {
    private var wake: PowerManager.WakeLock? = null
    override fun onCreate() {
        super.onCreate()
        try {
            val pm = getSystemService(PowerManager::class.java)
            wake = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cherywatch:ble")?.apply { setReferenceCounted(false); acquire(20 * 60 * 1000L) }
        } catch (_: Exception) {}
        val ch = "ble_keep"
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm != null && nm.getNotificationChannel(ch) == null) {
                nm.createNotificationChannel(NotificationChannel(ch, "蓝牙钥匙连接", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
            }
            val n = NotificationCompat.Builder(this, ch)
                .setSmallIcon(R.drawable.watch_icon)
                .setContentTitle("智联车控 · 蓝牙钥匙")
                .setContentText("正在保持车辆蓝牙连接")
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
            startForeground(1001, n)
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() { try { wake?.takeIf { it.isHeld }?.release() } catch (_: Exception) {}; wake = null; super.onDestroy() }
    companion object {
        fun start(ctx: Context) { try { ContextCompat.startForegroundService(ctx, Intent(ctx, BleKeepService::class.java)) } catch (_: Exception) {} }
        fun stop(ctx: Context) { try { ctx.stopService(Intent(ctx, BleKeepService::class.java)) } catch (_: Exception) {} }
    }
}
