package app.mohur

import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.mohur.core.Account
import app.mohur.core.Category
import app.mohur.core.Channel
import app.mohur.core.Direction
import app.mohur.core.Kind
import app.mohur.core.Money
import app.mohur.core.Txn
import app.mohur.core.localTime
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAccessor
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Black, one gold, and bright solid cards. Gold means "this one": the day on show, the open tab, the main button. */
object Tone {
    val panel = Color(0xFF161618)
    val raised = Color(0xFF2A2A2D)
    val gold = Color(0xFFFFCF3F)
    val gilt = Brush.verticalGradient(listOf(Color(0xFFFFDB6E), Color(0xFFFFA21F)))
    val under = Color(0xFF4FE08D)
    val over = Color(0xFFFFAE5C)
    val alarm = Color(0xFFFF6B61)
    /** Cash, and anything without an account. */
    val plain = Color(0xFFDCDCE2)
    val cards = listOf(0xFFB9A5FF, 0xFF8FD0FF, 0xFF7EE0AD, 0xFFFF9EC4, 0xFFFFB07A, 0xFFD8EE6A, 0xFFFFCF3F).map { Color(it) }
}

/** Letters are white on black, and black on a bright card. */
data class Ink(val main: Color, val soft: Color, val faint: Color, val onCard: Boolean)
val night = Ink(Color.White, Color(0x99EBEBF5), Color(0x4DEBEBF5), false)
val day = Ink(Color.Black, Color(0xA6000000), Color(0x59000000), true)
val LocalInk = compositionLocalOf { night }

@Composable fun OnCard(content: @Composable () -> Unit) = CompositionLocalProvider(LocalInk provides day, content = content)

@OptIn(ExperimentalTextApi::class)
private fun family(round: Float, optical: Float) = FontFamily(listOf(400, 500, 600, 700, 800).map { w ->
    Font(R.font.google_sans_flex, FontWeight(w), FontStyle.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(w), FontVariation.Setting("ROND", round), FontVariation.Setting("opsz", optical)))
})
private val rounded = family(100f, 18f)
private val figures = family(100f, 80f)
private val text = family(0f, 18f)

private fun style(f: FontFamily, size: TextUnit, w: Int, line: Float) = TextStyle(
    fontFamily = f, fontSize = size, fontWeight = FontWeight(w), lineHeight = line.em, fontFeatureSettings = "tnum",
    platformStyle = PlatformTextStyle(includeFontPadding = false), lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)
fun figure(size: TextUnit, weight: Int = 700) = style(figures, size, weight, 1.14f).copy(letterSpacing = (-0.02).em)
fun round(size: Int, weight: Int = 700) = style(rounded, size.sp, weight, 1.28f)
fun plain(size: Int, weight: Int = 400) = style(text, size.sp, weight, 1.32f)

@Composable fun T(
    text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = LocalInk.current.main,
    lines: Int = Int.MAX_VALUE, align: TextAlign? = null, brush: Brush? = null, shrink: Boolean = false,
) = Text(text, modifier, color = if (brush == null) color else Color.Unspecified, style = if (brush == null) style else style.copy(brush = brush), maxLines = lines, overflow = TextOverflow.Ellipsis, textAlign = align,
    // For places that cannot grow when the phone is set to large text.
    autoSize = if (shrink) TextAutoSize.StepBased(style.fontSize * 0.6f, style.fontSize, 0.5.sp) else null)

/** Second line of anything. */
/** A phone on its side, or half a split screen: little height, so nothing may sit on top of what matters. */
@Composable fun isShort() = LocalConfiguration.current.screenHeightDp < 440

@Composable fun Soft(text: String, style: TextStyle = plain(13), modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE, align: TextAlign? = null) = T(text, style, modifier, LocalInk.current.soft, lines, align)

@Composable fun Glyph(@DrawableRes icon: Int, size: Dp = 22.dp, color: Color = LocalInk.current.main, says: String? = null, modifier: Modifier = Modifier) =
    Icon(painterResource(icon), says, modifier.size(size), color)

// Words and pictures for the data

