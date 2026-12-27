package com.grabby.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class State { QUEUED, FINDING, RUNNING, SAVING, DONE, FAILED, PAUSED;
    val busy get() = this == FINDING || this == RUNNING || this == SAVING
    val open get() = busy || this == QUEUED }

/** One row in the list. Screen-facing fields are Compose state, so only what changed is redrawn. */
class Save(val id: String, val url: String, val created: Long) {
    var site by mutableStateOf(Site.of(url))
    var title by mutableStateOf("")
    var author by mutableStateOf("")
    var thumb by mutableStateOf<String?>(null)
    var state by mutableStateOf(State.QUEUED)
    var error by mutableStateOf("")
    var needsLogin by mutableStateOf(false)
    var isPlaylist = false
    var kind by mutableStateOf(Kind.VIDEO)
    var height by mutableStateOf(1080)
    var progress by mutableFloatStateOf(0f)
    var speed by mutableLongStateOf(0L)
    var bytes by mutableLongStateOf(0L)
    var uris by mutableStateOf<List<Uri>>(emptyList())
    var subs = false
    /** Which items of a post with several photos or videos to save; empty means all. */
    var picks: List<Int> = emptyList()
    var found: Found? = null
}

/** The queue and the history. Lists are only touched on the main thread. */
object Downloads {
    private const val AT_ONCE = 3
    private lateinit var c: Context
    private lateinit var db: Db
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val running = HashMap<String, Job>()
    val list = mutableStateListOf<Save>()
    val busy get() = list.any { it.state.open }
    /** Called whenever work starts, moves or ends, so the service can keep its notification right. */
    var onChange: (() -> Unit)? = null

    fun init(context: Context) {
        c = context.applicationContext; db = Db(c)
        list.addAll(db.load())
        list.filter { it.state.open }.forEach { it.state = State.PAUSED }
    }

    private fun dir(id: String) = File(c.filesDir, "jobs/$id")
    private fun thumbFile(id: String) = File(c.filesDir, "thumbs/$id.jpg").also { it.parentFile!!.mkdirs() }

    /** The finished save of this link, if its file is still in the gallery. */
    fun saved(url: String): Save? = list.firstOrNull { it.url == url && it.state == State.DONE && it.uris.isNotEmpty() && Gallery.exists(c, it.uris[0]) }
    fun active(url: String): Save? = list.firstOrNull { it.url == url && it.state.open }

    fun add(url: String, height: Int = Settings.quality, subs: Boolean = Settings.subtitles, media: Media? = null, found: Found? = null, picks: List<Int> = emptyList()): Save {
        // A new try at a link takes the place of one that failed.
        list.filter { it.url == url && it.state == State.FAILED }.forEach { remove(it) }
        val s = Save(UUID.randomUUID().toString().take(12), url, System.currentTimeMillis())
        s.height = height; s.subs = subs; s.picks = picks; s.found = found
        found?.let { s.site = it.site }
        media?.let { s.title = it.title; s.author = it.author; s.thumb = it.thumb; s.kind = if (height == 0) Kind.AUDIO else it.kind }
        list.add(0, s); db.put(s); start()
        return s
    }

    fun resume(s: Save) { if (s.state.open || s.state == State.DONE) return; s.error = ""; s.needsLogin = false; s.state = State.QUEUED; db.put(s); start() }
    /** Picks interrupted work back up when the app is opened. */
    fun resumeInterrupted() = list.filter { it.state == State.PAUSED && it.error == "interrupted" }.forEach(::resume)
    fun retryAfterLogin(site: Site) = list.filter { it.needsLogin && it.site == site }.forEach(::resume)

    fun pause(s: Save, why: String = "") { s.state = State.PAUSED; s.speed = 0; s.error = why; halt(s); db.put(s); changed() }
    fun pauseAll(why: String) = list.filter { it.state.open }.forEach { pause(it, why) }

    fun remove(s: Save, deleteFile: Boolean = false) {
        s.state = State.PAUSED; val job = running[s.id]; halt(s); list.remove(s); db.delete(s.id); changed()
        scope.launch {
            job?.join()
            withContext(Dispatchers.IO) { dir(s.id).deleteRecursively(); thumbFile(s.id).delete(); if (deleteFile) s.uris.forEach { Gallery.delete(c, it) } }
        }
    }
    fun clearHistory() = list.filter { it.state == State.DONE || it.state == State.FAILED }.forEach { remove(it) }

    private fun halt(s: Save) { running[s.id]?.cancel(); Engine.stop(s.id) }
    private fun start() { DownloadService.start(c); pump() }
    private fun changed() { onChange?.invoke() }

    val waitingForWifi get() = Settings.wifiOnly && Net.metered() && list.any { it.state == State.QUEUED } && running.isEmpty()

    fun pump() {
        if (!(Settings.wifiOnly && Net.metered())) {
            for (s in list.asReversed().filter { it.state == State.QUEUED && it.id !in running }) {
                if (running.size >= AT_ONCE) break
                s.state = State.FINDING
                running[s.id] = scope.launch { work(s) }.also { j -> j.invokeOnCompletion { scope.launch { if (running[s.id] === j) running.remove(s.id); pump() } } }
            }
        }
        changed()
    }

