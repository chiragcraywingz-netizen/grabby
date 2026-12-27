package com.grabby.app

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

object Settings {
    lateinit var prefs: SharedPreferences
        private set

    fun init(c: Context) { prefs = c.getSharedPreferences("settings", Context.MODE_PRIVATE) }

    /** Quality for links sent from the share menu: a height, or 0 for audio only. */
    var quality by int("quality", 1080)
    var audioFormat by str("audio", "mp3")
    var wifiOnly by bool("wifi", false)
    var subtitles by bool("subs", false)
    var autoUpdate by bool("autoUpdate", true)
    var tipSeen by bool("tip", false)
    var askedNotify by bool("askedNotify", false)

    private class Pref<T>(val key: String, val read: () -> T, val write: SharedPreferences.Editor.(T) -> Unit) : ReadWriteProperty<Any?, T> {
        private var loaded = false
        private var state by mutableStateOf<T?>(null)
        @Suppress("UNCHECKED_CAST")
        override fun getValue(thisRef: Any?, property: KProperty<*>): T { if (!loaded) { state = read(); loaded = true }; return state as T }
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) { loaded = true; state = value; prefs.edit().apply { write(value) }.apply() }
    }
    private fun int(k: String, d: Int) = Pref(k, { prefs.getInt(k, d) }) { putInt(k, it) }
    private fun str(k: String, d: String) = Pref(k, { prefs.getString(k, d)!! }) { putString(k, it) }
    private fun bool(k: String, d: Boolean) = Pref(k, { prefs.getBoolean(k, d) }) { putBoolean(k, it) }
}
