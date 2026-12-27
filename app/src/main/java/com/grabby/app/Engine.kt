package com.grabby.app

import android.annotation.SuppressLint
import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

enum class Kind { VIDEO, AUDIO, PHOTO }

class Quality(val height: Int, val bytes: Long) {
    val label get() = label(height)
    companion object {
        fun label(h: Int) = when { h == 0 -> "Audio"; h >= 4320 -> "8K"; h >= 2160 -> "4K"; h >= 1440 -> "2K"; else -> "${h}p" }
    }
}

/** One thing behind a link. `info` is yt-dlp's data, `direct` a plain file; with neither, `url` is looked up when it is downloaded. */
class Media(
    val kind: Kind, val url: String, val title: String, val author: String, val thumb: String?,
    val seconds: Int = 0, val qualities: List<Quality> = emptyList(), val audioBytes: Long = 0,
    val info: JSONObject? = null, val direct: String? = null, val subtitles: Boolean = false,
)

class Found(val site: Site, val title: String, val items: List<Media>) {
    /** True for playlists, whose items each need their own lookup. */
    val playlist get() = items.size > 1 && items.all { it.info == null && it.direct == null }
}

class Trouble(message: String, val login: Site? = null) : Exception(message)

@SuppressLint("StaticFieldLeak")
object Engine {
    private const val UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Mobile Safari/537.36"
    private lateinit var c: Context
    private val lock = Mutex()
    private var ready = false

    fun init(context: Context) { c = context.applicationContext }

    private val dlPrefs get() = c.getSharedPreferences("youtubedl-android", Context.MODE_PRIVATE)
    val version: String get() = dlPrefs.getString("dlpVersion", null) ?: BuildConfig.YTDLP

    /** Unpacks the engines on first use. Later calls return at once. */
    suspend fun ready() = lock.withLock {
        if (ready) return@withLock
        withContext(Dispatchers.IO) {
            // An app update may carry a newer yt-dlp than the one last downloaded.
            if ((dlPrefs.getString("dlpVersion", null) ?: "") < BuildConfig.YTDLP) {
                File(c.noBackupFilesDir, "youtubedl-android/yt-dlp").deleteRecursively()
                dlPrefs.edit().putString("dlpVersion", BuildConfig.YTDLP).commit()
            }
            YoutubeDL.init(c)
            FFmpeg.init(c)
            if (Settings.prefs.getInt("galleryFor", 0) != BuildConfig.VERSION_CODE || !galleryZip.exists()) {
                c.assets.open("gallerydl.zip").use { i -> galleryZip.outputStream().use { i.copyTo(it) } }
                Settings.prefs.edit().putInt("galleryFor", BuildConfig.VERSION_CODE).apply()
            }
        }
        ready = true
    }

    /** Fetches the latest yt-dlp. Returns true if it changed. */
    suspend fun update(): Boolean {
        ready()
        return withContext(Dispatchers.IO) { YoutubeDL.updateYoutubeDL(c, YoutubeDL.UpdateChannel.STABLE) == YoutubeDL.UpdateStatus.DONE }
    }

    // ---- finding ----

    suspend fun find(link: String): Found = withContext(Dispatchers.IO) {
        ready()
        val url = expand(link)
        val site = Site.of(url)
        var last: Exception? = null
        // Reddit's public page sometimes arrives without its media, then is complete a moment later.
        if (site == Site.REDDIT) for (wait in listOf(0L, 1200L, 2500L)) {
            delay(wait)
            try { reddit(url)?.let { return@withContext it }; last = IOException("no media on the page") } catch (e: IOException) { last = e }
        }
        // Signed-out first. The user's account is only used when the site insists on one.
        for (signedIn in listOf(false, true)) {
            val cookies = if (signedIn) Accounts.file(c, site) ?: break else null
            try {
                if (site == Site.REDDIT && !signedIn) continue
                try { return@withContext ytdlp(url, site, cookies) } catch (e: Exception) { rethrowCancel(e); last = e }
                // Instagram now and then answers a signed-out request with nothing, then is fine a moment later.
                if (site == Site.INSTAGRAM && !signedIn && "empty media response" in last?.message.orEmpty()) {
                    delay(1500)
                    try { return@withContext ytdlp(url, site, null) } catch (e: Exception) { rethrowCancel(e); last = e }
                }
                if (site.photos && (signedIn || site != Site.INSTAGRAM)) {
                    try { return@withContext gallery(url, site, cookies) } catch (e: Exception) { rethrowCancel(e); android.util.Log.w("Grabby", "photos, ${site.label}: ${e.message?.takeLast(500)}", e); if (last?.message?.contains("Unsupported URL") == true || last == null) last = e }
                }
            } finally { cookies?.delete() }
        }
        throw explain(last, site)
    }