    private suspend fun work(s: Save) {
        val dir = dir(s.id)
        try {
            val f = s.found ?: Engine.find(s.url).also { s.found = it }
            s.site = f.site
            if (f.playlist) { s.isPlaylist = true; s.title = f.title; throw Trouble("This is a playlist. Open it to choose what to save.") }
            val items = if (s.picks.isEmpty()) f.items else f.items.filterIndexed { i, _ -> i in s.picks }
            val first = items.first()
            if (s.title.isEmpty()) { s.title = first.title; s.author = first.author }
            if (s.thumb == null) s.thumb = first.thumb ?: items.firstNotNullOfOrNull { it.thumb }
            s.kind = if (s.height == 0 && first.kind != Kind.PHOTO) Kind.AUDIO else first.kind
            s.state = State.RUNNING; db.put(s); changed()
            // Files already saved before a pause are kept.
            for (i in s.uris.size until items.size) {
                val part = File(dir, "$i"); val m = items[i]
                val file = Engine.fetch(m, part, s.id, if (s.height == 0) 1080 else s.height, s.height == 0 && m.kind != Kind.PHOTO, s.subs, s.site) { p ->
                    s.progress = maxOf(s.progress, (i + p.fraction) / items.size); s.speed = p.speed
                }
                if (i == items.size - 1) { s.speed = 0; s.state = State.SAVING }
                withContext(NonCancellable + Dispatchers.IO) {
                    val name = if (items.size > 1) "${s.title} ${i + 1}" else s.title
                    val uri = Gallery.save(c, file, name, s.site)
                    val size = file.length(); part.deleteRecursively()
                    withContext(Dispatchers.Main) { s.uris += uri; s.bytes += size; db.put(s) }
                }
            }
            withContext(Dispatchers.IO) { Gallery.thumbnail(c, s.uris[0], thumbFile(s.id))?.let { s.thumb = it }; dir.deleteRecursively() }
            s.progress = 1f; s.state = State.DONE; s.found = null
            db.put(s); Notify.done(c, s)
        } catch (e: Exception) {
            if (e is CancellationException || s.state == State.PAUSED) return
            if (s.state == State.RUNNING) s.found = null // Links inside expire, so look them up again next time.
            val t = Engine.explain(e, s.site)
            s.speed = 0; s.error = t.message!!; s.needsLogin = t.login != null; s.state = State.FAILED
            db.put(s); Notify.failed(c, s)
        }
    }

    private class Db(c: Context) : SQLiteOpenHelper(c, "saves.db", null, 1) {
        override fun onCreate(d: SQLiteDatabase) = d.execSQL("CREATE TABLE saves(id TEXT PRIMARY KEY, url TEXT, created INTEGER, site TEXT, title TEXT, author TEXT, thumb TEXT, state TEXT, error TEXT, login INTEGER, kind TEXT, height INTEGER, bytes INTEGER, uris TEXT, subs INTEGER, picks TEXT, playlist INTEGER)")
        override fun onUpgrade(d: SQLiteDatabase, a: Int, b: Int) {}
        private val io = java.util.concurrent.Executors.newSingleThreadExecutor()

        fun put(s: Save) {
            val v = ContentValues().apply {
                put("id", s.id); put("url", s.url); put("created", s.created); put("site", s.site.name); put("title", s.title); put("author", s.author); put("thumb", s.thumb)
                put("state", s.state.name); put("error", s.error); put("login", s.needsLogin); put("kind", s.kind.name); put("height", s.height); put("bytes", s.bytes)
                put("uris", s.uris.joinToString("\n")); put("subs", s.subs); put("picks", s.picks.joinToString(",")); put("playlist", s.isPlaylist)
            }
            io.execute { writableDatabase.insertWithOnConflict("saves", null, v, SQLiteDatabase.CONFLICT_REPLACE) }
        }
        fun delete(id: String) = io.execute { writableDatabase.delete("saves", "id=?", arrayOf(id)) }
        fun load(): List<Save> = readableDatabase.rawQuery("SELECT * FROM saves ORDER BY created DESC", null).use { q ->
            fun t(k: String): String = q.getString(q.getColumnIndexOrThrow(k)).orEmpty()
            fun n(k: String): Long = q.getLong(q.getColumnIndexOrThrow(k))
            buildList { while (q.moveToNext()) add(Save(t("id"), t("url"), n("created")).apply {
                site = Site.named(t("site")); title = t("title"); author = t("author"); thumb = t("thumb").ifEmpty { null }; error = t("error"); needsLogin = n("login") == 1L
                val st = State.valueOf(t("state")); state = if (st.open) { error = "interrupted"; State.PAUSED } else st
                kind = Kind.valueOf(t("kind")); height = n("height").toInt(); bytes = n("bytes"); uris = t("uris").split("\n").filter { it.isNotEmpty() }.map(Uri::parse)
                subs = n("subs") == 1L; picks = t("picks").split(",").mapNotNull { it.toIntOrNull() }; isPlaylist = n("playlist") == 1L
                progress = if (state == State.DONE) 1f else 0f
            }) }
        }
    }
}
