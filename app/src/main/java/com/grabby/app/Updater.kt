package com.grabby.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.pm.PackageInfoCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/** Finds new versions of the app on GitHub Releases, checks they were signed with the same key, and installs them. */
object Updater {
    class Release(val name: String, val apk: String, val bytes: Long, val notes: String)

    sealed interface Status { data object Idle : Status; data object Checking : Status; data object Latest : Status; class Ready(val r: Release) : Status; class Getting(val part: Float) : Status; data object Installing : Status; class Failed(val why: String) : Status }
    var status by mutableStateOf<Status>(Status.Idle)

    val configured get() = BuildConfig.UPDATE_REPO.isNotEmpty() || BuildConfig.UPDATE_FEED.isNotEmpty()
    private val feed get() = BuildConfig.UPDATE_FEED.ifEmpty { "https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest" }

    fun canInstall(c: Context) = c.packageManager.canRequestPackageInstalls()

    fun schedule(c: Context) {
        val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        WorkManager.getInstance(c).enqueueUniquePeriodicWork("updates", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<UpdateWorker>(6, TimeUnit.HOURS).setConstraints(net).setInitialDelay(20, TimeUnit.MINUTES).build())
    }

    private fun open(u: String) = (URL(u).openConnection() as HttpURLConnection).apply { connectTimeout = 15000; readTimeout = 30000; setRequestProperty("User-Agent", "Grabby"); setRequestProperty("Accept", "application/vnd.github+json, */*") }

    suspend fun check(): Release? = withContext(Dispatchers.IO) {
        if (!configured) return@withContext null
        val h = open(feed)
        val o = try { if (h.responseCode != 200) throw IOException("HTTP ${h.responseCode}"); JSONObject(h.inputStream.bufferedReader().readText()) } finally { h.disconnect() }
        val name = o.str("tag_name").removePrefix("v")
        if (!newer(name, BuildConfig.VERSION_NAME)) return@withContext null
        val apks = o.optJSONArray("assets").objects().filter { it.str("name").endsWith(".apk") }
        val a = Build.SUPPORTED_ABIS.firstNotNullOfOrNull { abi -> apks.firstOrNull { abi in it.str("name") } } ?: return@withContext null
        Release(name, a.str("browser_download_url"), a.optLong("size"), o.str("body"))
    }

    fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }; val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) { val d = (x.getOrElse(i) { 0 }) - (y.getOrElse(i) { 0 }); if (d != 0) return d > 0 }
        return false
    }

    suspend fun install(c: Context, r: Release) {
        val f = withContext(Dispatchers.IO) {
            val f = File(c.cacheDir, "update.apk"); val h = open(r.apk)
            try {
                if (h.responseCode != 200) throw IOException("HTTP ${h.responseCode}")
                val all = h.contentLengthLong.takeIf { it > 0 } ?: r.bytes; var got = 0L
                h.inputStream.use { i -> f.outputStream().use { o -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); got += n; if (all > 0) status = Status.Getting(got.toFloat() / all) } } }
            } finally { h.disconnect() }
            verify(c, f); f
        }
        status = Status.Installing
        withContext(Dispatchers.IO) {
            val pi = c.packageManager.packageInstaller
            val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(c.packageName); setSize(f.length())
                // From Android 12 an app may replace itself without asking each time.
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            pi.openSession(pi.createSession(p)).use { s ->
                s.openWrite("app", 0, f.length()).use { o -> f.inputStream().use { it.copyTo(o, 1 shl 18) }; s.fsync(o) }
                f.delete()
                s.commit(PendingIntent.getBroadcast(c, 3, Intent(c, InstallReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender)
            }
        }
    }

    /** Refuses a file that isn't a newer Grabby signed with the key this copy was signed with. Android checks again on install. */
    private fun verify(c: Context, f: File) {
        val pm = c.packageManager; val flag = PackageManager.GET_SIGNING_CERTIFICATES
        val new = pm.getPackageArchiveInfo(f.path, flag); val old = pm.getPackageInfo(c.packageName, flag)
        val ok = new != null && new.packageName == c.packageName && PackageInfoCompat.getLongVersionCode(new) > PackageInfoCompat.getLongVersionCode(old) &&
            new.signingInfo?.apkContentsSigners?.toSet() == old.signingInfo?.apkContentsSigners?.toSet()
        if (!ok) { f.delete(); throw IOException("The update file failed its safety check, so it wasn't installed.") }
    }

    suspend fun checkNow(quiet: Boolean = false) {
        if (status is Status.Getting || status == Status.Installing) return
        if (!quiet) status = Status.Checking
        status = try { check()?.let { Status.Ready(it) } ?: if (quiet) Status.Idle else Status.Latest } catch (e: Exception) { if (quiet) Status.Idle else Status.Failed("Couldn't check. Try again later.") }
    }
    suspend fun installNow(c: Context, r: Release) = try { install(c, r) } catch (e: Exception) { status = Status.Failed(e.message?.takeIf { it.startsWith("The update") } ?: "The update didn't download. Try again.") }
}

class UpdateWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        runCatching { if (!withContext(Dispatchers.Main) { Downloads.busy }) Engine.update() }
        val r = runCatching { Updater.check() }.getOrNull() ?: return Result.success()
        val c = applicationContext
        val quiet = Settings.autoUpdate && Updater.canInstall(c) && !withContext(Dispatchers.Main) { Downloads.busy }
        if (!quiet) { Notify.update(c, "Grabby ${r.name} is out", "Tap to update."); return Result.success() }
        Notify.update(c, "Updating to Grabby ${r.name}", "This takes a few seconds.")
        runCatching { Updater.install(c, r) }.onFailure { Notify.update(c, "Grabby ${r.name} is out", "Tap to update.") }
        return Result.success()
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return
                Notify.update(c, "Update ready", "Tap to install the new version.", PendingIntent.getActivity(c, 4, ask, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                if (MainActivity.visible) runCatching { c.startActivity(ask) }
                Updater.status = Updater.Status.Idle
            }
            PackageInstaller.STATUS_SUCCESS -> {}
            else -> { Notify.clearUpdate(c); Updater.status = Updater.Status.Failed("The update wasn't installed.") }
        }
    }
}

class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { if (i.action == Intent.ACTION_MY_PACKAGE_REPLACED) Notify.update(c, "Grabby is up to date", "You now have version ${BuildConfig.VERSION_NAME}.") }
}