    private fun rethrowCancel(e: Exception) { if (e is InterruptedException || e is kotlinx.coroutines.CancellationException || e is YoutubeDL.CanceledException) throw e }

    private suspend fun ytdlp(url: String, site: Site, cookies: File?): Found {
        val r = YoutubeDLRequest(url).addCommands(buildList {
            addAll(listOf("-J", "--flat-playlist", "--no-playlist", "--socket-timeout", "15", "--extractor-retries", "1", "--playlist-end", "200"))
            if (site == Site.INSTAGRAM) add("--ignore-no-formats-error")
            if (cookies != null) addAll(listOf("--cookies", cookies.path))
        })
        val out = runInterruptible { YoutubeDL.execute(r, null, null) }.out
        val o = JSONObject(out.lineSequence().firstOrNull { it.startsWith("{") } ?: throw IOException("Nothing found"))
        return parse(o, url, site).also { f -> if (cookies != null) f.items.forEach { it.info?.put("_signed", true) } }
    }

    private fun parse(o: JSONObject, url: String, site: Site): Found {
        val entries = o.optJSONArray("entries")
        val items = if (entries == null) listOfNotNull(media(o, url, site))
        else entries.objects().mapNotNull { e ->
            // Removed and private videos stay in playlists as empty rows.
            if (e.str("_type").startsWith("url")) if (site == Site.YOUTUBE && (e.str("title").ifEmpty { "[" }).startsWith("[") && e.isNull("duration")) null else Media(Kind.VIDEO, e.str("url"), e.str("title").ifEmpty { "Untitled" }, e.str("uploader").ifEmpty { e.str("channel") }, thumb(e), e.optDouble("duration", 0.0).toInt())
            else media(e, url, site)
        }
        if (items.isEmpty()) throw IOException("Nothing found")
        return Found(site, tidy(o, site), items)
    }

    private fun media(o: JSONObject, url: String, site: Site): Media? {
        val title = tidy(o, site); val by = author(o); val thumb = thumb(o); val secs = o.optDouble("duration", 0.0).let { if (it.isNaN()) 0 else it.toInt() }
        val formats = o.optJSONArray("formats").objects().filter { !(it.str("vcodec") == "none" && it.str("acodec") == "none") && !it.optBoolean("has_drm") }
        if (formats.isEmpty()) {
            // Instagram photo posts come back with sizes of the picture and no formats.
            val pic = if (site == Site.INSTAGRAM) best(o) else null
            return pic?.let { Media(Kind.PHOTO, url, title, by, thumb, direct = it) }
        }
        fun size(f: JSONObject): Long {
            val s = f.optLong("filesize").takeIf { it > 0 } ?: f.optLong("filesize_approx")
            return if (s > 0) s else (f.optDouble("tbr", 0.0).let { if (it.isNaN()) 0.0 else it } * 125 * secs).toLong()
        }
        val sound = formats.filter { it.str("vcodec") == "none" }
        val audioBytes = (sound.filter { it.str("ext") == "m4a" }.ifEmpty { sound }).maxOfOrNull(::size) ?: 0
        val video = formats.filter { it.str("vcodec") != "none" }
        if (!o.has("_type")) o.put("_type", "video")
        if (video.isEmpty()) return Media(Kind.AUDIO, url, title, by, thumb, secs, audioBytes = audioBytes, info = o)
        val sizes = video.groupBy { f -> val w = f.optInt("width"); val h = f.optInt("height"); if (w in 1 until h) w else h }.filterKeys { it > 0 }
        val q = sizes.map { (h, fs) ->
            val want = if (h > 1080) "vp" else "avc"
            val f = fs.filter { it.str("vcodec").startsWith(want) }.ifEmpty { fs }.maxBy(::size)
            val v = size(f)
            Quality(h, if (v == 0L) 0 else v + if (f.str("acodec") == "none") audioBytes else 0)
        }.filter { it.height >= 144 || sizes.size == 1 }.sortedByDescending { it.height }
        return Media(Kind.VIDEO, url, title, by, thumb, secs, q, audioBytes, o, subtitles = (o.optJSONObject("subtitles")?.length() ?: 0) > 0)
    }

