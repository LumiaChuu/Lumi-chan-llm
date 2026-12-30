package dev.lumia.lumichan

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import dev.lumia.lumichan.avatar.LumiAvatarExpression
import java.time.ZoneId

/** Home-screen widget: Lumi's face for the time of day plus one line of the day. Tap opens the chat. */
internal object LumiWidgetContent {
    private val lines = listOf(
        "Semangat hari ini ya! Lumi di sini kalau kamu butuh teman ngobrol ♡",
        "Sudah minum air belum? Jangan lupa ya~",
        "Kalau capek, istirahat sebentar. Lumi tunggu kok.",
        "Hari ini ada cerita seru? Ceritain ke Lumi dong!",
        "Lumi lagi lihat bintang-bintang… kamu juga mau?",
        "Pelan-pelan saja, yang penting jalan terus ✨",
        "Ketuk Lumi untuk ngobrol sebentar, yuk~",
    )

    fun lineFor(nowMillis: Long, zone: ZoneId): String {
        val key = LumiSpecialDays.dayKey(nowMillis, zone).toInt()
        return lines[Math.floorMod(key, lines.size)]
    }

    fun expressionFor(nowMillis: Long, zone: ZoneId): LumiAvatarExpression =
        if (LumiDayRhythm.phase(nowMillis, zone) == LumiDayRhythm.Phase.LATE_NIGHT) {
            LumiAvatarExpression.SLEEPY
        } else {
            LumiAvatarExpression.HAPPY
        }
}

class LumiWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        appWidgetIds.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.lumi_widget)
            views.setImageViewResource(R.id.lumi_widget_face, faceResFor(LumiWidgetContent.expressionFor(now, zone)))
            views.setTextViewText(R.id.lumi_widget_line, LumiWidgetContent.lineFor(now, zone))
            views.setOnClickPendingIntent(R.id.lumi_widget_root, open)
            appWidgetManager.updateAppWidget(id, views)
        }
    }
}