val Category.title get() = when (this) {
    Category.Food -> "Food"; Category.Groceries -> "Groceries"; Category.Travel -> "Travel"; Category.Shopping -> "Shopping"; Category.Bills -> "Bills"; Category.Health -> "Health"
    Category.Entertainment -> "Fun"; Category.Home -> "Home"; Category.Education -> "Learning"; Category.People -> "People"; Category.Other -> "Other"
}
val Category.icon get() = when (this) {
    Category.Food -> R.drawable.ic_restaurant; Category.Groceries -> R.drawable.ic_shopping_basket; Category.Travel -> R.drawable.ic_directions_car; Category.Shopping -> R.drawable.ic_local_mall
    Category.Bills -> R.drawable.ic_bolt; Category.Health -> R.drawable.ic_health_cross; Category.Entertainment -> R.drawable.ic_play_arrow; Category.Home -> R.drawable.ic_home
    Category.Education -> R.drawable.ic_menu_book; Category.People -> R.drawable.ic_group; Category.Other -> R.drawable.ic_grid_view
}
/** Every category colour is light enough for black letters on it. */
val Category.color get() = Color(when (this) {
    Category.Food -> 0xFFFFA25C; Category.Groceries -> 0xFF7EE0AD; Category.Travel -> 0xFF8FD0FF; Category.Shopping -> 0xFFFF9EC4; Category.Bills -> 0xFFB9A5FF; Category.Health -> 0xFFFF8D8D
    Category.Entertainment -> 0xFFD8EE6A; Category.Home -> 0xFFE6BC92; Category.Education -> 0xFF9FB6FF; Category.People -> 0xFF6FE0D2; Category.Other -> 0xFFDCDCE2
})
val Kind.title get() = when (this) { Kind.Spending -> "Spending"; Kind.Income -> "Money in"; Kind.Refund -> "Money back"; Kind.Transfer -> "Moved, not spent"; Kind.Investment -> "Invested" }
val Kind.icon get() = when (this) {
    Kind.Spending -> R.drawable.ic_arrow_outward; Kind.Income -> R.drawable.ic_south_west; Kind.Refund -> R.drawable.ic_undo; Kind.Transfer -> R.drawable.ic_swap_horiz; Kind.Investment -> R.drawable.ic_trending_up
}
val Channel.title get() = when (this) { Channel.Sms -> "SMS"; Channel.Email -> "Email"; Channel.Notification -> "App alert"; Channel.Manual -> "Added by you" }

/** "HDFC Bank ··4819" */
val Account.title get() = hints.firstOrNull { it.isNumber }?.let { "$name ··${it.tail.takeLast(4)}" } ?: name

private val formats = ConcurrentHashMap<String, DateTimeFormatter>()
/** Dates the way the phone's own language writes them. The pattern only says which parts to show. */
fun TemporalAccessor.say(parts: String): String {
    val here = Locale.getDefault()
    return formats.getOrPut("$here $parts") { DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(here, parts), here) }.format(this)
}
fun Long.say(parts: String) = localTime().say(parts)
fun count(n: Int, one: String) = "${Money.split(n * 100L).first} $one${if (n == 1) "" else "s"}"
fun LocalDate.isThisYear() = year == LocalDate.now().year

// Small pieces

/** Large rupee figure that stands still. [Rolling] is the one that moves. */
@Composable fun Amount(paise: Long, size: Int = 52, currency: String = "INR") {
    val (whole, part) = Money.split(paise); val soft = LocalInk.current.soft
    Row(Modifier.fit().clearAndSetSemantics { contentDescription = Money.text(paise, currency) }) {
        T((if (paise < 0) "−" else "") + if (currency == "INR") "₹" else "$currency ", figure((size * 0.62f).sp, 600), Modifier.alignByBaseline(), soft, 1)
        T(whole, figure(size.sp), Modifier.alignByBaseline().padding(start = (size * 0.03f).dp), lines = 1)
        if (part != "00") T(".$part", figure((size * 0.5f).sp, 600), Modifier.alignByBaseline(), soft, 1)
    }
}