    /** The largest picture. Sites list them smallest first and may leave the sizes out, so ties go to the last one. */
    private fun best(o: JSONObject) = o.optJSONArray("thumbnails").objects().asReversed().maxByOrNull { it.optInt("width") * it.optInt("height").toLong() }?.str("url")?.ifEmpty { null } ?: o.str("thumbnail").ifEmpty { null }
    private fun thumb(o: JSONObject): String? = o.str("thumbnail").ifEmpty { o.optJSONArray("thumbnails").objects().lastOrNull { it.optInt("width", 700) in 300..1300 }?.str("url") ?: best(o).orEmpty() }.ifEmpty { null }
    private fun author(o: JSONObject) = o.str("channel").ifEmpty { o.str("uploader") }.ifEmpty { o.str("uploader_id") }.ifEmpty { o.str("artist") }
    private fun tidy(o: JSONObject, site: Site): String {
        val t = o.str("title"); val text = o.str("description").lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        // Instagram titles are only "Video by name"; the caption says more.
        if (site == Site.FACEBOOK) t.replace(Regex("^[^|]*\\b(?:views|reactions)\\b[^|]*\\| ?"), "").ifBlank { null }?.let { return it.take(140) }
        return (if (site == Site.INSTAGRAM && text.isNotEmpty()) text else t.ifEmpty { text }).ifEmpty { site.label }.take(140)
    }

    private val galleryZip get() = File(c.noBackupFilesDir, "gallerydl.zip")

    /** Photo posts, through gallery-dl on the same Python that runs yt-dlp. */
    private suspend fun gallery(url: String, site: Site, cookies: File?): Found {
        val lib = c.applicationInfo.nativeLibraryDir
        val py = File(c.noBackupFilesDir, "youtubedl-android/packages/python/usr")
        val cmd = listOf("$lib/libpython.so", galleryZip.path, "--config-ignore", "-j", "--range", "1-60", "-o", "extractor.timeout=15", "-o", "extractor.retries=1") + (if (cookies != null) listOf("--cookies", cookies.path) else emptyList()) + url
        val err = File.createTempFile("gdl_", ".txt", c.cacheDir)
        try {
            val p = ProcessBuilder(cmd).redirectError(err).apply {
                environment().putAll(mapOf("LD_LIBRARY_PATH" to "$py/lib", "SSL_CERT_FILE" to "$py/etc/tls/cert.pem", "REQUESTS_CA_BUNDLE" to "$py/etc/tls/cert.pem", "PYTHONHOME" to "$py", "HOME" to c.cacheDir.path, "TMPDIR" to c.cacheDir.path))
            }.start()
            val out = try { runInterruptible { p.inputStream.bufferedReader().readText().also { p.waitFor(5, TimeUnit.SECONDS) } } } finally { p.destroy() }
            val rows = runCatching { JSONArray(out.substring(out.indexOf('['))) }.getOrNull() ?: throw IOException(err.readText().ifBlank { "Nothing found" })
            val items = (0 until rows.length()).mapNotNull { rows.optJSONArray(it) }.filter { it.optInt(0) == 3 }.mapNotNull { r ->
                val u = r.optString(1); val k = r.optJSONObject(2) ?: JSONObject()
                if (!u.startsWith("http")) return@mapNotNull null
                val title = listOf("title", "content", "description", "grid_title").firstNotNullOfOrNull { n -> k.str(n).ifBlank { null } } ?: site.label
                val by = (k.optJSONObject("author") ?: k.optJSONObject("user") ?: k.optJSONObject("pinner"))?.let { a -> a.str("nick").ifEmpty { a.str("name") }.ifEmpty { a.str("full_name") }.ifEmpty { a.str("handle") } }.orEmpty()
                val video = k.str("extension") in listOf("mp4", "webm", "mov", "m4v")
                Media(if (video) Kind.VIDEO else Kind.PHOTO, url, title.lineSequence().first().take(140), by, if (video) null else u, direct = u)
            }
            if (items.isEmpty()) throw IOException(rows.optJSONArray(0)?.optJSONObject(1)?.str("message")?.ifEmpty { null } ?: err.readText().ifBlank { "Nothing found" })
            return Found(site, items[0].title, items)
        } finally { err.delete() }
    }

