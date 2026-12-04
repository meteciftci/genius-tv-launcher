package dev.evim.tv.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.annotation.MainThread

internal class SleepTimer(private val context: Context, private val prefs: LauncherPrefs) {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    @MainThread
    fun restoreOnStart() {
        val end = prefs.sleepTimerEndMillis
        if (end == 0L) return
        if (end <= System.currentTimeMillis()) cancel() else arm(end)
    }

    @MainThread
    fun schedule(minutes: Int) {
        val previous = prefs.sleepTimerEndMillis
        val end = System.currentTimeMillis() + minutes * 60_000L
        if (end == previous) return
        arm(end)
        try {
            prefs.sleepTimerEndMillis = end
        } catch (error: Exception) {
            disarm(end)
            prefs.sleepTimerEndMillis = previous
            throw error
        }
        disarm(previous)
    }

    @MainThread
    fun cancel() {
        val end = prefs.sleepTimerEndMillis
        if (end == 0L) return
        prefs.sleepTimerEndMillis = 0L
        disarm(end)
    }

    /** Alarm değiştirildiyse sırada kalmış eski yayın kutuyu uyutmasın. */
    @MainThread
    fun consume(end: Long): Boolean {
        if (end <= 0L || prefs.sleepTimerEndMillis != end) return false
        prefs.sleepTimerEndMillis = 0L
        return true
    }

    fun sleepNow() {
        // Tek ADB bağlantısında medya duraklatılır, ardından kutu uyutulur.
        LocalAdb(context).shell("input keyevent KEYCODE_MEDIA_PAUSE; input keyevent KEYCODE_SLEEP")
    }

    private fun arm(end: Long) {
        val alarm = PendingIntent.getBroadcast(context, 0, intent(end), FLAGS)
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, alarm)
                return
            }
        } catch (_: SecurityException) {
            // İzin denetimden sonra geri alınmış olabilir.
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, alarm)
    }

    private fun disarm(end: Long) {
        if (end == 0L) return
        val alarm = PendingIntent.getBroadcast(context, 0, intent(end), FLAGS or PendingIntent.FLAG_NO_CREATE)
            ?: return
        alarms.cancel(alarm)
        alarm.cancel()
    }

    private fun intent(end: Long): Intent = Intent(context, SleepTimerReceiver::class.java)
        .setData(Uri.parse("sleep-timer://alarm/$end"))

    private companion object {
        const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT
    }
}

class SleepTimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val end = intent.data?.lastPathSegment?.toLongOrNull() ?: return
        val app = context.applicationContext
        val timer = SleepTimer(app, LauncherPrefs(app))
        val claimed = runCatching { timer.consume(end) }
            .onFailure { Log.w(TAG, "Uyku zamanlayıcısı temizlenemedi", it) }
            .getOrDefault(false)
        if (!claimed) return

        val result = goAsync()
        // ADB kilidi ya da izin beklenirken komut uzayabilir; alıcı sistemin süresini (≈60 sn) aşmadan kapanır,
        // komut arka planda sürmeye devam eder
        val work = Thread({
            try {
                timer.sleepNow()
            } catch (error: Exception) {
                Log.w(TAG, "Kutu uyutulamadı", error)
            }
        }, TAG).apply { start() }
        Thread({
            try {
                work.join(RECEIVER_LIMIT_MS)
            } finally {
                result.finish()
            }
        }, "$TAG-watch").start()
    }

    private companion object {
        const val TAG = "SleepTimer"
        const val RECEIVER_LIMIT_MS = 40_000L
    }
}
