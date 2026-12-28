package app.mohur

import app.mohur.core.Account
import app.mohur.core.Category
import app.mohur.core.DailySpend
import app.mohur.core.Direction
import app.mohur.core.Habit
import app.mohur.core.Kind
import app.mohur.core.Ledger
import app.mohur.core.Money
import app.mohur.core.Review
import app.mohur.core.Txn
import app.mohur.core.localDate
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

class MonthStats(val id: YearMonth, val spent: Long, val income: Long, val moved: Long, val invested: Long, val categories: List<Pair<Category, Long>>, /** Running total at the end of each day, index 0 is the 1st. */ val running: List<Long>)

class DayGroup(val id: LocalDate, val txns: List<Txn>) { val spent = txns.sumOf { it.spent } }

/** One thing to ask the user. Payments to the same payee are asked about once. */
class Question(val id: String, val kind: Review, val txn: Txn, val count: Int, val total: Long, val habit: Habit? = null)

/** What the screens read. Made again from the ledger whenever it changes, away from the main thread. */
class Book(
    val ledger: Ledger = Ledger(),
    val ready: Boolean = false,
    val days: List<DayGroup> = emptyList(),
    val months: List<MonthStats> = emptyList(),
    /** What was spent on each day that had a payment. */
    val daily: Map<LocalDate, Long> = emptyMap(),
    /** The same sums the widget reads, so both always show the same number. */
    val spend: DailySpend = DailySpend(),
    val questions: List<Question> = emptyList(),
    /** Busiest first. The place in this list picks the card colour, so it is the same on every screen. */
    val accounts: List<Account> = emptyList(),
) {
    val isEmpty get() = ledger.txns.isEmpty()
    fun color(account: String?) = accounts.indexOfFirst { it.id == account }.let { if (it < 0) Tone.plain else Tone.cards[it % Tone.cards.size] }
    fun month(id: YearMonth?) = months.firstOrNull { it.id == id } ?: months.firstOrNull()
    fun before(m: MonthStats) = months.getOrNull(months.indexOf(m) + 1)
    fun txns(month: YearMonth) = days.filter { YearMonth.from(it.id) == month }.flatMap { it.txns }
    fun spentThisMonth(account: String) = txns(YearMonth.now()).filter { it.accountId == account }.sumOf { it.spent }

    /** Everything, in a file any spreadsheet opens. */
    fun csv(): String {
        // A leading = + - @ would run as a formula in a spreadsheet.
        fun q(s: String) = "\"" + (if (s.firstOrNull() in setOf('=', '+', '-', '@')) "'$s" else s).replace("\"", "\"\"") + "\""
        val rows = days.flatMap { it.txns }.map { t ->
            listOf(
                Instant.ofEpochMilli(t.date).toString(), q(t.merchant), (if (t.direction == Direction.Debit) "-" else "") + "${t.amount / 100}." + "${t.amount % 100}".padStart(2, '0'), t.currency,
                t.kind.name.lowercase(), if (t.kind == Kind.Spending) t.category.name.lowercase() else "", q(ledger.account(t.accountId)?.title ?: ""), t.reference ?: "", q(t.note),
            ).joinToString(",")
        }
        return (listOf("Date,Payee,Amount,Currency,Type,Category,Account,Reference,Note") + rows).joinToString("\n")
    }

    companion object {
        fun of(l: Ledger, now: Long): Book {
            val today = now.localDate()
            val sorted = l.txns.sortedByDescending { it.date }
            val days = sorted.groupBy { it.date.localDate() }.map { (d, t) -> DayGroup(d, t) }.sortedByDescending { it.id }
            val uses = sorted.groupingBy { it.accountId }.eachCount()
            return Book(l, true, days, days.groupBy { YearMonth.from(it.id) }.map { (m, d) -> month(m, d, today) }, days.associate { it.id to it.spent }, l.daily(now), questions(l, sorted, now), l.accounts.sortedByDescending { uses[it.id] ?: 0 })
        }

        private fun month(id: YearMonth, days: List<DayGroup>, today: LocalDate): MonthStats {
            val rows = days.flatMap { it.txns }.filter { it.isRupees }
            val perDay = LongArray(id.lengthOfMonth()); for (d in days) perDay[d.id.dayOfMonth - 1] = d.spent
            val last = if (id == YearMonth.from(today)) today.dayOfMonth else id.lengthOfMonth()
            fun out(kind: Kind) = rows.filter { it.kind == kind && it.direction == Direction.Debit }.sumOf { it.amount }
            return MonthStats(
                id, rows.sumOf { it.spent }, rows.filter { it.kind == Kind.Income }.sumOf { it.amount }, out(Kind.Transfer), out(Kind.Investment),
                rows.groupBy { it.category }.map { (c, t) -> c to t.sumOf { it.spent } }.filter { it.second > 0 }.sortedByDescending { it.second },
                perDay.take(last).runningReduce(Long::plus),
            )
        }

        private fun questions(l: Ledger, sorted: List<Txn>, now: Long): List<Question> {
            val groups = LinkedHashMap<String, MutableList<Txn>>()
            for (t in sorted) if (t.review != null) groups.getOrPut(if (t.review == Review.Category && t.merchantKey.isNotEmpty()) "to ${t.merchantKey}" else t.id) { mutableListOf() } += t
            // The answers that change the most money come first.
            val asked = groups.values.map { g -> Question(g[0].id, g[0].review!!, g[0], g.size, g.sumOf { it.amount }, if (g[0].review == Review.Category) Habit.of(g) else null) }.sortedByDescending { it.total }
            // These change what is left for today, so they come before the rest.
            return l.paybacks(now).map { Question(it.id, Review.Payback, it, 1, it.amount) } + asked
        }
    }
}

val Habit.line: String get() {
    val often = when (part) { Habit.Part.Morning -> "mornings"; Habit.Part.Afternoon -> "afternoons"; Habit.Part.Evening -> "evenings"; Habit.Part.Night -> "nights"; null -> "" }
    val sum = usual ?: return "Mostly $often"
    return "Usually ${Money.rounded(sum)}" + if (part == null) "" else ", mostly $often"
}
