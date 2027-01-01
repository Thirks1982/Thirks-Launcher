package dev.thirks.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class CompanionCard(
    val kind: String, val token: String, val title: String, val detail: String,
    val progress: Int?, val end: Long, val extraDetail: String = ""
) {
    val key get() = "companion:$kind:$token"

    fun intent() = Intent("$iptv.OPEN_LAUNCHER_DISCOVERY")
        .setComponent(ComponentName(iptv, "$iptv.MainActivity"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra("extra_kind", kind).putExtra("extra_token", token)

    companion object {
        private const val iptv = "com.thirks.iptv"

        fun read(context: Context): List<CompanionCard> = runCatching {
            val uri = DiscoveryShelf.uri
            if (context.packageManager.resolveContentProvider(uri.authority!!, 0)?.packageName != iptv)
                return emptyList()
            val now = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            val clock = DateTimeFormatter.ofPattern("HH:mm")
            val cards = mutableListOf<CompanionCard>()
            fun query(version: String) = context.contentResolver.query(uri, null, version, null, null)
            val detailed = runCatching { query("extras_v2") }.getOrNull()
            val cursor = if (detailed != null && detailed.getColumnIndex("detail") >= 0) detailed else {
                detailed?.close()
                query("extras_v1")
            }
            cursor?.use { c ->
                if (c.getColumnIndex("kind") < 0) return@use
                val detailsColumn = c.getColumnIndex("detail")
                fun field(name: String) = c.getString(c.getColumnIndexOrThrow(name)).orEmpty()
                fun millis(name: String) = c.getLong(c.getColumnIndexOrThrow(name))
                while (cards.size < 46 && c.moveToNext()) {
                    val kind = field("kind")
                    val token = field("token")
                    val title = field("label")
                    if (token.isBlank() || title.isBlank()) continue
                    when (kind) {
                        "resume" -> {
                            val pos = millis("position")
                            val duration = millis("duration")
                            if (pos <= 0 || pos >= duration) continue
                            val percent = (100.0 * pos / duration).toInt().coerceIn(1, 99)
                            val minutes = (duration - pos - 1) / 60000 + 1
                            val episode = field("subtitle").takeIf { it.isNotBlank() && !title.contains(it, true) }
                            val detail = listOfNotNull(episode, "$minutes min left").joinToString("  ·  ")
                            cards += CompanionCard(kind, token, title, detail, percent, Long.MAX_VALUE)
                        }
                        "sport" -> {
                            val start = millis("start")
                            val end = millis("end")
                            val local = Instant.ofEpochMilli(start).atZone(zone)
                            if (local.toLocalDate() != today || end <= now || end <= start) continue
                            val time = if (now >= start) "LIVE" else clock.format(local)
                            val detail = listOf(time, field("subtitle")).filter { it.isNotBlank() }.joinToString("   ·   ")
                            val extra = if (detailsColumn >= 0) c.getString(detailsColumn).orEmpty() else ""
                            cards += CompanionCard(kind, token, title, detail, null, end, extra)
                        }
                        "watchlist" -> {
                            if (detailsColumn < 0) continue
                            cards += CompanionCard(kind, token, title, field("subtitle"), null, Long.MAX_VALUE)
                        }
                    }
                }
            }
            cards
        }.getOrDefault(emptyList())
    }
}
