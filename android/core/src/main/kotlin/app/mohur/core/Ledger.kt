package app.mohur.core

import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

sealed interface Outcome {
    data class Added(val id: String) : Outcome
    data class Merged(val id: String) : Outcome
    data object AlreadySeen : Outcome
    data class Ignored(val why: IgnoreReason) : Outcome
    data object Unreadable : Outcome
}

data class ImportSummary(val read: Int = 0, val added: Int = 0, val merged: Int = 0, val alreadySeen: Int = 0, val ignored: Int = 0, val unreadable: Int = 0)

/** A stretch where the bank's own balance moved by money we never saw. Positive: money arrived unseen. */
data class BalanceGap(val from: Long, val to: Long, val amount: Long)

/** A deleted payment's text, by its print only, so reading the inbox again doesn't bring it back. */
@Serializable
data class Gone(val messageId: String?, val fingerprint: Long, val receivedAt: Long)

/** What is on disk. */
@Serializable
data class LedgerFile(
    val txns: List<Txn> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val rules: Map<String, Rule> = emptyMap(),
    val log: List<LogEntry> = emptyList(),
    val gone: List<Gone> = emptyList(),
    val picked: Set<String> = emptySet(),
    val budget: Budget? = null,
    val isSample: Boolean = false,
    val readBy: Int = 1,
)

/**
 * The whole book. Work on a [copy] and publish that, so the screens never see one half changed.
 * One owner mutates it, so two alerts can never race past the duplicate check.
 */