    /** Reddit turns signed-out apps away from its API, but posts have a public embed page that names the media. */
    private suspend fun reddit(url: String): Found? {
        Regex("//v\\.redd\\.it/([a-z0-9]+)").find(url)?.let { return redditVideo(it.groupValues[1], "Reddit", "", url) }
        if (url.contains("//i.redd.it/")) return Found(Site.REDDIT, "Reddit", listOf(Media(Kind.PHOTO, url, "Reddit", "", url, direct = url)))
        val full = Regex("/(?:r|user|u)/[^/]+/comments/[a-z0-9]+(?:/[^/?#]*)?")
        val path = full.find(url)?.value ?: run {
            // Short links name only the post. The embed page for any community gives the full address.
            val id = Regex("/(?:gallery|comments)/([a-z0-9]+)").find(url)?.groupValues?.get(1) ?: return null
            Regex("https://www\\.reddit\\.com(/(?:r|user|u)/[^/\"]+/comments/$id/[^/?#\"]*)").find(text("https://embed.reddit.com/r/all/comments/$id/"))?.groupValues?.get(1) ?: return null
        }
        val page = text("https://embed.reddit.com$path/")
        val about = runCatching { JSONObject(text("https://www.reddit.com/oembed?url=" + java.net.URLEncoder.encode("https://www.reddit.com$path/", "UTF-8"))) }.getOrNull()
        val title = about?.str("title")?.ifEmpty { null } ?: "Reddit"; val by = about?.str("author_name").orEmpty()
        Regex("v\\.redd\\.it/([a-z0-9]+)").find(page)?.let { return redditVideo(it.groupValues[1], title, by, url) }
        val pics = (Regex("//preview\\.redd\\.it/(?:[^\"?\\s]*-v0-)?([a-z0-9]+\\.(?:png|jpe?g|gif|webp))").findAll(page) + Regex("//i\\.redd\\.it/([a-z0-9]+\\.(?:png|jpe?g|gif|webp))").findAll(page))
            .map { "https://i.redd.it/" + it.groupValues[1] }.distinct().toList()
        if (pics.isNotEmpty()) return Found(Site.REDDIT, title, pics.map { Media(Kind.PHOTO, url, title, by, it, direct = it) })
        return null
    }

    private suspend fun redditVideo(id: String, title: String, by: String, url: String): Found {
        val f = ytdlp("https://v.redd.it/$id/DASHPlaylist.mpd", Site.OTHER, null).items[0]
        f.info?.put("title", title)
        return Found(Site.REDDIT, title, listOf(Media(f.kind, url, title, by, f.thumb, f.seconds, f.qualities, f.audioBytes, f.info)))
    }

    /** Follows short links such as pin.it, redd.it, t.co and Reddit's /s/ links. */
    private suspend fun expand(url: String): String {
        val short = Regex("//(pin\\.it|redd\\.it|t\\.co|fb\\.watch|(?:www\\.|old\\.)?reddit\\.com/(?:r|u|user)/[^/]+/s)/").containsMatchIn(url)
        if (!short) return url
        var u = url
        repeat(5) {
            val next = runCatching { runInterruptible {
                val h = open(u); h.instanceFollowRedirects = false; h.requestMethod = "GET"
                try { if (h.responseCode in 300..399) h.getHeaderField("Location") else null } finally { h.disconnect() }
            } }.getOrNull() ?: return Links.clean(u)
            u = URL(URL(u), next).toString()
        }
        return Links.clean(u)
    }

    private fun open(u: String) = (URL(u).openConnection() as HttpURLConnection).apply { connectTimeout = 15000; readTimeout = 20000; setRequestProperty("User-Agent", UA) }
    private suspend fun text(u: String): String = runInterruptible {
        val h = open(u)
        try { if (h.responseCode != 200) throw IOException("HTTP ${h.responseCode}"); h.inputStream.bufferedReader().readText() } finally { h.disconnect() }
    }

