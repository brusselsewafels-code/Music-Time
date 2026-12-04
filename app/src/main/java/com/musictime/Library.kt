package com.musictime

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Song(val id: Long, val title: String, val artist: String, val album: String,
                val albumId: Long, val folderPath: String, val duration: Long, val added: Long) {
    val uri: Uri get() = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
    val art: Uri get() = ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), albumId)
}

fun scanMusic(ctx: Context): List<Song> {
    val out = mutableListOf<Song>()
    val proj = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.DATE_ADDED)
    ctx.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj,
        "${MediaStore.Audio.Media.IS_MUSIC}!=0 AND ${MediaStore.Audio.Media.DURATION}>30000", null,
        "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE")?.use { c ->
        while (c.moveToNext()) {
            val path = c.getString(5) ?: ""
            out += Song(c.getLong(0), c.getString(1) ?: "?", c.getString(2)?.takeIf { it != "<unknown>" } ?: "Onbekende artiest",
                c.getString(3) ?: "Onbekend album", c.getLong(4), File(path).parent ?: "", c.getLong(6), c.getLong(7))
        }
    }
    return out
}

class PlaylistStore(ctx: Context) {
    private val sp = ctx.getSharedPreferences("playlists", Context.MODE_PRIVATE)
    fun all(): Map<String, List<Long>> {
        val o = JSONObject(sp.getString("d", "{}") ?: "{}")
        return o.keys().asSequence().associateWith { k -> o.getJSONArray(k).let { a -> List(a.length()) { a.getLong(it) } } }
    }
    fun save(m: Map<String, List<Long>>) {
        val o = JSONObject()
        m.forEach { (k, v) -> o.put(k, JSONArray(v)) }
        sp.edit().putString("d", o.toString()).apply()
    }
}
