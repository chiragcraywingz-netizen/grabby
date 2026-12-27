package com.grabby.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Size
import android.webkit.MimeTypeMap
import java.io.File
import java.io.IOException

/** Puts finished files in the phone's gallery, or its music library for audio. */
object Gallery {
    fun save(c: Context, file: File, title: String, site: Site): Uri {
        val ext = file.extension.lowercase()
        val mime = when (ext) { "m4a" -> "audio/mp4"; "opus" -> "audio/ogg"; else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "video/mp4" }
        val (into, folder) = when {
            mime.startsWith("image/") -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to Environment.DIRECTORY_PICTURES
            mime.startsWith("audio/") -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to Environment.DIRECTORY_MUSIC
            else -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to Environment.DIRECTORY_MOVIES
        }
        val name = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}#%]+"), " ").replace(Regex("\\s+"), " ").trim().trimStart('.').take(70).trim().ifEmpty { site.label }
        val r = c.contentResolver
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.$ext"); put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Grabby"); put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = r.insert(into, v) ?: throw IOException("The gallery didn't accept the file")
        try {
            r.openOutputStream(uri)!!.use { o -> file.inputStream().use { it.copyTo(o, 1 shl 20) } }
            r.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) { r.delete(uri, null, null); throw e }
        return uri
    }

    fun exists(c: Context, uri: Uri) = runCatching { c.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.moveToFirst() } }.getOrNull() == true
    fun delete(c: Context, uri: Uri) { runCatching { c.contentResolver.delete(uri, null, null) } }

    /** A small local picture, so the list scrolls without decoding videos. */
    fun thumbnail(c: Context, uri: Uri, to: File): String? = runCatching {
        val b = c.contentResolver.loadThumbnail(uri, Size(512, 512), null)
        to.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }; to.path
    }.getOrNull()

    fun view(c: Context, s: Save): Intent = Intent(Intent.ACTION_VIEW).setDataAndType(s.uris[0], c.contentResolver.getType(s.uris[0])).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    fun share(c: Context, s: Save): Intent {
        val type = c.contentResolver.getType(s.uris[0]) ?: "*/*"
        val i = if (s.uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, s.uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(s.uris))
        return Intent.createChooser(i.setType(if (s.uris.size == 1) type else "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
    }
}
