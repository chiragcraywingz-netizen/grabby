package com.grabby.app

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.request.crossfade
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        Settings.init(this); Net.init(this); Engine.init(this); Notify.init(this); Downloads.init(this)
        scope.launch(Dispatchers.IO) {
            cacheDir.listFiles().orEmpty().filter { it.name.startsWith("cks_") || it.name.startsWith("gdl_") }.forEach { it.delete() }
            Updater.schedule(this@App)
            // Lets Android rank Grabby among the direct targets of the share menu.
            runCatching {
                ShortcutManagerCompat.pushDynamicShortcut(this@App, ShortcutInfoCompat.Builder(this@App, "save").setShortLabel("Grabby").setLongLabel("Save to gallery")
                    .setIcon(IconCompat.createWithResource(this@App, R.mipmap.ic_launcher)).setCategories(setOf("com.grabby.app.SAVE")).setLongLived(true)
                    .setIntent(android.content.Intent(this@App, MainActivity::class.java).setAction(android.content.Intent.ACTION_MAIN)).build())
            }
            // Unpack early, so the first download doesn't wait for it.
            runCatching { Engine.ready() }
        }
    }

    override fun newImageLoader(context: Context) = ImageLoader.Builder(context).crossfade(220).build()

    companion object { val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default) }
}

object Net {
    private lateinit var cm: ConnectivityManager
    fun init(c: Context) {
        cm = c.getSystemService(ConnectivityManager::class.java)
        val main = Handler(Looper.getMainLooper())
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: Network, cap: NetworkCapabilities) { if (Settings.wifiOnly) main.post { if (Downloads.busy) Downloads.pump() } }
        })
    }
    fun metered() = cm.isActiveNetworkMetered
    fun online() = cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
}
