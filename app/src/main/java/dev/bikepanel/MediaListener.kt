package dev.bikepanel

import android.app.Notification
import android.graphics.Bitmap
import android.graphics.Canvas
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Base64
import java.io.ByteArrayOutputStream

/**
 * Android only lets an app see other apps' music sessions and notifications if the user turns it
 * on as a "notification listener". We use that for two things:
 *  - music: the media sessions of Spotify, YouTube Music, etc. (read in MainActivity)
 *  - navigation: Google Maps posts the next turn as an ongoing notification while it navigates.
 *    We read the distance, the instruction, the arrow picture and the ETA line from it.
 */
class MediaListener : NotificationListenerService() {

    override fun onListenerConnected() {
        runCatching { activeNotifications?.forEach { onNotificationPosted(it) } }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != MAPS) return
        val n = sbn.notification
        // Google Maps' navigation notification is ongoing; skip its other notifications.
        if (n.flags and Notification.FLAG_ONGOING_EVENT == 0) return
        val ex = n.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val sub = ex.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return

        // One of title/text is the distance ("350 m"), the other the instruction.
        val (dist, instruction) = when {
            DIST.matches(title) -> title to text
            DIST.matches(text) -> text to title
            else -> {
                val m = DIST_IN.find(title)
                if (m != null) m.value to title.removeRange(m.range).trim(' ', '-', '·') .ifEmpty { text }
                else "" to listOf(title, text).filter { it.isNotEmpty() }.joinToString(" · ")
            }
        }

        // Sub text looks like "14 min · 6.8 km · 17:58 ETA" (order and wording vary by language).
        var left = ""; var total = ""; var eta = ""
        sub.split('·', '•').map { it.trim() }.forEach { part ->
            when {
                part.contains("ETA", true) || TIME.containsMatchIn(part) && !part.contains("min") ->
                    eta = TIME.find(part)?.value ?: part
                DIST.matches(part) -> total = part
                part.contains("min", true) || part.contains("hr", true) || part.contains(" h", true) -> left = part
            }
        }

        val icon = runCatching {
            n.getLargeIcon()?.loadDrawable(this)?.let { d ->
                val bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
                d.setBounds(0, 0, 96, 96); d.draw(Canvas(bmp))
                dataUrl(bmp)
            }
        }.getOrNull()

        Nav.state = Nav.State(dist, instruction, icon, eta, left, total, System.currentTimeMillis())
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName == MAPS && sbn.notification.flags and Notification.FLAG_ONGOING_EVENT != 0) Nav.state = null
    }

    companion object {
        const val MAPS = "com.google.android.apps.maps"
        private val DIST = Regex("""^[\d.,]+\s?(m|km|ft|mi|yd|metres?|meters?|miles?|feet)$""", RegexOption.IGNORE_CASE)
        private val DIST_IN = Regex("""[\d.,]+\s?(m|km|ft|mi|yd)\b""", RegexOption.IGNORE_CASE)
        private val TIME = Regex("""\d{1,2}:\d{2}(\s?[AaPp][Mm])?""")

        fun dataUrl(bmp: Bitmap): String {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }
    }
}

/** Latest Google Maps navigation step, shared with the activity. */
object Nav {
    data class State(
        val dist: String, val instruction: String, val icon: String?,
        val eta: String, val left: String, val total: String, val at: Long
    )
    @Volatile var state: State? = null
}
