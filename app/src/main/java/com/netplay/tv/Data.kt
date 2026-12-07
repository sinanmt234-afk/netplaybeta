package com.netplay.tv

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore

data class Media(val uri: Uri, val title: String, val isVideo: Boolean, val durationMs: Long, val folder: String)

object Repo {
    fun load(ctx: Context): List<Media> {
        val out = mutableListOf<Media>()
        fun q(base: Uri, isVideo: Boolean) {
            val proj = arrayOf("_id", "_display_name", "duration", "_data")
            try {
                ctx.contentResolver.query(base, proj, null, null, "date_added DESC")?.use { c ->
                    while (c.moveToNext()) {
                        val path = c.getString(3) ?: ""
                        out += Media(
                            ContentUris.withAppendedId(base, c.getLong(0)),
                            c.getString(1)?.substringBeforeLast('.') ?: "Untitled",
                            isVideo, c.getLong(2),
                            path.substringBeforeLast('/', "").substringAfterLast('/').ifEmpty { "Other" }
                        )
                    }
                }
            } catch (_: Exception) {}
        }
        q(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
        q(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, false)
        return out
    }
    private fun sp(ctx: Context) = ctx.getSharedPreferences("netplay", 0)
    fun pos(ctx: Context, uri: Uri) = sp(ctx).getLong("pos:$uri", 0)
    fun savePos(ctx: Context, uri: Uri, p: Long, dur: Long) {
        val e = sp(ctx).edit()
        if (dur > 0 && dur - p < 10_000) e.remove("pos:$uri") else e.putLong("pos:$uri", p)
        e.apply()
    }
    fun getBool(ctx: Context, k: String, d: Boolean) = sp(ctx).getBoolean(k, d)
    fun putBool(ctx: Context, k: String, v: Boolean) = sp(ctx).edit().putBoolean(k, v).apply()
    fun getStr(ctx: Context, k: String) = sp(ctx).getString(k, "") ?: ""
    fun putStr(ctx: Context, k: String, v: String) = sp(ctx).edit().putString(k, v).apply()
}
