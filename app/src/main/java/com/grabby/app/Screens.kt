@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.grabby.app

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.textclassifier.TextClassifier
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil3.compose.AsyncImage
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private sealed interface Look { class Busy(val url: String) : Look; class Ready(val url: String, val found: Found) : Look; class Failed(val url: String, val why: Trouble) : Look }

@Composable
fun Root(askNotify: () -> Unit) {
    val c = LocalContext.current; val scope = rememberCoroutineScope(); val focus = LocalFocusManager.current
    var settings by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf("") }
    var look by remember { mutableStateOf<Look?>(null) }; var sheet by remember { mutableStateOf(false) }; var finding by remember { mutableStateOf<Job?>(null) }
    var menu by remember { mutableStateOf<Save?>(null) }; var menuOpen by remember { mutableStateOf(false) }

    fun find(url: String) {
        focus.clearFocus(); finding?.cancel(); look = Look.Busy(url); sheet = true
        finding = scope.launch {
            look = try { Look.Ready(url, Engine.find(url)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Look.Failed(url, Engine.explain(e, Site.of(url))) }
        }
    }
    fun go(input: String) {
        val links = Links.all(input)
        when {
            links.isEmpty() -> { look = Look.Failed("", Trouble("That doesn't look like a link.")); focus.clearFocus(); sheet = true }
            links.size == 1 -> find(links[0])
            else -> { links.forEach { Downloads.add(it) }; text = ""; focus.clearFocus(); askNotify() }
        }
    }

    Box(Modifier.fillMaxSize().background(Ink.black)) {
        // The page behind eases back while settings slide over it.
        val away = animateFloatAsState(if (settings) 1f else 0f, tween(380, easing = Ease), label = "away")
        Box(Modifier.fillMaxSize().graphicsLayer { translationX = -size.width * .22f * away.value; alpha = 1f - .6f * away.value }) {
            Home(text, { text = it }, ::go, { settings = true }, { s -> if (s.isPlaylist && s.state == State.FAILED) { Downloads.remove(s); find(s.url) } else { menu = s; menuOpen = true } })
        }
        AnimatedVisibility(settings, enter = slideInHorizontally(tween(380, easing = Ease)) { it }, exit = slideOutHorizontally(tween(260, easing = Ease)) { it }) { SettingsScreen { settings = false } }

        Sheet(sheet, { sheet = false; finding?.cancel() }) {
            when (val l = look) {
                is Look.Busy -> Looking(Site.of(l.url))
                is Look.Ready -> Pick(l.url, l.found) { text = ""; sheet = false; askNotify() }
                is Look.Failed -> Column(Modifier.padding(horizontal = 24.dp)) {
                    T("No luck.", Type.title); T(l.why.message!!, Type.body, Modifier.padding(top = 8.dp, bottom = 28.dp), Ink.dim)
                    val login = l.why.login
                    if (login != null) BlockButton("Sign in to ${login.label}") { sheet = false; LoginActivity.open(c, login) }
                    else BlockButton(if (l.url.isEmpty()) "Okay" else "Try again") { if (l.url.isEmpty()) sheet = false else find(l.url) }
                }
                null -> {}
            }
        }
        Sheet(menuOpen, { menuOpen = false }) { menu?.let { Menu(it) { menuOpen = false } } }
    }
}

// ---- home ----

