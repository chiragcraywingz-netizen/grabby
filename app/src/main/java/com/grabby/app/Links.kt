package com.grabby.app

import android.net.Uri

/** Sites with special handling. Every other link still goes to yt-dlp, which knows hundreds more. */
enum class Site(val label: String, val hosts: List<String>, val login: String? = null, val authCookie: String? = null, val photos: Boolean = false) {
    INSTAGRAM("Instagram", listOf("instagram.com", "instagr.am"), "https://www.instagram.com/accounts/login/", "sessionid", true),
    YOUTUBE("YouTube", listOf("youtube.com", "youtu.be")),
    X("X", listOf("x.com", "twitter.com", "t.co"), "https://x.com/i/flow/login", "auth_token", true),
    REDDIT("Reddit", listOf("reddit.com", "redd.it"), "https://www.reddit.com/login/", "reddit_session", true),
    FACEBOOK("Facebook", listOf("facebook.com", "fb.watch", "fb.com"), "https://m.facebook.com/login/", "c_user", true),
    PINTEREST("Pinterest", listOf("pinterest.com", "pin.it", "pinterest.ca", "pinterest.co.uk", "pinterest.fr", "pinterest.de"), "https://www.pinterest.com/login/", "_auth", true),
    TIKTOK("TikTok", listOf("tiktok.com"), "https://www.tiktok.com/login", "sessionid", true),
    VIMEO("Vimeo", listOf("vimeo.com"), "https://vimeo.com/log_in", "vimeo"),
    TUMBLR("Tumblr", listOf("tumblr.com"), photos = true),
    BLUESKY("Bluesky", listOf("bsky.app"), photos = true),
    IMGUR("Imgur", listOf("imgur.com"), photos = true),
    OTHER("Web", emptyList(), photos = true);

    companion object {
        fun of(url: String): Site {
            val host = Uri.parse(url).host?.lowercase() ?: return OTHER
            return entries.firstOrNull { s -> s.hosts.any { host == it || host.endsWith(".$it") } }
                ?: if (host.contains("pinterest.")) PINTEREST else OTHER
        }
        /** What to call the place a link came from: a known name, or the site's own address. */
        fun name(site: Site, url: String) = if (site != OTHER) site.label else Uri.parse(url).host?.removePrefix("www.")?.removePrefix("m.") ?: site.label
        fun named(n: String?) = entries.firstOrNull { it.name == n } ?: OTHER
    }
}

object Links {
    private val withScheme = Regex("https?://[^\\s<>\"']+", RegexOption.IGNORE_CASE)
    private val bare = Regex("^(?:[a-z0-9-]+\\.)+[a-z]{2,}/\\S+$", RegexOption.IGNORE_CASE)
    private val tracking = setOf("si", "igsh", "igshid", "fbclid", "gclid", "feature", "share_id", "rdid", "mibextid", "ref_src", "ref_url", "share_url", "_r", "_t", "img_index", "pp")

    /** All links in a piece of text, cleaned and without repeats. Shared text often has words around the link. */
    fun all(text: String): List<String> {
        val found = withScheme.findAll(text).map { it.value.trimEnd('.', ',', ')', ']', '!', ';') }.toList()
        val links = found.ifEmpty { text.trim().split(Regex("\\s+")).filter { bare.matches(it) }.map { "https://$it" } }
        return links.map(::clean).distinct()
    }

    /** Drops tracking parameters, so the same post is recognised however it was shared. */
    fun clean(url: String): String {
        val u = Uri.parse(url)
        if (u.isOpaque || u.query == null) return url.substringBefore('#')
        val site = Site.of(url)
        val b = u.buildUpon().clearQuery().fragment(null)
        for (k in u.queryParameterNames) {
            if (k in tracking || k.startsWith("utm_") || (site == Site.X && (k == "s" || k == "t"))) continue
            u.getQueryParameters(k).forEach { b.appendQueryParameter(k, it) }
        }
        return b.build().toString()
    }
}
