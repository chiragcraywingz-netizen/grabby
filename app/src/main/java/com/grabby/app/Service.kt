package com.grabby.app

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.PowerManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keeps downloads going when the app is in the background. */
class DownloadService : Service() {
    private val scope = MainScope()
    private var ticker: Job? = null
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(i: Intent?) = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        startForeground(Notify.ONGOING, Notify.ongoing(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (i?.action == "pause") Downloads.pauseAll("")
        if (wake == null) wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "grabby:save").apply { setReferenceCounted(false) }
        Downloads.onChange = ::refresh
        Downloads.pump()
        if (ticker == null) ticker = scope.launch { while (true) { delay(700); show() } }
        return START_NOT_STICKY
    }

    private fun refresh() {
        if (!Downloads.busy) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return }
        if (Downloads.waitingForWifi) wake?.let { if (it.isHeld) it.release() } else wake?.acquire(6 * 60 * 60 * 1000L)
        show()
    }
    private fun show() { if (Downloads.busy) getSystemService(NotificationManager::class.java).notify(Notify.ONGOING, Notify.ongoing(this)) }

    // Android 15 limits this kind of work to six hours a day.
    override fun onTimeout(startId: Int, type: Int) { Downloads.pauseAll("interrupted"); stopSelf() }

    override fun onDestroy() { Downloads.onChange = null; scope.cancel(); wake?.let { if (it.isHeld) it.release() }; super.onDestroy() }

    companion object {
        fun start(c: Context) { runCatching { ContextCompat.startForegroundService(c, Intent(c, DownloadService::class.java)) } }
    }
}

object Notify {
    const val ONGOING = 1; const val UPDATE = 2
    private const val WORK = "work"; private const val RESULT = "result"; private const val APP = "app"

    fun init(c: Context) = c.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
        NotificationChannel(WORK, "Downloads in progress", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        NotificationChannel(RESULT, "Finished downloads", NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null) },
        NotificationChannel(APP, "App updates", NotificationManager.IMPORTANCE_DEFAULT)))

    private fun base(c: Context, ch: String) = NotificationCompat.Builder(c, ch).setSmallIcon(R.drawable.ic_note).setColor(0xFF000000.toInt()).setContentIntent(home(c))
    private fun home(c: Context) = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    private fun post(c: Context, id: Int, n: Notification) { runCatching { c.getSystemService(NotificationManager::class.java).notify(id, n) } }

    fun ongoing(c: Context): Notification {
        val open = Downloads.list.filter { it.state.open }; val one = open.lastOrNull { it.state.busy } ?: open.lastOrNull()
        val b = base(c, WORK).setOngoing(true).setOnlyAlertOnce(true).setSilent(true).setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (Downloads.waitingForWifi) return b.setContentTitle("Waiting for Wi-Fi").setContentText("${open.size} in line").build()
        val p = if (open.isEmpty()) 0f else open.sumOf { it.progress.toDouble() }.toFloat() / open.size
        b.setContentTitle(if (open.size > 1) "Saving ${open.size}" else one?.title?.ifEmpty { null } ?: "Getting your link")
        if (p > 0) b.setContentText("${(p * 100).toInt()}%" + open.sumOf { it.speed }.let { if (it > 0) "  ·  ${size(it)}/s" else "" })
        return b.setProgress(100, (p * 100).toInt(), p <= 0f)
            .addAction(0, "Pause", PendingIntent.getForegroundService(c, 1, Intent(c, DownloadService::class.java).setAction("pause"), PendingIntent.FLAG_IMMUTABLE)).build()
    }

    fun done(c: Context, s: Save) {
        val pic = s.thumb?.takeIf { it.startsWith("/") }?.let(BitmapFactory::decodeFile)
        val open = PendingIntent.getActivity(c, s.id.hashCode(), Gallery.view(c, s), PendingIntent.FLAG_IMMUTABLE)
        post(c, s.id.hashCode(), base(c, RESULT).setAutoCancel(true).setContentIntent(open).setLargeIcon(pic).setContentTitle(if (s.kind == Kind.AUDIO) "Saved to your music" else "Saved to your gallery").setContentText(s.title).build())
    }
    fun failed(c: Context, s: Save) = post(c, s.id.hashCode(), base(c, RESULT).setAutoCancel(true).setContentTitle(if (s.isPlaylist) s.title else "Couldn't save this one").setContentText(s.error).setStyle(NotificationCompat.BigTextStyle().bigText(s.error)).build())
    fun update(c: Context, title: String, text: String, tap: PendingIntent? = null) = post(c, UPDATE, base(c, APP).setAutoCancel(true).setContentTitle(title).setContentText(text).setContentIntent(tap ?: home(c)).build())
    fun clearUpdate(c: Context) = c.getSystemService(NotificationManager::class.java).cancel(UPDATE)
}

/** Android's share menu lands here. It queues the link and closes, leaving the other app on screen. */
class ShareActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val text = listOfNotNull(intent.getStringExtra(Intent.EXTRA_TEXT), intent.getStringExtra(Intent.EXTRA_SUBJECT)).joinToString(" ")
        val links = Links.all(text)
        val fresh = links.filter { Downloads.active(it) == null && Downloads.saved(it) == null }
        fresh.forEach { Downloads.add(it) }
        val say = when { links.isEmpty() -> "No link in there"; fresh.isEmpty() -> if (Downloads.active(links[0]) != null) "Already on its way" else "Already in your gallery"
            Settings.wifiOnly && Net.metered() -> "Will save on Wi-Fi"; Settings.quality == 0 -> "Saving to your music"; else -> "Saving to your gallery" }
        Toast.makeText(applicationContext, say, Toast.LENGTH_SHORT).show()
        finish()
    }
}

fun size(b: Long): String = when { b <= 0 -> ""; b < 1_000_000 -> "${b / 1000} KB"; b < 100_000_000 -> "%.1f MB".format(b / 1e6); b < 1_000_000_000 -> "${b / 1_000_000} MB"; else -> "%.2f GB".format(b / 1e9) }