class Ledger private constructor(
    private var rows: MutableList<Txn>,
    private var cards: MutableList<Account>,
    private var answers: MutableMap<String, Rule>,
    private var arrivals: MutableList<LogEntry>,
    private var gone: MutableList<Gone>,
    /** Sender codes the user added because their bank isn't in [Senders]. */
    var picked: Set<String>,
    /** The monthly limit, once one is set. */
    var budget: Budget?,
    var isSample: Boolean,
    private var readBy: Int,
) {
    constructor() : this(mutableListOf(), mutableListOf(), mutableMapOf(), mutableListOf(), mutableListOf(), emptySet(), null, false, READER)
    constructor(f: LedgerFile) : this(f.txns.toMutableList(), f.accounts.toMutableList(), f.rules.toMutableMap(), f.log.toMutableList(), f.gone.toMutableList(), f.picked, f.budget, f.isSample, f.readBy)

    val txns: List<Txn> get() = rows
    val accounts: List<Account> get() = cards
    val rules: Map<String, Rule> get() = answers
    val log: List<LogEntry> get() = arrivals

    /** Ignore SMS from anyone but [Senders]. */
    var onlyBanks = false

    private val byReference = HashMap<String, MutableList<Int>>()
    private val byAmount = HashMap<Long, MutableList<Int>>()
    private val byPrint = HashMap<Long, MutableList<Int>>()
    private val seenIds = HashSet<String>()

    init { reindex() }

    fun file() = LedgerFile(rows.toList(), cards.toList(), answers.toMap(), arrivals.toList(), gone.toList(), picked, budget, isSample, readBy)
    fun copy() = Ledger(file()).also { it.onlyBanks = onlyBanks }

    // Reading alerts

    /** Oldest first, so a refund always finds the payment it belongs to. */
    fun ingest(alerts: List<RawAlert>, read: (RawAlert) -> ParseResult = Parser::parse) = ingest(alerts, true, read)

    private fun ingest(alerts: List<RawAlert>, matching: Boolean, read: (RawAlert) -> ParseResult): ImportSummary {
        var sum = ImportSummary()
        for (a in alerts.sortedBy { it.receivedAt }) {
            val outcome = if (matching) ingest(a, read = read) else take(a, a.receivedAt, read)
            sum = when (outcome) {
                is Outcome.Added -> sum.copy(added = sum.added + 1)
                is Outcome.Merged -> sum.copy(merged = sum.merged + 1)
                Outcome.AlreadySeen -> sum.copy(alreadySeen = sum.alreadySeen + 1)
                is Outcome.Ignored -> sum.copy(ignored = sum.ignored + 1)
                Outcome.Unreadable -> sum.copy(unreadable = sum.unreadable + 1)
            }.copy(read = sum.read + 1)
        }
        return sum
    }

    fun ingest(alert: RawAlert, now: Long = alert.receivedAt, read: (RawAlert) -> ParseResult = Parser::parse): Outcome {
        val outcome = take(alert, now, read)
        if (outcome is Outcome.Added) matchShare(index(outcome.id))
        return outcome
    }

    private fun take(alert: RawAlert, now: Long, read: (RawAlert) -> ParseResult): Outcome {
        val print = fingerprint(alert.text)
        if (isRedelivery(alert, print)) return Outcome.AlreadySeen
        // Not noted anywhere: who else texts the user is nobody's business.
        if (alert.channel == Channel.Sms && onlyBanks && !Senders.accepts(alert, picked)) return Outcome.Ignored(IgnoreReason.OtherSender)

        return when (val result = read(alert)) {
            is ParseResult.Ignored -> { note(alert, result.why.words, now); Outcome.Ignored(result.why) }
            ParseResult.Unreadable -> { note(alert, "Could not read", now, keepText = true); Outcome.Unreadable }
            is ParseResult.Money -> {
                // A text only names other people's banks when it comes from one that isn't listed.
                val p = Banks.code(alert.sender)?.takeIf { it in picked }?.let { result.parsed.copy(bank = it) } ?: result.parsed
                val source = Source(alert.id, print, alert.channel, alert.origin, alert.receivedAt, alert.sender, alert.text)
                val account = resolveAccount(p)
                val same = match(p, account, source)
                if (same != null) {
                    merge(p, account, source, same)
                    note(alert, "Matched a payment already saved", now)
                    return Outcome.Merged(rows[same].id)
                }
                val i = insert(p, account, source)
                if (p.isRefund || rows[i].kind == Kind.Income) linkRefund(i)
                linkOwnTransfer(i)
                note(alert, "Saved", now)
                Outcome.Added(rows[i].id)
            }
        }
    }

    /** The same message handed over twice: caught as it arrived, then found again in the inbox. */
    private fun isRedelivery(a: RawAlert, print: Long): Boolean {
        if (a.id != null && a.id in seenIds) return true
        for (i in byPrint[print].orEmpty()) {
            val sources = rows[i].sources
            for ((j, s) in sources.withIndex()) {
                if (s.fingerprint != print || (a.id != null && s.messageId != null)) continue
                // Two routes can stamp one text a little apart. Only the inbox gives message ids.
                val sameRoute = s.origin == a.origin && (s.messageId == null) == (a.id == null)
                if (abs(a.receivedAt - s.receivedAt) > if (sameRoute) 15_000 else 600_000) continue
                // Claim it, so a second genuine message with the same words is not swallowed too.
                if (a.id != null) { rows[i] = rows[i].copy(sources = sources.toMutableList().also { it[j] = s.copy(messageId = a.id) }); seenIds += a.id }
                return true
            }
        }
        val g = gone.indexOfFirst { it.fingerprint == print && (a.id == null || it.messageId == null) && abs(a.receivedAt - it.receivedAt) <= 600_000 }
        if (g < 0) return false
        if (a.id != null) { gone[g] = gone[g].copy(messageId = a.id); seenIds += a.id }
        return true
    }

    /** Payments erased earlier come back; anything saved since then stays. */
    fun bringBack(erased: Ledger): Ledger {
        val all = erased.copy().also { it.onlyBanks = onlyBanks }
        all.rows += rows.filter { it.sources.isEmpty() }
        all.gone += gone
        all.picked += picked
        all.reindex()
        for (s in rows.flatMap { it.sources }) all.ingest(s.alert())
        budget?.let { b ->
            // The same account has a new identity after an erase, so it is found again by its number.
            val mine = account(b.account)
            val now = mine?.let { a -> all.cards.firstOrNull { c -> c.id == a.id || c.bank == a.bank && c.hints.any { h -> a.hints.any(h::matches) } }?.id }
            if (mine == null || now != null) all.budget = b.copy(account = now)
        }
        all.arrivals = (arrivals + erased.arrivals).take(200).toMutableList()
        return all
    }

    /** True when the saved texts should be read again because the parser learned something. */
    val isStale get() = readBy < READER

    /** Reads the saved texts again, together with [older] ones that were not read before. What the user decided stays. */
    fun reread(older: List<RawAlert> = emptyList(), read: (RawAlert) -> ParseResult = Parser::parse): Ledger {
        val new = Ledger()
        new.isSample = isSample; new.answers = answers.toMutableMap(); new.budget = budget; new.cards = cards.toMutableList(); new.onlyBanks = onlyBanks
        new.gone = gone.toMutableList(); new.picked = picked; new.reindex()
        new.ingest(rows.flatMap { t -> t.sources.map { it.alert() } } + older, matching = false, read)
        new.arrivals = arrivals.toMutableList()
        fun name(s: Source) = s.messageId ?: "${s.fingerprint}@${s.receivedAt}"
        val old = HashMap<String, Txn>()
        for (t in rows) for (s in t.sources) old.putIfAbsent(name(s), t)
        val now = HashMap<String, Int>()
        val links = mutableListOf<Pair<Int, String>>()
        for (i in new.rows.indices) {
            val was = new.rows[i].sources.firstNotNullOfOrNull { old[name(it)] } ?: continue
            now[was.id] = i
            if (was.edited) {
                // The user says what a payback was for, so a link found again doesn't count.
                if (new.rows[i].kind != was.kind || was.kind == Kind.Refund) new.unlink(i)
                new.change(i) { it.copy(kind = was.kind, category = was.category, edited = true) }
            }
            if (was.kind == Kind.Refund && new.rows[i].kind == Kind.Refund && new.rows[i].linkedId == null && was.linkedId != null) links += i to was.linkedId
            // The user looked up the rupee figure of a foreign spend.
            if (was.currency != new.rows[i].currency) new.change(i) { it.copy(amount = was.amount, currency = was.currency) }
            new.change(i) { it.copy(note = was.note, accountId = it.accountId ?: was.accountId) }
            // A transfer the user already confirmed is not asked about again.
            if (was.review == null && (new.rows[i].review != Review.PossibleTransfer || was.kind == Kind.Transfer)) new.change(i) { it.copy(review = null) }
        }
        for (t in rows.filter { it.sources.isEmpty() }) { now[t.id] = new.rows.size; new.rows += t.copy(refunded = 0) }
        for ((i, payment) in links) now[payment]?.let { new.link(i, it) }
        // Last, because what the user said about a sender decides whether to guess for them.
        for (i in new.rows.indices.sortedBy { new.rows[it].date }) new.matchShare(i)
        val used = new.rows.mapNotNullTo(HashSet()) { it.accountId }
        new.cards.removeAll { it.id !in used }
        new.reindex()
        return new
    }

    // Accounts

    private fun resolveAccount(p: Parsed): String? {
        val hint = p.hint ?: return cards.filter { it.bank == p.bank && p.bank != null }.singleOrNull()?.id
        val wanted = listOfNotNull(hint, p.alias)
        val found = cards.indices.filter { i ->
            (p.bank == null || cards[i].bank == null || cards[i].bank == p.bank) && cards[i].hints.any { h -> wanted.any(h::matches) }
        }
        if (found.size > 1) return null
        found.firstOrNull()?.let { i ->
            val hints = cards[i].hints.toMutableList()
            for (w in wanted) {
                val j = hints.indexOfFirst { it.matches(w) }
                if (j < 0) hints += w else if (w.tail.length > hints[j].tail.length) hints[j] = w
            }
            val a = cards[i]
            cards[i] = a.copy(hints = hints, bank = a.bank ?: p.bank, isCreditCard = a.isCreditCard || p.isCreditCard && hints.all { it.isCard })
            return a.id
        }
        // A UPI app naming no bank is not enough to invent an account.
        val bank = p.bank ?: return null
        // "Rs.50 cashback in your Shop wallet" is not a wallet the user keeps money in.
        if (hint == AccountHint.wallet && p.balance == null && p.direction == Direction.Credit) return null
        val name = when (hint) { AccountHint.prepaid -> "$bank prepaid card"; AccountHint.wallet -> "$bank wallet"; else -> bank }
        return Account(newId(), bank, name, p.isCreditCard, wanted).also { cards += it }.id
    }

    // Duplicates

    /**
     * Reference + account + direction. Without a reference, only alerts from *different* channels may merge,
     * so two ₹20 teas stay two teas, and both legs of an own transfer survive.
     */
    private fun match(p: Parsed, account: String?, source: Source): Int? {
        fun compatible(t: Txn) = t.direction == p.direction && t.currency == p.currency && (t.accountId == null || account == null || t.accountId == account)
        if (p.reference != null) byReference[p.reference]?.firstOrNull { compatible(rows[it]) && rows[it].amount == p.amount }?.let { return it }
        return byAmount[p.amount].orEmpty().filter { i ->
            val t = rows[i]
            if (!compatible(t) || (t.reference != null && p.reference != null) || t.sources.isEmpty() || t.sources.any { it.channel == source.channel }) return@filter false
            if (t.accountId == null && account == null) { val k = key(p); if (k != null && t.merchantKey.isNotEmpty() && k != t.merchantKey) return@filter false }
            t.sources.any { abs(it.receivedAt - source.receivedAt) <= 45 * 60_000 }
        }.minByOrNull { abs(rows[it].date - source.receivedAt) }
    }

    private fun merge(p: Parsed, account: String?, source: Source, i: Int) {
        if (rows[i].accountId == null && account != null) change(i) { it.copy(accountId = account, review = it.review.takeIf { r -> r != Review.Account }) }
        if (rows[i].reference == null && p.reference != null) { change(i) { it.copy(reference = p.reference) }; byReference.getOrPut(p.reference) { mutableListOf() } += i }
        if (rows[i].balanceAfter == null) change(i) { it.copy(balanceAfter = p.balance) }
        val t = rows[i]
        val k = key(p)
        if (!t.merchantKey.startsWith("brand:") && !t.edited && k != null && (t.merchantKey.isEmpty() || k.startsWith("brand:"))) {
            val fresh = classify(p)
            change(i) {
                it.copy(
                    merchant = fresh.merchant, merchantKey = fresh.key,
                    kind = if (it.kind == Kind.Spending) fresh.kind else it.kind, category = if (it.kind == Kind.Spending) fresh.category else it.category,
                    review = if (it.review == Review.Category || it.review == null) fresh.review else it.review,
                )
            }
        }
        change(i) { it.copy(sources = it.sources + source) }
        remember(source, i)
    }

    private fun insert(p: Parsed, account: String?, source: Source): Int {
        val c = classify(p)
        var date = source.receivedAt
        if (p.date != null) {
            val sameDay = p.date.localDate(Parser.india) == source.receivedAt.localDate(Parser.india)
            if (!sameDay || (p.dateHasTime && p.date < date)) date = p.date
        }
        var t = Txn(
            id = newId(), amount = p.amount, currency = p.currency, direction = p.direction, kind = c.kind, category = c.category, merchant = c.merchant, merchantKey = c.key,
            reference = p.reference, date = date, accountId = account, balanceAfter = p.balance, review = c.review, sources = listOf(source),
        )
        if (!t.isRupees) t = t.copy(review = Review.Currency)
        else if (account == null && t.review == null && source.channel == Channel.Sms) t = t.copy(review = Review.Account)
        if (p.reference == null && looksRepeated(t, source)) t = t.copy(review = Review.PossibleDuplicate)
        rows += t
        val i = rows.lastIndex
        t.reference?.let { byReference.getOrPut(it) { mutableListOf() } += i }
        byAmount.getOrPut(t.amount) { mutableListOf() } += i
        remember(source, i)
        return i
    }

    /** Same channel, same everything, minutes apart and no reference to tell them apart: keep both, ask once. */
    private fun looksRepeated(t: Txn, s: Source) = byAmount[t.amount].orEmpty().any { i ->
        val o = rows[i]
        o.reference == null && o.direction == t.direction && o.accountId == t.accountId && o.merchantKey == t.merchantKey &&
            o.sources.any { it.channel == s.channel && abs(it.receivedAt - s.receivedAt) <= 600_000 }
    }

    // Meaning

    private fun key(p: Parsed): String? =
        listOfNotNull(p.merchant, p.vpa).firstNotNullOfOrNull { Merchants.lookup(it)?.key?.ifEmpty { null } }
            ?: p.vpa ?: p.merchant?.let(Merchants::normalise)?.ifEmpty { null }

    private class Meaning(val merchant: String, val key: String, val kind: Kind, val category: Category = Category.Other, val review: Review? = null)

    private fun classify(p: Parsed): Meaning {
        if (p.isCash) return Meaning("Cash withdrawal", "cash", Kind.Transfer)
        if (p.isWalletLoad) return Meaning("UPI Lite top-up", "upi-lite", Kind.Transfer)
        if (p.isTopUp) return Meaning("Top-up", "top-up", Kind.Transfer)
        if (p.isCardBill) return Meaning("Card payment", "card-bill", Kind.Transfer)
        val brand = listOfNotNull(p.merchant, p.vpa).firstNotNullOfOrNull(Merchants::lookup)
        val key = key(p) ?: ""
        val name = brand?.name?.ifEmpty { null } ?: p.merchant ?: p.vpa?.let(Merchants::displayVpa) ?: if (p.direction == Direction.Debit) "Unknown payee" else "Money received"
        val rule = answers[key].takeIf { key.isNotEmpty() }
        val category = rule?.category ?: brand?.category ?: Category.Other
        if (p.isRefund) return Meaning(if (p.merchant == null && p.vpa == null) "Refund" else name, key, Kind.Refund, category)
        if (p.direction == Direction.Credit) return Meaning(name, key, if (rule?.kind == Kind.Transfer) Kind.Transfer else Kind.Income)
        val kind = rule?.kind ?: brand?.kind ?: Kind.Spending
        return Meaning(name, key, kind, category, Review.Category.takeIf { kind == Kind.Spending && rule == null && brand == null })
    }

    /** A refund reduces the payment it came from instead of appearing as income. */
    private fun linkRefund(i: Int) {
        val r = rows[i]
        if (r.direction != Direction.Credit || !r.isRupees) return
        rows.indices.filter { j ->
            val t = rows[j]
            t.direction == Direction.Debit && t.isRupees && t.accountId == r.accountId && t.kind != Kind.Transfer && t.amount - t.refunded >= r.amount && t.date <= r.date && r.date - t.date < 45 * DAY &&
                (r.reference != null && r.reference == t.reference || r.kind == Kind.Refund && r.merchantKey.isNotEmpty() && r.merchantKey == t.merchantKey)
        }.maxByOrNull { rows[it].date }?.let { link(i, it) }
    }

    private fun link(i: Int, j: Int) {
        change(i) { it.copy(kind = Kind.Refund, category = rows[j].category, linkedId = rows[j].id) }
        change(j) { it.copy(refunded = it.refunded + rows[i].amount) }
    }

    /** HDFC to SBI is two alerts and no spending. */
    private fun linkOwnTransfer(i: Int) {
        val t = rows[i]
        fun movable(o: Txn) = (o.kind == Kind.Spending || o.kind == Kind.Income || o.kind == Kind.Transfer || o.matched) && o.merchantKey != "cash" && o.merchantKey != "upi-lite"
        if (!t.isRupees || t.linkedId != null || t.accountId == null || !movable(t)) return
        val others = byAmount[t.amount].orEmpty().filter { j ->
            val o = rows[j]
            o.direction != t.direction && (o.linkedId == null || o.matched) && o.accountId != null && o.accountId != t.accountId && movable(o)
        }
        val sure = others.firstOrNull { rows[it].reference != null && rows[it].reference == t.reference }
        val j = sure ?: others.filter { (rows[it].reference == null || t.reference == null) && abs(rows[it].date - t.date) <= 1_800_000 }.minByOrNull { abs(rows[it].date - t.date) } ?: return
        // Taken for a friend's share until its other half arrived.
        if (rows[j].matched) { unlink(j); change(j) { it.copy(matched = false) } }
        for ((a, b) in listOf(i to j, j to i)) change(a) { it.copy(kind = Kind.Transfer, linkedId = rows[b].id, review = null) }
        // One question is enough for the pair, and none when the wallet itself says it was a top-up.
        if (sure == null && rows[i].merchantKey != "top-up" && rows[j].merchantKey != "top-up") change(if (t.direction == Direction.Debit) i else j) { it.copy(review = Review.PossibleTransfer) }
    }

    // Edits by the user

    fun add(amount: Long, merchant: String, category: Category, date: Long, note: String = ""): String {
        val shown = merchant.trim()
        val t = Txn(
            id = newId(), amount = amount, direction = Direction.Debit, kind = Kind.Spending, category = category, merchant = shown.ifEmpty { "Cash" },
            merchantKey = Merchants.normalise(shown), date = date, note = note, edited = true,
        )
        rows += t; reindex()
        return t.id
    }

    /** One answer teaches every past and future payment to the same payee. */
    fun setCategory(category: Category, id: String) {
        val i = index(id).takeIf { it >= 0 } ?: return
        change(i) { it.copy(category = category, kind = Kind.Spending, edited = true, review = it.review.takeIf { r -> r != Review.Category }) }
        val key = rows[i].merchantKey.ifEmpty { return }
        answers[key] = Rule(category, Kind.Spending)
        for (j in rows.indices) if (rows[j].merchantKey == key && !rows[j].edited && rows[j].kind == Kind.Spending) change(j) { it.copy(category = category, review = it.review.takeIf { r -> r != Review.Category }) }
    }

    fun setKind(kind: Kind, id: String) {
        val i = index(id).takeIf { it >= 0 } ?: return
        unlink(i)
        change(i) { it.copy(kind = kind, edited = true, matched = false, review = null) }
    }

    /**
     * UPI money from a person. Salary, interest, cheques and cash come by other ways, so they stay money in.
     * One "no" for a sender counts for everything they send later.
     */
    private fun couldBeShare(t: Txn): Boolean {
        if (t.direction != Direction.Credit || !t.isRupees || t.kind != Kind.Income || t.edited || t.merchantKey in setOf("cash", "upi-lite", "top-up")) return false
        if (t.sources.none { it.text.contains("UPI", ignoreCase = true) || it.text.contains("VPA", ignoreCase = true) }) return false
        if (t.merchantKey.isEmpty()) return true
        return rows.filter { it.direction == Direction.Credit && it.edited && it.merchantKey == t.merchantKey }.maxByOrNull { it.date }?.kind != Kind.Income
    }

    /** Ties a friend's money to the bill it evenly splits. When no bill fits, it comes off the day it arrived. */
    private fun matchShare(i: Int) {
        val t = rows[i]
        if (t.amount >= SMALL || !couldBeShare(t)) return
        val bill = payments(t.id).firstOrNull()?.takeIf { splitsEvenly(it, t) }?.let { index(it.id) }
        change(i) { it.copy(kind = Kind.Refund, category = answers[it.merchantKey]?.category ?: Category.Other, matched = true) }
        if (bill != null) link(i, bill)
    }

    /** Money received in the last month that is too large to take for a share without asking. Newest first. */
    fun paybacks(now: Long): List<Txn> =
        rows.filter { it.date > now - 31 * DAY && it.amount >= SMALL && it.merchantKey.isNotEmpty() && couldBeShare(it) && payments(it.id).isNotEmpty() }.sortedByDescending { it.date }

    /**
     * Friends round their share, so a rupee or 2% off is close enough. They take longer over larger amounts.
     * One share is always the user's own, so a bill for two takes money from one friend only.
     */
    private fun splitsEvenly(bill: Txn, share: Txn): Boolean {
        val off = max(100, share.amount / 50)
        val open = bill.amount - bill.refunded + if (share.linkedId == bill.id) share.amount else 0
        return share.date - bill.date < (if (share.amount < 50_000) 7 else 30) * DAY && open - share.amount >= share.amount - off && (2..10).any { abs(bill.amount / it - share.amount) <= off }
    }

    /**
     * The payments this money could be a share of: from the 45 days before, with that much still to come back.
     * An even split of something recent comes first, then the newest.
     */
    fun payments(sharedBy: String): List<Txn> {
        val c = txn(sharedBy)?.takeIf { it.direction == Direction.Credit && it.isRupees } ?: return emptyList()
        return rows.filter { t ->
            t.direction == Direction.Debit && t.isRupees && t.kind == Kind.Spending && t.date <= c.date && c.date - t.date < 45 * DAY && t.amount - t.refunded + (if (c.linkedId == t.id) c.amount else 0) >= c.amount
        }.sortedWith(compareBy({ !splitsEvenly(it, c) }, { -it.date }))
    }

    /**
     * A friend sent their share. The payment it was for shrinks to the user's own part, in the month it was made.
     * Without a payment it comes off the day it arrived.
     */
    fun payBack(id: String, payment: String?) {
        val i = index(id).takeIf { it >= 0 && rows[it].direction == Direction.Credit } ?: return
        val fits = payments(id)
        unlink(i)
        change(i) { it.copy(kind = Kind.Refund, category = answers[it.merchantKey]?.category ?: Category.Other, edited = true, matched = false, review = null) }
        if (payment != null && fits.any { it.id == payment }) link(i, index(payment))
    }

    fun setNote(note: String, id: String) { index(id).let { if (it >= 0) change(it) { t -> t.copy(note = note) } } }
    fun setAccount(account: String, id: String) { index(id).let { if (it >= 0) change(it) { t -> t.copy(accountId = account, review = t.review.takeIf { r -> r != Review.Account }) } } }

    /** Foreign spends only count once the user gives the rupee figure from their bank. */
    fun setRupees(paise: Long, id: String) {
        val i = index(id).takeIf { it >= 0 && paise > 0 } ?: return
        change(i) {
            it.copy(
                note = listOf(Money.text(it.amount, it.currency), it.note).filter { n -> n.isNotEmpty() }.joinToString(" · "), amount = paise, currency = "INR",
                review = Review.Category.takeIf { _ -> it.kind == Kind.Spending && it.category == Category.Other },
            )
        }
        reindex()
    }

    /** "Yes, that's right" for a flagged duplicate or transfer. */
    fun confirm(id: String) { index(id).let { if (it >= 0) change(it) { t -> t.copy(review = null) } } }

    /** "No, these are two different payments." */
    fun rejectTransfer(id: String) {
        val i = index(id).takeIf { it >= 0 } ?: return
        val other = rows[i].linkedId?.let(::index)?.takeIf { it >= 0 }
        unlink(i)
        for (j in listOfNotNull(i, other)) change(j) {
            val out = it.direction == Direction.Debit
            it.copy(kind = if (out) Kind.Spending else Kind.Income, review = Review.Category.takeIf { _ -> out && it.category == Category.Other })
        }
    }

    /** It stays deleted when the inbox is read again. */
    fun delete(id: String) {
        val i = index(id).takeIf { it >= 0 } ?: return
        unlink(i)
        gone += rows[i].sources.map { Gone(it.messageId, it.fingerprint, it.receivedAt) }
        rows.removeAt(i)
        reindex()
    }

    private fun unlink(i: Int) {
        val t = rows[i]
        val j = t.linkedId?.let(::index) ?: -1
        if (j < 0) {
            for (k in rows.indices) if (rows[k].linkedId == t.id && rows[k].kind == Kind.Refund) change(k) { it.copy(linkedId = null) }
            change(i) { it.copy(refunded = 0) }
            return
        }
        if (t.kind == Kind.Refund) change(j) { it.copy(refunded = max(0, it.refunded - t.amount)) }
        if (rows[j].linkedId == t.id) change(j) { it.copy(linkedId = null) }
        change(i) { it.copy(linkedId = null) }
    }

    fun rename(account: String, name: String) { val i = cards.indexOfFirst { it.id == account }; if (i >= 0) cards[i] = cards[i].copy(name = name) }

    /** The debit card and the account behind it are one pot of money. */
    fun mergeAccount(from: String, into: String) {
        val a = cards.firstOrNull { it.id == from } ?: return
        val b = cards.indexOfFirst { it.id == into }
        if (from == into || b < 0) return
        cards[b] = cards[b].copy(hints = (cards[b].hints + a.hints).distinct())
        for (i in rows.indices) if (rows[i].accountId == from) change(i) { it.copy(accountId = into) }
        cards.remove(a)
        budget = budget?.let { if (it.account == from) it.copy(account = into) else it }
        // What looked like a transfer between them was one account all along.
        for (i in rows.indices) if (rows[i].accountId == into && rows[i].kind == Kind.Transfer && txn(rows[i].linkedId)?.accountId == into) rejectTransfer(rows[i].id)
        // The same payment may have been reported once per number.
        val kept = HashMap<String, Int>()
        val drop = HashSet<Int>()
        for (i in rows.indices) {
            val t = rows[i]
            if (t.accountId != into || t.reference == null) continue
            val first = kept.putIfAbsent("${t.reference}|${t.direction}|${t.amount}", i) ?: continue
            change(first) { it.copy(sources = it.sources + t.sources) }; drop += i
        }
        if (drop.isNotEmpty()) rows = rows.filterIndexedTo(mutableListOf()) { i, _ -> i !in drop }
        reindex()
    }

    // Questions

    fun txn(id: String?): Txn? = id?.let { rows.getOrNull(index(it)) }
    fun account(id: String?): Account? = id?.let { cards.firstOrNull { a -> a.id == it } }

    /** A shop the bank cut short, such as "blinki". */
    fun guess(merchantKey: String) = Merchants.cutShort(merchantKey)

    /** Latest balance the bank itself reported, and when. */
    fun balance(account: String): Pair<Long, Long>? = rows.filter { it.accountId == account && it.balanceAfter != null }.maxByOrNull { it.date }?.let { it.balanceAfter!! to it.date }

    /** Walks the balances the bank printed and reports where they disagree with the payments we have. */
    fun gaps(account: String): List<BalanceGap> {
        val out = mutableListOf<BalanceGap>()
        var last: Pair<Long, Long>? = null
        var moved = 0L
        for (t in rows.filter { it.accountId == account && it.isRupees }.sortedBy { it.date }) {
            moved += if (t.direction == Direction.Credit) t.amount else -t.amount
            val b = t.balanceAfter ?: continue
            last?.let { (balance, date) ->
                if (b == balance + moved) return@let
                var gap = BalanceGap(date, t.date, b - balance - moved)
                // Alerts that arrived in the wrong order disagree several times in a row but add up to nothing.
                val p = out.lastOrNull()
                if (p != null && p.to == gap.from) { out.removeAt(out.lastIndex); gap = BalanceGap(p.from, gap.to, p.amount + gap.amount) }
                if (gap.amount != 0L) out += gap
            }
            last = b to t.date; moved = 0
        }
        return out
    }

    // Totals

    /** What the widget reads. Two months is enough for a week of bars and the month so far. */
    fun daily(now: Long, zone: ZoneId = ZoneId.systemDefault()): DailySpend {
        val from = now.localDate(zone).minusDays(62).startMillis(zone)
        val recent = rows.filter { it.date >= from && it.spent != 0L }
        fun perDay(of: List<Txn>) = of.groupBy { it.date.localDate(zone).toEpochDay() }.map { (d, t) -> DailySpend.Day(d, t.sumOf { it.spent }) }.sortedBy { it.day }
        return DailySpend(perDay(recent), budget, budget?.let { b -> perDay(recent.filter(b::counts)) })
    }

    /** The middle one of the last three full months, for suggesting a limit. Null when none of them had spending. */
    fun usualMonth(rule: Budget, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val month = YearMonth.from(now.localDate(zone))
        val totals = (1L..3L).map { back ->
            val m = month.minusMonths(back)
            val from = m.atDay(1).startMillis(zone); val to = m.plusMonths(1).atDay(1).startMillis(zone)
            rows.filter { it.date in from until to && rule.counts(it) }.sumOf { it.spent }
        }.filter { it > 0 }.sorted()
        return totals.getOrNull(totals.size / 2)
    }

    // Bookkeeping

    private fun newId() = UUID.randomUUID().toString()
    private fun index(id: String) = rows.indexOfFirst { it.id == id }
    private inline fun change(i: Int, how: (Txn) -> Txn) { rows[i] = how(rows[i]) }

    private fun remember(s: Source, i: Int) {
        s.messageId?.let(seenIds::add)
        byPrint.getOrPut(s.fingerprint) { mutableListOf() } += i
    }

    private fun reindex() {
        byReference.clear(); byAmount.clear(); byPrint.clear(); seenIds.clear()
        gone.mapNotNullTo(seenIds) { it.messageId }
        rows.forEachIndexed { i, t ->
            t.reference?.let { byReference.getOrPut(it) { mutableListOf() } += i }
            byAmount.getOrPut(t.amount) { mutableListOf() } += i
            for (s in t.sources) remember(s, i)
        }
    }

    private fun note(a: RawAlert, outcome: String, now: Long, keepText: Boolean = false) {
        // An inbox of thousands would bury the live log.
        if (a.origin != Origin.Live && (!keepText || arrivals.any { it.text == a.text && it.sender == a.sender })) return
        arrivals.add(0, LogEntry(now, a.sender, outcome, a.text.takeIf { keepText }))
        while (arrivals.size > 200) arrivals.removeAt(arrivals.lastIndex)
    }

    companion object {
        /** Raised whenever the parser learns something, so payments already saved are read again with it. */
        const val READER = 1

        /** Smaller amounts from people are taken for their share without asking. A larger one may be a loan or a gift. */
        private const val SMALL = 200_000L

        val json = Json { ignoreUnknownKeys = true }
    }
}

