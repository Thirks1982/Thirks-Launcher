package dev.thirks.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache

internal object DiscoveryShelf {
    private const val iptv = "com.thirks.iptv"
    val uri: Uri = Uri.parse("content://$iptv.launcher-discovery/v1/cards")
    private val titleId = Regex("(movie|tv)/[0-9]{1,12}")

    data class Card(val row: String, val id: String, val title: String, val service: String, val expires: Long, val year: String, val overview: String, val hubIcon: Int) {
        val focusKey get() = "discovery:$row:$service:$id"
        fun hubIntent() = intent().apply {
            removeExtra("title_id")
            putExtra("open_hub", true)
        }

        fun intent() = Intent("$iptv.OPEN_LAUNCHER_DISCOVERY")
            .setComponent(ComponentName(iptv, "$iptv.MainActivity"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("title_id", id)
            .putExtra("service", service)
    }

    private val images = object : LruCache<String, Bitmap>(10 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    fun artwork(context: Context, card: Card, type: String): Bitmap? {
        val key = "${card.service}:${card.id}:$type:${card.expires}"
        return image(context, key, arrayOf(card.service, card.id, type))
    }

    fun companionImage(context: Context, kind: String, token: String): Bitmap? {
        val type = if (kind == "watchlist") "poster" else "backdrop"
        return image(context, "$kind:$token", arrayOf(kind, token, type))
    }

    private fun image(context: Context, key: String, args: Array<String>): Bitmap? {
        images.get(key)?.let { return it }
        return runCatching {
            context.contentResolver.query(uri, arrayOf("jpeg"), "artwork_v1",
                args, null)?.use { cursor ->
                if (!cursor.moveToFirst() || cursor.getColumnIndex("jpeg") != 0) return@use null
                val data = cursor.getBlob(0)
                BitmapFactory.decodeByteArray(data, 0, data.size)?.also { images.put(key, it) }
            }
        }.getOrNull()
    }

    fun read(context: Context): List<Card> {
        if (context.packageManager.resolveContentProvider(uri.authority!!, 0)?.packageName != iptv) {
            return emptyList()
        }
        return runCatching {
            val now = System.currentTimeMillis()
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val row = cursor.getColumnIndexOrThrow("row")
                val id = cursor.getColumnIndexOrThrow("title_id")
                val title = cursor.getColumnIndexOrThrow("title")
                val service = cursor.getColumnIndexOrThrow("service")
                val expires = cursor.getColumnIndexOrThrow("expires")
                fun optional(name: String) = cursor.getColumnIndex(name).takeIf { it >= 0 }
                    ?.let { cursor.getString(it) }.orEmpty()
                buildList {
                    while (cursor.moveToNext() && size < 240) {
                        val card = Card(cursor.getString(row), cursor.getString(id),
                            cursor.getString(title).take(160), cursor.getString(service).take(48), cursor.getLong(expires),
                            optional("year"), optional("overview"), optional("hub_icon").toIntOrNull() ?: 0)
                        if (card.row in setOf("new", "trending", "popular", "featured") && card.id.matches(titleId) &&
                            card.title.isNotBlank() && card.service.isNotBlank() && card.expires > now) add(card)
                    }
                }.distinctBy { it.focusKey }
            }.orEmpty()
        }.getOrDefault(emptyList())
    }
}