    // ---- downloading ----

    class Progress(val fraction: Float, val speed: Long, val done: Long)

    /** Downloads one item into `dir`, picking up a partial file if one is there, and returns the finished file. */
    suspend fun fetch(m: Media, dir: File, id: String, height: Int, audio: Boolean, subs: Boolean, site: Site, onProgress: (Progress) -> Unit): File = withContext(Dispatchers.IO) {
        ready(); dir.mkdirs()
        if (m.direct != null) return@withContext direct(m.direct, dir, site, onProgress)
        val info = File(dir, "info.json")
        info.writeText((m.info ?: throw IOException("Nothing found")).toString())
        val cookies = Accounts.file(c, site)
        val soundOnly = audio || m.kind == Kind.AUDIO
        val cmd = buildList {
            addAll(listOf("--load-info-json", info.path, "-o", "${dir.path}/media.%(ext)s", "--no-mtime", "--newline", "-N", "4", "--retries", "5", "--socket-timeout", "20", "--no-playlist"))
            addAll(listOf("--progress-template", "download:~%(info.vcodec)s|%(info.acodec)s|%(progress.downloaded_bytes)s|%(progress.total_bytes)s|%(progress.total_bytes_estimate)s|%(progress.speed)s|%(progress.fragment_index)s|%(progress.fragment_count)s"))
            if (soundOnly) {
                addAll(listOf("-f", "ba/b", "-S", "acodec:aac", "-x", "--audio-format", Settings.audioFormat, "--audio-quality", "0", "--embed-metadata", "--embed-thumbnail", "--convert-thumbnails", "jpg"))
            } else {
                // H.264 up to 1080p plays everywhere and in WhatsApp. Above that sites only offer VP9 or AV1.
                addAll(listOf("-f", "bv*+ba/b", "-S", "res:$height,hdr:sdr,vcodec:${if (height > 1080) "vp9" else "h264"},acodec:aac", "--merge-output-format", "mp4", "--remux-video", "mp4"))
                if (subs) addAll(listOf("--write-subs", "--write-auto-subs", "--sub-langs", "en,hi", "--embed-subs", "--ignore-errors"))
            }
            if (cookies != null && m.info.optBoolean("_signed")) addAll(listOf("--cookies", cookies.path))
        }
        try {
            runInterruptible {
                YoutubeDL.execute(YoutubeDLRequest(emptyList<String>()).addCommands(cmd), id, false) { _, _, line -> progress(line, soundOnly)?.let(onProgress) }
            }
        } finally { cookies?.delete() }
        dir.listFiles().orEmpty().filter { it.name.startsWith("media.") && it.extension in listOf("mp4", "mp3", "m4a", "webm", "mkv", "mov", "opus", "ogg", "flac", "wav") && !it.name.matches(Regex(".*\\.f[\\w-]+\\.\\w+")) }.maxByOrNull { it.length() }
            ?: throw IOException("The file could not be put together")
    }

    private fun progress(line: String, soundOnly: Boolean): Progress? {
        if (!line.startsWith("~")) return null
        val p = line.drop(1).trim().split('|'); if (p.size < 8) return null
        val got = p[2].toDoubleOrNull() ?: return null
        val all = p[3].toDoubleOrNull() ?: p[4].toDoubleOrNull()
        val part = when { all != null && all > 0 -> got / all; p[7].toDoubleOrNull() != null -> (p[6].toDoubleOrNull() ?: 0.0) / p[7].toDouble(); else -> 0.0 }.coerceIn(0.0, 1.0).toFloat()
        val f = when { soundOnly -> part * .92f; p[0] == "none" -> .9f + part * .07f; p[1] == "none" -> part * .9f; else -> part * .97f }
        return Progress(f, p[5].toDoubleOrNull()?.toLong() ?: 0, got.toLong())
    }