@Composable
private fun Home(text: String, onText: (String) -> Unit, go: (String) -> Unit, openSettings: () -> Unit, onMenu: (Save) -> Unit) {
    val c = LocalContext.current; val focus = LocalFocusManager.current
    val clip = remember { c.getSystemService(ClipboardManager::class.java) }; var copied by remember { mutableStateOf(false) }
    // Looks only at what kind of thing was copied. Reading it would make Android show a notice.
    LifecycleResumeEffect(Unit) {
        val l = ClipboardManager.OnPrimaryClipChangedListener { copied = hasLink(clip) }; clip.addPrimaryClipChangedListener(l); copied = hasLink(clip)
        onPauseOrDispose { clip.removePrimaryClipChangedListener(l) }
    }
    fun paste(): String = clip.primaryClip?.getItemAt(0)?.coerceToText(c)?.toString().orEmpty().trim()
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding(); val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(top = top + 8.dp, bottom = bottom + 40.dp)) {
        item("top", "top") {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { T("grabby", Type.lead); IconButton(Icons.settings, "Settings", onTap = openSettings) }
        }
        item("hero", "hero") {
            Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 36.dp, bottom = 32.dp)) { T("See it.", Type.hero); T("Grab it.", Type.heroItalic, color = Ink.dim) }
        }
        item("input", "input") {
            Column(Modifier.padding(horizontal = 24.dp)) {
                Row(Modifier.fillMaxWidth().height(60.dp).background(Ink.panel).border(1.dp, Ink.line).padding(start = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicTextField(text, onText, Modifier.weight(1f).semantics { contentDescription = "Link" }, textStyle = Type.body.copy(color = Ink.white), cursorBrush = SolidColor(Ink.white), singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false), keyboardActions = KeyboardActions(onGo = { go(text) }),
                        decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) { if (text.isEmpty()) T("Link to a video or photo", color = Ink.faint, lines = 1); inner() } })
                    if (text.isEmpty()) Box(Modifier.tap { onText(paste()) }.height(60.dp).padding(horizontal = 18.dp), Alignment.Center) { T("Paste", Type.strong) }
                    else IconButton(Icons.close, "Clear") { onText("") }
                }
                Spacer(Modifier.height(14.dp))
                val useCopied = text.isBlank() && copied
                BlockButton(if (useCopied) "Get the copied link" else if (Links.all(text).size > 1) "Save all ${Links.all(text).size}" else "Get it", enabled = text.isNotBlank() || copied) {
                    focus.clearFocus(); if (useCopied) { val p = paste(); onText(p); go(p) } else go(text)
                }
                T("Instagram   YouTube   X   Reddit   Facebook   Pinterest   TikTok   Vimeo   Tumblr   Bluesky   SoundCloud   Twitch   LinkedIn   and hundreds more", Type.small, Modifier.padding(top = 18.dp).fillMaxWidth().basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 0, initialDelayMillis = 1500, velocity = 22.dp), Ink.faint, 1)
            }
        }
        if (!Settings.tipSeen) item("tip", "tip") { Tip(Modifier.animateItem()) }
        val list = Downloads.list
        if (list.isNotEmpty()) item("head", "head") { T("Saved", Type.title, Modifier.padding(start = 24.dp, top = 48.dp, bottom = 10.dp)) }
        items(list, { it.id }, { "save" }) { s -> SaveRow(s, Modifier.animateItem(fadeInSpec = tween(260), placementSpec = tween(320, easing = Ease), fadeOutSpec = tween(160)), onMenu) }
    }
}

private fun hasLink(m: ClipboardManager): Boolean {
    val d = m.primaryClipDescription ?: return false
    if (!d.hasMimeType("text/*")) return false
    return Build.VERSION.SDK_INT < 31 || (d.classificationStatus == ClipDescription.CLASSIFICATION_COMPLETE && d.getConfidenceScore(TextClassifier.TYPE_URL) > .5f)
}

@Composable
private fun Tip(modifier: Modifier) = Column(modifier.padding(start = 24.dp, end = 24.dp, top = 32.dp).fillMaxWidth().border(1.dp, Ink.line).padding(start = 20.dp, bottom = 20.dp)) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { T("Sharing is keeping.", Type.lead, Modifier.weight(1f)); IconButton(Icons.close, "Hide this tip", color = Ink.dim) { Settings.tipSeen = true } }
    T("In Instagram or any other app, tap Share, open the full share menu (Share to… or More), and choose Grabby. It saves to your gallery while you keep scrolling.", Type.body, Modifier.padding(end = 20.dp), Ink.dim)
}

private val gray = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/** Black and white until it's yours: colour rises from the bottom as the file arrives. */
@Composable
private fun Thumb(s: Save, size: Dp) {
    val p = animateFloatAsState(s.progress, tween(450, easing = Ease), label = "progress")
    Box(Modifier.size(size).background(Ink.raised).clipToBounds(), Alignment.Center) {
        if (s.thumb == null) Icon(Icons.down, color = Ink.faint)
        else {
            if (s.state != State.DONE) AsyncImage(s.thumb, null, Modifier.fillMaxSize().graphicsLayer { alpha = .75f }, contentScale = ContentScale.Crop, colorFilter = gray)
            AsyncImage(s.thumb, null, Modifier.fillMaxSize().drawWithContent { if (p.value > 0f) clipRect(top = this.size.height * (1f - p.value)) { this@drawWithContent.drawContent() } }, contentScale = ContentScale.Crop)
        }
        if (s.state == State.RUNNING || s.state == State.PAUSED) Box(Modifier.fillMaxSize().drawBehind { if (p.value in .001f..<.999f) drawRect(Ink.white, Offset(0f, this.size.height * (1f - p.value)), Size(this.size.width, 1.5.dp.toPx())) })
    }
}

