package com.grabby.app

import android.content.Context
import android.webkit.CookieManager
import java.io.File

/** The user's own sign-ins, made in the in-app browser. Cookies stay on this phone and only go to their own site. */
object Accounts {
    private fun cookies(site: Site): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val login = site.login ?: return out
        for (u in listOf(login) + site.hosts.map { "https://www.$it/" }) {
            CookieManager.getInstance().getCookie(u)?.split("; ")?.forEach {
                val k = it.substringBefore('='); if (k.isNotEmpty() && it.contains('=')) out[k] = it.substringAfter('=')
            }
        }
        return out
    }

    fun signedIn(site: Site): Boolean {
        val v = site.authCookie?.let { cookies(site)[it] } ?: return false
        return v.isNotEmpty() && !(site == Site.PINTEREST && v != "1")
    }

    fun signOut(site: Site) {
        val m = CookieManager.getInstance()
        for (h in site.hosts) for (k in cookies(site).keys) for (d in listOf("", "; Domain=.$h", "; Domain=www.$h"))
            m.setCookie("https://www.$h/", "$k=; Max-Age=0; Path=/$d")
        m.flush()
    }

    /** Writes this site's cookies in the format both engines read. The caller deletes the file. */
    fun file(c: Context, site: Site): File? {
        if (!signedIn(site)) return null
        val f = File.createTempFile("cks_", ".txt", c.cacheDir)
        f.writeText(buildString {
            append("# Netscape HTTP Cookie File\n")
            cookies(site).forEach { (k, v) -> append(".${site.hosts[0]}\tTRUE\t/\tTRUE\t2147483647\t$k\t$v\n") }
        })
        return f
    }
}