    private suspend fun direct(u: String, dir: File, site: Site, onProgress: (Progress) -> Unit): File = runInterruptible {
        val h = open(u)
        h.setRequestProperty("Accept", "image/*,video/*,*/*;q=0.5")
        if (site != Site.OTHER && site != Site.REDDIT) h.setRequestProperty("Referer", "https://www.${site.hosts[0]}/")
        try {
            if (h.responseCode != 200) throw IOException("HTTP ${h.responseCode}")
            val type = h.contentType.orEmpty().substringBefore(';')
            val ext = when (type) { "image/jpeg", "image/jpg" -> "jpg"; "image/png" -> "png"; "image/webp" -> "webp"; "image/gif" -> "gif"; "image/heic" -> "heic"; "image/avif" -> "avif"; "video/mp4" -> "mp4"; "video/webm" -> "webm"; "video/quicktime" -> "mov"
                else -> if (type.startsWith("text/")) throw IOException("The site sent a page instead of a file") else URL(u).path.substringAfterLast('.', "jpg").take(4) }
            val total = h.contentLengthLong; val f = File(dir, "media.$ext"); var got = 0L; val from = System.nanoTime(); var shown = 0L
            h.inputStream.use { i -> f.outputStream().use { o ->
                val b = ByteArray(1 shl 16)
                while (true) {
                    if (Thread.interrupted()) throw InterruptedException()
                    val n = i.read(b); if (n < 0) break
                    o.write(b, 0, n); got += n
                    val now = System.nanoTime()
                    if (now - shown > 100_000_000) { shown = now; onProgress(Progress(if (total > 0) got.toFloat() / total * .97f else 0f, got * 1_000_000_000 / (now - from + 1), got)) }
                }
            } }
            if (total > 0 && got < total) throw IOException("The connection dropped")
            f
        } finally { h.disconnect() }
    }

    fun stop(id: String) { runCatching { YoutubeDL.destroyProcessById(id) } }

    /** Turns an engine's error text into a sentence a person can act on. */
    fun explain(e: Throwable?, site: Site): Trouble {
        if (e is Trouble) return e
        val m = e?.message.orEmpty(); val l = m.lowercase()
        fun has(vararg s: String) = s.any { it in l }
        android.util.Log.w("Grabby", "${site.label}: ${m.takeLast(600)}")
        return when {
            has("unable to resolve host", "failed to resolve", "network is unreachable", "no address associated", "connection refused") && !Net.online() -> Trouble("No internet connection.")
            has("timed out", "timeout", "failed to resolve", "unable to resolve host", "connection reset") -> Trouble(if (site == Site.TIKTOK) "TikTok can't be reached from this network. It is blocked in some countries." else "${site.label} didn't answer. Try again.")
            site == Site.REDDIT && has("no media on the page") -> Trouble("Reddit didn't show a photo or video here. Try again, or sign in if the post is restricted.", site.takeIf { !Accounts.signedIn(it) })
            // YouTube says "sign in" here, but it means this connection has asked too often. It lifts by itself.
            site == Site.YOUTUBE && has("not a bot", "too many requests") -> Trouble("YouTube is limiting this internet connection for now. Try again in a few hours.")
            has("no space left") -> Trouble("Your phone is out of storage.")
            has("drm") -> Trouble("This video is copy-protected and can't be saved.")
            has("not available in your country", "geo restrict", "geo-restrict") -> Trouble("This isn't available in your country.")
            has("video unavailable", "has been removed", "404", "not found", "no longer available", "does not exist", "'unavailable'") && !has("login", "log in") -> Trouble("This post is gone or the link is wrong.")
            has("login", "log in", "logged-in", "sign in", "cookies", "401", "authentication", "private", "empty media response", "blocked", "rate-limit", "restricted", "unreachable") || (site == Site.REDDIT) ->
                if (site.login == null) Trouble("${site.label} wants a sign-in for this one, so it can't be saved.")
                else if (Accounts.signedIn(site)) Trouble("Your ${site.label} account can't open this post.")
                else Trouble("${site.label} wants you to sign in for this one.", site)
            has("unsupported url", "no suitable extractor") -> Trouble("There's nothing to save at this link.")
            has("nothing found", "no video", "no media", "no results") -> Trouble("No photo or video found here.")
            else -> Trouble("${if (site == Site.OTHER) "This site" else site.label} didn't work this time. Update the engine in Settings and try again.")
        }
    }
}

fun JSONObject.str(k: String): String = if (isNull(k)) "" else optString(k)
fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