@Composable
private fun SaveRow(s: Save, modifier: Modifier, onMenu: (Save) -> Unit) {
    val c = LocalContext.current
    fun main() { when (s.state) {
        State.DONE -> if (Gallery.exists(c, s.uris[0])) runCatching { c.startActivity(Gallery.view(c, s)) } else onMenu(s)
        State.PAUSED -> Downloads.resume(s)
        State.FAILED -> if (s.isPlaylist) onMenu(s) else if (s.needsLogin && !Accounts.signedIn(s.site)) LoginActivity.open(c, s.site) else Downloads.resume(s)
        else -> onMenu(s)
    } }
    Row(modifier.fillMaxWidth().tap(onLong = { onMenu(s) }, onTap = ::main).padding(start = 24.dp, end = 12.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Thumb(s, 68.dp)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) { T(s.title.ifEmpty { "${Site.name(s.site, s.url)} link" }, Type.strong, lines = 1); StatusLine(s) }
        when (s.state) {
            State.QUEUED, State.FINDING, State.RUNNING -> IconButton(Icons.pause, "Pause") { Downloads.pause(s) }
            State.PAUSED -> IconButton(Icons.down, "Resume") { Downloads.resume(s) }
            State.FAILED -> if (s.isPlaylist) IconButton(Icons.go, "Choose") { onMenu(s) } else if (s.needsLogin) IconButton(Icons.lock, "Sign in", onTap = ::main) else IconButton(Icons.retry, "Try again") { Downloads.resume(s) }
            State.DONE -> IconButton(Icons.share, "Share", color = Ink.dim) { runCatching { c.startActivity(Gallery.share(c, s)) } }
            State.SAVING -> Spacer(Modifier.size(48.dp))
        }
    }
}

/** Kept apart so the ticking numbers redraw this line and nothing else. */
@Composable
private fun StatusLine(s: Save) {
    val pct by remember(s) { derivedStateOf { (s.progress * 100).toInt() } }
    val t = when (s.state) {
        State.QUEUED -> if (Settings.wifiOnly && Net.metered()) "Waiting for Wi-Fi" else "In line"
        State.FINDING -> "Looking it up"
        State.RUNNING -> if (pct == 0) "Starting" else listOf("$pct%", if (s.speed > 0) "${size(s.speed)}/s" else "").filter { it.isNotEmpty() }.joinToString("  ")
        State.SAVING -> "Adding to your gallery"
        State.PAUSED -> if (pct > 0) "Paused at $pct%" else "Paused"
        State.FAILED -> s.error
        State.DONE -> listOf(Site.name(s.site, s.url), if (s.uris.size > 1) "${s.uris.size} items" else "", size(s.bytes)).filter { it.isNotEmpty() }.joinToString("  ")
    }
    T(t, Type.small, Modifier.padding(top = 3.dp), if (s.state == State.FAILED) Ink.white else Ink.dim, if (s.state == State.FAILED) 2 else 1)
}

@Composable
private fun Menu(s: Save, close: () -> Unit) {
    val c = LocalContext.current; val here = remember(s, s.state) { s.state == State.DONE && Gallery.exists(c, s.uris[0]) }
    Column {
        T(s.title.ifEmpty { s.url }, Type.lead, Modifier.padding(start = 24.dp, end = 24.dp, bottom = 4.dp), lines = 2)
        T(listOf(s.author, Site.name(s.site, s.url)).filter { it.isNotEmpty() }.distinct().joinToString("  "), Type.small, Modifier.padding(start = 24.dp, bottom = 16.dp), Ink.dim, 1)
        @Composable fun row(t: String, f: () -> Unit) = Box(Modifier.fillMaxWidth().tap { f(); close() }.height(52.dp).padding(horizontal = 24.dp), Alignment.CenterStart) { T(t, Type.body) }
        if (here) { row("Open") { runCatching { c.startActivity(Gallery.view(c, s)) } }; row("Share") { runCatching { c.startActivity(Gallery.share(c, s)) } } }
        else if (s.state == State.DONE) row("Not in your gallery any more. Save it again") { Downloads.remove(s); Downloads.add(s.url, s.height, s.subs, picks = s.picks) }
        row("Open the original post") { runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.url))) } }
        row("Copy link") { c.getSystemService(ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("link", s.url)) }
        row(if (s.state.open) "Cancel" else "Remove from this list") { Downloads.remove(s) }
        if (here) row("Delete from phone") { Downloads.remove(s, deleteFile = true) }
    }
}

