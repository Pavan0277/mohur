package app.mohur.core

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.serialization.Serializable

enum class Direction { Debit, Credit }

/** What a movement of money means for the month. Only [Spending] counts as spent. */
enum class Kind { Spending, Income, Refund, Transfer, Investment }

enum class Category { Food, Groceries, Travel, Shopping, Bills, Health, Entertainment, Home, Education, People, Other }

enum class Channel { Sms, Email, Notification, Manual }

/** [Live] is a text caught as it arrived, [Imported] one read from the inbox. */
enum class Origin { Live, Imported }

/** Why a payment is waiting for the user. */
enum class Review {
    Category, PossibleDuplicate, PossibleTransfer, Account, Currency,

    /** Money from someone that could be their share of a payment. Worked out from [Ledger.paybacks], never saved. */
    Payback,
}

/** One text exactly as it arrived. Times are milliseconds since 1970. */
data class RawAlert(
    val text: String,
    val sender: String?,
    val receivedAt: Long,
    val id: String? = null,
    val channel: Channel = Channel.Sms,
    val origin: Origin = Origin.Live,
)

/** An account number fragment as printed in an alert, e.g. "XX107" or "Card 8214". */
@Serializable
data class AccountHint(val tail: String, val isCard: Boolean) {
    val isNumber get() = tail.all { it.isDigit() }

    /** Banks print 3, 4 or 6 digits of the same number, so compare by suffix. */
    fun matches(other: AccountHint) = isCard == other.isCard && (tail.endsWith(other.tail) || other.tail.endsWith(tail))

    companion object {
        /** Prepaid cards and wallets print no number, so the kind stands in for one within the same bank. */
        val prepaid = AccountHint("prepaid", isCard = true)
        val wallet = AccountHint("wallet", isCard = false)
    }
}

@Serializable
data class Account(
    val id: String,
    val bank: String?,
    val name: String,
    val isCreditCard: Boolean,
    /** Every number this account is known by: account number, debit card, old card. */
    val hints: List<AccountHint>,
)

@Serializable
data class Source(
    val messageId: String?,
    val fingerprint: Long,
    val channel: Channel,
    val origin: Origin,
    val receivedAt: Long,
    val sender: String?,
    val text: String,
) {
    fun alert() = RawAlert(text, sender, receivedAt, messageId, channel, origin)
}

@Serializable
data class Txn(
    val id: String,
    /** Hundredths of [currency]: paise for INR. */
    val amount: Long,
    val currency: String = "INR",
    val direction: Direction,
    val kind: Kind,
    val category: Category,
    val merchant: String,
    /** Stable identity used by rules. Empty when the alert named nobody. */
    val merchantKey: String,
    val reference: String? = null,
    val date: Long,
    val accountId: String? = null,
    val balanceAfter: Long? = null,
    /** Amount returned by linked refunds and by friends paying their share. */
    val refunded: Long = 0,
    /** The other leg of an own transfer, or the payment a refund belongs to. */
    val linkedId: String? = null,
    val review: Review? = null,
    val note: String = "",
    /** The user changed kind or category by hand; never overwrite it. */
    val edited: Boolean = false,
    /** Taken for a friend's share without asking. Cleared once the user says what it was. */
    val matched: Boolean = false,
    val sources: List<Source> = emptyList(),
) {
    val isRupees get() = currency == "INR"

    /** Contribution to "spent this month", in paise. */
    val spent: Long
        get() = when {
            !isRupees -> 0
            kind == Kind.Spending -> amount - refunded
            kind == Kind.Refund && linkedId == null -> -amount
            else -> 0
        }
}

@Serializable
data class Rule(val category: Category, val kind: Kind)

@Serializable
data class LogEntry(
    val date: Long,
    val sender: String?,
    val outcome: String,
    /** Only kept for alerts we could not read. Ignored texts can hold OTPs, so they are never stored. */
    val text: String? = null,
)

const val DAY = 86_400_000L

fun Long.localTime(zone: ZoneId = ZoneId.systemDefault()): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(this), zone)
fun Long.localDate(zone: ZoneId = ZoneId.systemDefault()): LocalDate = localTime(zone).toLocalDate()
fun LocalDate.startMillis(zone: ZoneId = ZoneId.systemDefault()): Long = atStartOfDay(zone).toInstant().toEpochMilli()
