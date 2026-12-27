package com.grabby.app

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(b: Bundle?) {
        installSplashScreen()
        super.onCreate(b)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        // Ask for the screen's fastest refresh rate; some phones hold unknown apps at 60.
        @Suppress("DEPRECATION") val d = if (Build.VERSION.SDK_INT >= 30) display else windowManager.defaultDisplay
        d?.supportedModes?.filter { it.physicalWidth == d.mode.physicalWidth }?.maxByOrNull { it.refreshRate }?.let { m -> window.attributes = window.attributes.apply { preferredDisplayModeId = m.modeId } }
        setContent { Root(::notifications) }
        if (Updater.configured) lifecycleScope.launch { Updater.checkNow(quiet = true) }
    }

    /** Asked once, with the first download, when the reason is plain. */
    private fun notifications() {
        if (Build.VERSION.SDK_INT < 33 || Settings.askedNotify) return
        Settings.askedNotify = true; askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); intent = i }
    override fun onResume() { super.onResume(); visible = true; Downloads.resumeInterrupted() }
    override fun onPause() { visible = false; super.onPause() }

    companion object { var visible = false; private set }
}