// ---- choosing ----

@Composable
private fun Looking(site: Site) = Column(Modifier.padding(horizontal = 24.dp)) {
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).shimmer())
    T(if (site == Site.OTHER) "Looking it up" else "Asking ${site.label}", Type.lead, Modifier.padding(top = 18.dp))
    repeat(3) { Box(Modifier.padding(top = 14.dp).fillMaxWidth().height(38.dp).shimmer()) }
    Spacer(Modifier.height(20.dp))
}

@Composable
private fun Pick(url: String, f: Found, done: () -> Unit) {
    val one = f.items.singleOrNull()
    Column(Modifier.padding(horizontal = 24.dp)) {
        if (Downloads.saved(url) != null) T("You already saved this one.", Type.small, Modifier.padding(bottom = 12.dp), Ink.dim)
        when { one != null -> One(url, f, one, done); else -> Many(url, f, done) }
    }
}

@Composable
private fun One(url: String, f: Found, m: Media, done: () -> Unit) {
    AsyncImage(m.thumb ?: m.direct, null, Modifier.fillMaxWidth().then(if (m.kind == Kind.PHOTO) Modifier.height(300.dp) else Modifier.aspectRatio(16f / 9)).background(Ink.raised), contentScale = if (m.kind == Kind.PHOTO) ContentScale.Fit else ContentScale.Crop)
    T(m.title, Type.lead, Modifier.padding(top = 16.dp), lines = 2)
    T(listOf(m.author, Site.name(f.site, url), clock(m.seconds)).filter { it.isNotEmpty() }.distinct().joinToString("   "), Type.small, Modifier.padding(top = 4.dp, bottom = 18.dp), Ink.dim, 1)
    if (m.kind == Kind.PHOTO || m.direct != null) { BlockButton(if (m.kind == Kind.PHOTO) "Save photo" else "Save video") { Downloads.add(url, media = m, found = f); done() }; return }

    var audio by remember(m) { mutableStateOf(m.kind == Kind.AUDIO) }
    var h by remember(m) { mutableIntStateOf(m.qualities.firstOrNull { it.height <= Settings.quality.let { q -> if (q == 0) 1080 else q } }?.height ?: m.qualities.lastOrNull()?.height ?: 1080) }
    if (m.kind == Kind.VIDEO) Choice(listOf("v" to "Video", "a" to "Audio only"), if (audio) "a" else "v") { audio = it == "a" }
    Column(Modifier.padding(top = 8.dp, bottom = 16.dp).height(if (m.kind == Kind.AUDIO) 100.dp else 208.dp).verticalScroll(rememberScrollState())) {
        if (audio) for ((k, label) in listOf("mp3" to "MP3", "m4a" to "M4A")) Option(label, if (k == "mp3") "Plays anywhere" else "Original sound", Settings.audioFormat == k) { Settings.audioFormat = k }
        else {
            m.qualities.forEach { q -> Option(q.label, size(q.bytes), q.height == h) { h = q.height } }
            if (m.qualities.isEmpty()) Option("Best available", "", true) {}
            if (f.site == Site.YOUTUBE || m.subtitles) Row(Modifier.fillMaxWidth().tap { Settings.subtitles = !Settings.subtitles }.height(52.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { T("Include subtitles", Type.body, color = Ink.dim); Switch(Settings.subtitles) }
        }
    }
    BlockButton(if (audio) "Save ${Settings.audioFormat.uppercase()}" else if (m.qualities.isEmpty()) "Save video" else "Save in ${Quality.label(h)}") { Downloads.add(url, if (audio) 0 else h, !audio && Settings.subtitles, m, f); done() }
}

@Composable
private fun Option(label: String, note: String, on: Boolean, pick: () -> Unit) =
    Row(Modifier.fillMaxWidth().semantics { stateDescription = if (on) "Selected" else "" }.tap(onTap = pick).height(50.dp), verticalAlignment = Alignment.CenterVertically) {
        val a = animateFloatAsState(if (on) 1f else 0f, tween(160), label = "on")
        T(label, Type.lead, Modifier.weight(1f).graphicsLayer { alpha = .55f + .45f * a.value }); T(note, Type.small, color = Ink.dim); Box(Modifier.padding(start = 14.dp).graphicsLayer { alpha = a.value }) { Icon(Icons.check, size = 20.dp) }
    }

@Composable
private fun Many(url: String, f: Found, done: () -> Unit) {
    val on = remember(f) { mutableStateListOf<Boolean>().apply { addAll(f.items.map { !f.playlist }) } }; val n by remember(f) { derivedStateOf { on.count { it } } }
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { T(f.title, Type.lead, lines = 2); T("${f.items.size} ${if (f.playlist) "videos" else "items"}", Type.small, Modifier.padding(top = 2.dp), Ink.dim) }
        Box(Modifier.tap { val all = n < on.size; for (i in on.indices) on[i] = all }.height(48.dp).padding(start = 16.dp), Alignment.Center) { T(if (n == on.size) "None" else "All", Type.strong) }
    }
    if (f.playlist) LazyColumn(Modifier.height(380.dp)) {
        itemsIndexed(f.items, { i, _ -> i }) { i, m ->
            Row(Modifier.fillMaxWidth().tap { on[i] = !on[i] }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(m.thumb, null, Modifier.width(92.dp).height(52.dp).background(Ink.raised), contentScale = ContentScale.Crop, colorFilter = if (on[i]) null else gray)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { T(m.title, Type.strong, color = if (on[i]) Ink.white else Ink.dim, lines = 2); if (m.seconds > 0) T(clock(m.seconds), Type.small, color = Ink.faint) }
                if (on[i]) Icon(Icons.check, size = 20.dp) else Spacer(Modifier.size(20.dp))
            }
        }
    } else LazyVerticalGrid(GridCells.Fixed(3), Modifier.heightIn(max = 380.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(f.items, { i, _ -> i }) { i, m ->
            Box(Modifier.aspectRatio(1f).semantics { contentDescription = "Item ${i + 1}"; stateDescription = if (on[i]) "Selected" else "Not selected" }.tap { on[i] = !on[i] }.background(Ink.raised)) {
                AsyncImage(m.thumb ?: m.direct, null, Modifier.fillMaxSize().graphicsLayer { alpha = if (on[i]) 1f else .4f }, contentScale = ContentScale.Crop, colorFilter = if (on[i]) null else gray)
                if (m.kind == Kind.VIDEO) Icon(Icons.play, Modifier.align(Alignment.BottomStart).padding(6.dp), 18.dp)
                if (on[i]) Box(Modifier.align(Alignment.TopEnd).background(Ink.white).padding(3.dp)) { Icon(Icons.check, size = 14.dp, color = Ink.black) }
            }
        }
    }
    Spacer(Modifier.height(16.dp))
    BlockButton(if (n == 0) "Choose something" else if (f.playlist) "Save $n in ${if (Settings.quality == 0) Settings.audioFormat.uppercase() else Quality.label(Settings.quality)}" else "Save $n", enabled = n > 0) {
        if (f.playlist) f.items.filterIndexed { i, _ -> on[i] }.asReversed().forEach { Downloads.add(Links.clean(it.url), media = it) }
        else Downloads.add(url, if (Settings.quality == 0) 1080 else Settings.quality, media = f.items[on.indexOf(true)], found = f, picks = if (n == on.size) emptyList() else on.indices.filter { on[it] })
        done()
    }
}

private fun clock(s: Int) = if (s <= 0) "" else if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)

// ---- settings ----

@Composable
private fun SettingsScreen(back: () -> Unit) {
    val c = LocalContext.current; val scope = rememberCoroutineScope(); BackHandler(onBack = back)
    var engine by remember { mutableStateOf("") }; var version by remember { mutableStateOf(Engine.version) }
    var signed by remember { mutableStateOf<Set<Site>>(emptySet()) }; var canInstall by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) { signed = Site.entries.filter { it.login != null && Accounts.signedIn(it) }.toSet(); canInstall = Updater.canInstall(c); onPauseOrDispose { } }

    Column(Modifier.fillMaxSize().background(Ink.black).statusBarsPadding()) {
        IconButton(Icons.back, "Back", Modifier.padding(start = 12.dp, top = 8.dp), onTap = back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 60.dp)) {
            T("Settings", Type.hero.copy(fontSize = Type.hero.fontSize * .8f), Modifier.padding(top = 12.dp, bottom = 28.dp))
            T("When you share a link to Grabby", Type.strong, Modifier.padding(bottom = 10.dp))
            Choice(listOf("2160" to "4K", "1080" to "1080p", "720" to "720p", "480" to "480p", "0" to "Audio"), Settings.quality.toString()) { Settings.quality = it.toInt() }
            T("Saves in this quality, or the closest one the post has.", Type.small, Modifier.padding(top = 10.dp, bottom = 20.dp), Ink.dim)
            T("Audio format", Type.strong, Modifier.padding(bottom = 10.dp))
            Choice(listOf("mp3" to "MP3", "m4a" to "M4A"), Settings.audioFormat) { Settings.audioFormat = it }
            Spacer(Modifier.height(16.dp))
            Toggle("Only on Wi-Fi", "Mobile data waits in line", Settings.wifiOnly) { Settings.wifiOnly = it; Downloads.pump() }
            Toggle("Include subtitles", "English and Hindi, when there are any", Settings.subtitles) { Settings.subtitles = it }

            T("Accounts", Type.title, Modifier.padding(top = 36.dp))
            T("Only for posts that need a sign-in, like stories or accounts you follow. You sign in on the site's own page, and it stays on this phone. Sites may limit accounts that download a lot.", Type.small, Modifier.padding(top = 6.dp, bottom = 8.dp), Ink.dim)
            for (s in Site.entries.filter { it.login != null }) Line(s.label, if (s in signed) "Sign out" else "Sign in") { if (s in signed) { Accounts.signOut(s); signed = signed - s } else LoginActivity.open(c, s) }

            T("Updates", Type.title, Modifier.padding(top = 36.dp, bottom = 8.dp))
            Line("Download engine  $version", engine.ifEmpty { "Update" }) {
                if (engine == "Updating") return@Line
                engine = "Updating"; scope.launch { engine = runCatching { if (Engine.update()) "Updated" else "Latest" }.getOrDefault("Try again"); version = Engine.version }
            }
            T("If a site stops working, update this first.", Type.small, Modifier.padding(bottom = 12.dp), Ink.dim)
            val st = Updater.status
            Line("Grabby  ${BuildConfig.VERSION_NAME}", when { !Updater.configured -> ""; st is Updater.Status.Checking -> "Checking"; st is Updater.Status.Latest -> "Latest"; st is Updater.Status.Ready -> "Get ${st.r.name}"; st is Updater.Status.Getting -> "${(st.part * 100).toInt()}%"; st is Updater.Status.Installing -> "Installing"; else -> "Check" }) {
                if (!Updater.configured) return@Line
                if (st is Updater.Status.Ready) { if (canInstall) App.scope.launch { Updater.installNow(c.applicationContext, st.r) } else allowInstalls(c) } else scope.launch { Updater.checkNow() }
            }
            if (st is Updater.Status.Failed) T(st.why, Type.small, Modifier.padding(bottom = 8.dp), Ink.dim)
            if (!Updater.configured) T("App updates turn on once a release page is connected.", Type.small, Modifier.padding(bottom = 8.dp), Ink.dim)
            else {
                Toggle("Update by itself", "Installs new versions when nothing is downloading", Settings.autoUpdate) { Settings.autoUpdate = it }
                if (Settings.autoUpdate && !canInstall) LineButton("Allow Grabby to install updates", Modifier.padding(top = 8.dp).fillMaxWidth()) { allowInstalls(c) }
            }

            T("List", Type.title, Modifier.padding(top = 36.dp, bottom = 8.dp))
            Line("Clear the saved list", if (Downloads.list.any { !it.state.open && it.state != State.PAUSED }) "Clear" else "") { Downloads.clearHistory() }
            T("Files stay in your gallery.", Type.small, color = Ink.dim)
            T("Save what's yours or what you have permission to keep. Built with yt-dlp, gallery-dl and FFmpeg.", Type.small, Modifier.padding(top = 40.dp), Ink.faint)
        }
    }
}

private fun allowInstalls(c: Context) { runCatching { c.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}"))) } }

@Composable
private fun Toggle(t: String, note: String, on: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().semantics { stateDescription = if (on) "On" else "Off" }.tap { set(!on) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { T(t, Type.body); T(note, Type.small, Modifier.padding(top = 1.dp), Ink.dim) }; Switch(on)
}

@Composable
private fun Line(t: String, action: String, f: () -> Unit) = Row(Modifier.fillMaxWidth().tap(onTap = f).height(52.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { T(t, Type.body); T(action, Type.strong, color = Ink.dim) }
