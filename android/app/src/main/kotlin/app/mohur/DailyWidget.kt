package app.mohur

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.widget.RemoteViews
import app.mohur.core.DailySpend
import app.mohur.core.Money
import app.mohur.core.startMillis
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** What was spent today, or what is left of the limit, next to the last seven days. Drawn as one picture, so it looks like the app. */
class DailyWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) { for (id in ids) show(context, manager, id); atMidnight(context) }
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = show(context, manager, id)

    companion object {
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            for (id in manager.getAppWidgetIds(ComponentName(context, DailyWidget::class.java))) show(context, manager, id)
        }

        /** So "today" starts again from zero on time. */
        private fun atMidnight(context: Context) {
            val again = Intent(context, DailyWidget::class.java).setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, DailyWidget::class.java)))
            context.getSystemService(AlarmManager::class.java)
                .set(AlarmManager.RTC, LocalDate.now().plusDays(1).startMillis() + 1000, PendingIntent.getBroadcast(context, 0, again, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }

        private fun show(context: Context, manager: AppWidgetManager, id: Int) {
            val o = manager.getAppWidgetOptions(id)
            val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 160).coerceIn(110, 420); val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 160).coerceIn(90, 260)
            val views = RemoteViews(context.packageName, R.layout.daily_widget)
            val spend = Store.daily(context); val today = LocalDate.now()
            views.setImageViewBitmap(R.id.picture, picture(context, w, h, spend, today))
            views.setContentDescription(R.id.picture, spend?.let { headline(it, today).let { (title, paise) -> "$title, ${Money.rounded(paise)}" } } ?: "Daily spending. Open Mohur once to fill this in.")
            views.setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            manager.updateAppWidget(id, views)
        }

        private fun headline(s: DailySpend, today: LocalDate): Pair<String, Long> {
            val a = s.allowance(today) ?: return "Today" to s.spent(today)
            return if (a.left < 0) "Over today" to -a.left else "Left today" to a.left
        }

        /** [w] and [h] are in dp. */
        fun picture(context: Context, w: Int, h: Int, spend: DailySpend?, today: LocalDate): Bitmap {
            val d = context.resources.displayMetrics.density
            val out = Bitmap.createBitmap((w * d).toInt(), (h * d).toInt(), Bitmap.Config.ARGB_8888); val c = Canvas(out); c.scale(d, d)
            val soft = 0x99EBEBF5.toInt(); val font = context.resources.getFont(R.font.google_sans_flex)
            fun pen(size: Float, weight: Int, color: Int = -1, right: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.create(font, Typeface.NORMAL); fontVariationSettings = "'wght' $weight, 'ROND' 100, 'opsz' ${max(18f, size)}"; fontFeatureSettings = "tnum"
                textSize = size; this.color = color; if (right) textAlign = Paint.Align.RIGHT
            }
            /** Smaller until it fits. */
            fun write(s: String, x: Float, y: Float, p: Paint, room: Float) { val wide = p.measureText(s); if (wide > room) p.textSize *= room / wide; c.drawText(s, x, y, p) }

            val pad = 16f; val wide = w >= 250; val left = pad; val inner = w - 2 * pad
            if (spend == null) {
                write("Daily spending", left, pad + 16, pen(17f, 700), inner); write("Open Mohur once to fill this in.", left, pad + 38, pen(13f, 500, soft), inner)
                return out
            }
            val (title, paise) = headline(spend, today); val a = spend.allowance(today)
            val column = if (wide) (inner - 22) / 2 else inner; val size = if (wide) 42f else min(38f, h * 0.24f)
            write(title, left, pad + 13, pen(15f, 600, soft), column)
            write(Money.rounded(paise), left, pad + 17 + size * 0.92f, pen(size, 700, if ((a?.left ?: 0) < 0) 0xFFFFAE5C.toInt() else -1).apply { letterSpacing = -0.02f }, column)
            if (wide) {
                val lines = if (a != null) listOf("Spent of ${Money.rounded(a.share)}" to a.spent, (if (a.monthLeft < 0) "Over this month" else "Left this month") to abs(a.monthLeft))
                else listOf("Yesterday" to spend.spent(today.minusDays(1)), today.say("MMMM") to spend.month(today))
                lines.forEachIndexed { i, (name, sum) ->
                    val y = h - pad - 4 - (1 - i) * 21f
                    // One row high, there is no room for both under the big figure.
                    if (y - 16 < pad + 17 + size) return@forEachIndexed
                    val value = pen(13f, 700, right = true); val shown = Money.rounded(sum)
                    c.drawText(shown, left + column, y, value); write(name, left, y, pen(13f, 500, soft), column - value.measureText(shown) - 6)
                }
            }
            // The week
            val week = spend.last(7, today); val heights = DailySpend.heights(week.map { it.paise })
            val x0 = if (wide) left + column + 22 else left; val top = if (wide) pad else pad + 17 + size + 14; val bottom = h - pad - 17; val gap = 6f; val bar = (w - pad - x0 - 6 * gap) / 7
            if (bottom - top < 14) return out
            week.forEachIndexed { i, day ->
                val x = x0 + i * (bar + gap); val now = i == 6; val tall = if (day.paise <= 0) 3f else max(6f, (bottom - top) * heights[i].toFloat())
                val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2A2A2D.toInt(); if (now) shader = LinearGradient(0f, bottom - tall, 0f, bottom, 0xFFFFDB6E.toInt(), 0xFFFFA21F.toInt(), Shader.TileMode.CLAMP) }
                val r = min(bar * 0.36f, tall / 2); c.drawRoundRect(x, bottom - tall, x + bar, bottom, r, r, fill)
                c.drawText(LocalDate.ofEpochDay(day.day).say("EEEEE"), x + bar / 2, h - pad - 1, pen(11f, 700, if (now) -1 else soft).apply { textAlign = Paint.Align.CENTER })
            }
            return out
        }
    }
}