/** The logo: two arches that make an m, on a 626 by 516 field. [drawn] runs from nothing to all of it. */
@Composable fun Mark(size: Dp, modifier: Modifier = Modifier, drawn: Float = 1f) = Canvas(modifier.size(size, size * (516f / 626f))) {
    if (drawn <= 0f) return@Canvas
    val u = this.size.width / 626f; val pen = Stroke(138 * u, cap = StrokeCap.Round)
    fun arch(from: Float, to: Float, legs: Boolean): Path {
        val whole = Path().apply {
            moveTo(from * u, 447 * u); lineTo(from * u, 191 * u)
            arcTo(Rect(Offset(from * u, 69 * u), Size((to - from) * u, 244 * u)), 180f, 180f, false)
            if (legs) lineTo(to * u, 447 * u)
        }
        if (drawn >= 1f) return whole
        val m = PathMeasure().apply { setPath(whole, false) }
        return Path().also { m.getSegment(0f, m.length * drawn, it, true) }
    }
    drawPath(arch(69f, 313f, false), SolidColor(Tone.cards[0]), style = pen)
    drawPath(arch(313f, 557f, true), Tone.gilt, style = pen)
}

fun Modifier.panel(radius: Int = 28, color: Color = Tone.panel) = clip(RoundedCornerShape(radius.dp)).background(color)

/** Round symbol: tinted on black, dark on a coloured card. */
@Composable fun Dot(@DrawableRes icon: Int, color: Color, size: Dp = 40.dp, onCard: Boolean = LocalInk.current.onCard) =
    Box(Modifier.size(size).background(if (onCard) Color.White.copy(alpha = 0.42f) else color.copy(alpha = 0.18f), CircleShape), Alignment.Center) {
        Glyph(icon, size * 0.52f, if (onCard) Color.Black else color)
    }

@Composable fun TxnIcon(t: Txn, size: Dp = 40.dp) = Dot(
    if (t.kind == Kind.Spending) t.category.icon else t.kind.icon,
    when (t.kind) { Kind.Spending, Kind.Refund -> t.category.color; Kind.Income -> Tone.under; else -> Tone.plain }, size,
)

/** [account] is what the second line says. Without one the account is already named above, so the category stands there. */
@Composable fun TxnRow(t: Txn, account: Account? = null, showsDate: Boolean = false, modifier: Modifier = Modifier) {
    val ink = LocalInk.current
    Row(modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        TxnIcon(t)
        Column(Modifier.weight(1f)) {
            T(t.merchant, plain(17, 600), lines = 1)
            Soft(account?.title ?: if (!ink.onCard && t.accountId == null && t.sources.isEmpty()) "Cash" else if (t.kind == Kind.Spending) t.category.title else t.kind.title, lines = 1)
        }
        Column(horizontalAlignment = Alignment.End) {
            val color = when { ink.onCard || t.kind == Kind.Spending -> ink.main; t.kind == Kind.Income || t.kind == Kind.Refund -> Tone.under; else -> ink.soft }
            T((if (t.direction == Direction.Credit) "+" else "") + Money.text(t.amount, t.currency), round(17), color = color, lines = 1)
            if (t.refunded > 0) T("${Money.text(t.refunded)} back", plain(13), color = if (ink.onCard) ink.main else Tone.under)
            else Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                if (t.review != null) Box(Modifier.size(6.dp).background(if (ink.onCard) Color.Black else Tone.gold, CircleShape).semantics { contentDescription = "Needs sorting" })
                Soft(t.date.say(if (showsDate) "dMMM" else "jmm"))
            }
        }
    }
}

/** Main action: gold, one per screen. */
@Composable fun MainButton(title: String, modifier: Modifier = Modifier, on: Boolean = true, action: () -> Unit) =
    T(title, round(17), modifier.fillMaxWidth().press(on, round = true, action = action).background(if (on) Tone.gold else Tone.raised).padding(vertical = 17.dp, horizontal = 16.dp), if (on) Color.Black else night.soft, 1, TextAlign.Center, shrink = true)

@Composable fun QuietButton(title: String, modifier: Modifier = Modifier, action: () -> Unit) =
    T(title, round(17), modifier.fillMaxWidth().press(round = true, action = action).background(Tone.raised).padding(vertical = 17.dp, horizontal = 16.dp), Color.White, 1, TextAlign.Center, shrink = true)