/** A monthly limit for everyday spending. */
@Serializable
data class Budget(
    /** Paise a month. */
    val limit: Long,
    /** Payments of this much or more are left out, like rent: one of them would use up every day after it. Null counts everything. */
    val big: Long? = null,
    /** Only payments from this account count. Null counts every account and cash. */
    val account: String? = null,
) {
    /** After what came back, so a dinner that friends paid their share of counts for the user's own part. */
    fun counts(t: Txn) = (account == null || t.accountId == account) && (big == null || abs(t.spent) < big)
}

/** Where the limit stands on one day. */
data class Allowance(
    /** This day's share: what was left in the morning, split evenly over the days still to come. */
    val share: Long,
    val spent: Long,
    /** For the rest of the month, after today's spending. Negative once the limit is passed. */
    val monthLeft: Long,
) {
    /** Negative when more than the share is spent. Tomorrow's share is smaller then, so the month still adds up. */
    val left get() = share - spent
}

/** A total per day and nothing else, so no payee or account leaves the app. */
@Serializable
data class DailySpend(
    /** Days with spending, oldest first. */
    val days: List<Day> = emptyList(),
    val budget: Budget? = null,
    /** The same days with only what counts towards the limit. Null without a limit. */
    val everyday: List<Day>? = null,
) {
    /** [day] counts from 1970. */
    @Serializable
    data class Day(val day: Long, val paise: Long)

    fun spent(on: LocalDate) = days.firstOrNull { it.day == on.toEpochDay() }?.paise ?: 0

    /** The last [count] days up to [to], with a zero for quiet days. */
    fun last(count: Int, to: LocalDate) = (count - 1L downTo 0L).map { back -> to.minusDays(back).let { Day(it.toEpochDay(), spent(it)) } }

    fun month(of: LocalDate) = days.filter { YearMonth.from(LocalDate.ofEpochDay(it.day)) == YearMonth.from(of) }.sumOf { it.paise }

    /** Null without a limit. */
    fun allowance(on: LocalDate): Allowance? {
        if (budget == null) return null
        val today = on.toEpochDay(); val first = on.withDayOfMonth(1).toEpochDay()
        val before = everyday.orEmpty().filter { it.day in first until today }.sumOf { it.paise }
        val spent = everyday.orEmpty().firstOrNull { it.day == today }?.paise ?: 0
        // Whole rupees, rounded down, so the shares never add up to more than the limit.
        val share = max(0, budget.limit - before) / (on.lengthOfMonth() - on.dayOfMonth + 1) / 100 * 100
        return Allowance(share, spent, budget.limit - before - spent)
    }

    companion object {
        /**
         * Bar heights for a week, from 0 to 1. An ordinary week is true to scale.
         * When one day dwarfs the rest, as on rent day, the scale is squeezed until the middle day stands near half height. A bigger day always has a taller bar.
         */
        fun heights(week: List<Long>): List<Double> {
            val spent = week.filter { it > 0 }.sorted()
            val top = spent.lastOrNull() ?: return week.map { 0.0 }
            val middle = spent[spent.size / 2].toDouble() / top
            val power = if (middle >= 0.45) 1.0 else max(1.0 / 3, ln(0.45) / ln(middle))
            return week.map { if (it <= 0) 0.0 else (it.toDouble() / top).pow(power) }
        }
    }
}

/** How somebody is usually paid. Jogs the memory when the bank cut the name to a few letters. */
data class Habit(val usual: Long?, val part: Part?) {
    enum class Part { Morning, Afternoon, Evening, Night }

    companion object {
        /** Nothing under three payments: that is not a habit yet. */
        fun of(txns: List<Txn>, zone: ZoneId = ZoneId.systemDefault()): Habit? {
            val rows = txns.filter { it.isRupees }
            if (rows.size < 3) return null
            fun most(n: Int) = n * 10 >= rows.size * 6
            val middle = rows.map { it.amount }.sorted()[rows.size / 2]
            val usual = middle.takeIf { most(rows.count { abs(it.amount - middle) * 10 <= middle * 4 }) }
            val part = rows.groupingBy {
                when (it.date.localTime(zone).hour) { in 5..11 -> Part.Morning; in 12..16 -> Part.Afternoon; in 17..21 -> Part.Evening; else -> Part.Night }
            }.eachCount().entries.firstOrNull { most(it.value) }?.key
            return if (usual == null && part == null) null else Habit(usual, part)
        }
    }
}
