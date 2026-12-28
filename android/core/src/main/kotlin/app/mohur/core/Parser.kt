package app.mohur.core

import java.time.DateTimeException
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

enum class IgnoreReason(val words: String) {
    Otp("One-time password"),
    Failed("Payment did not go through"),
    NotYet("Not charged yet"),
    Request("Money request"),
    Bill("Bill or statement"),
    Promo("Promotion"),
    Scam("Looks like a scam"),
    Repeat("Repeats another text"),
    Untrusted("Sent from a personal number"),
    NotMoney("Not about money"),
    OtherSender("Not from one of your banks"),
}

data class Parsed(
    val amount: Long,
    val currency: String = "INR",
    val direction: Direction,
    val bank: String? = null,
    val hint: AccountHint? = null,
    /** A second number for the same account, e.g. a debit card and the account behind it. */
    val alias: AccountHint? = null,
    val isCreditCard: Boolean = false,
    val merchant: String? = null,
    val vpa: String? = null,
    val reference: String? = null,
    val balance: Long? = null,
    val date: Long? = null,
    val dateHasTime: Boolean = false,
    val isRefund: Boolean = false,
    val isCash: Boolean = false,
    val isCardBill: Boolean = false,
    val isWalletLoad: Boolean = false,
    /** Money put into a wallet or prepaid card, as told by the wallet. */
    val isTopUp: Boolean = false,
)

sealed interface ParseResult {
    data class Money(val parsed: Parsed) : ParseResult
    data class Ignored(val why: IgnoreReason) : ParseResult
    data object Unreadable : ParseResult
}

object Parser {
    val india: ZoneId = ZoneId.of("Asia/Kolkata")

    // Patterns. They began as the iPhone app's Parser.swift and know more banks and more spam now.

    /** Short forms some banks use, spelled out before anything else looks at the text. */
    private val shortForms = listOf(
        Rx("""(\d)(credited|debited)\b""") to "$1 $2",
        // "A/c X4541 Dr INR 10.00", "UPI debit:Rs.250", "DEBIT with amount Rs. 2000", "an NEFT credit of INR 5,000"
        Rx("""\b(?:dr|debit)\b\.?\s*:?\s*(?:with amount\s+|of\s+)?(?=(?:inr|rs|₹))""") to "debited ",
        Rx("""\b(?:cr|credit)\b\.?\s*:?\s*(?:with amount\s+|of\s+)?(?=(?:inr|rs|₹))""") to "credited ",
        // "Rs.80.00 Dr. from A/c", but not "Bal Rs.80.00 CR"
        Rx("""(\d)\s+dr\b\.?(?=\s+(?:from|to|in|by)\b)""") to "$1 debited",
        Rx("""(\d)\s+cr\b\.?(?=\s+(?:from|to|in|by)\b)""") to "$1 credited",
        Rx("""\brs\.\.(?=\d)""") to "Rs.0.",
        Rx("""\b(usd|eur|gbp|inr)\s+\.(?=\d)""") to "$1 0.",
        // HSBC and Equitas write account numbers their own way.
        Rx("""\b\d{3}-\d{3}\*+-(?=\d{3}\b)""") to "***",
        Rx("""\bequitas-(?=\d{4}\b)""") to "Equitas A/c ",
        Rx("""\bduplicate request not processed\b[^.]*|\bignore if (?:already )?paid\b""") to "",
    )

    private val personalSender = Rx("""^\+?[\d\s\-]{10,16}$""")

    /** Words that say money moved. */
    private val verb = Rx("""(?<!be )(?<!be auto-)(?<!be auto )\b(?:debited|credited|spent|sent|withdrawn|paid|received|deducted|transferred|deposited|loaded to your)\b""")

    /** Words that only say so when nothing speaks against it. */
    private val noun = Rx("""\bused (?:for|at|on)\b|\b(?:txn|transaction|purchase|payment|debit) of\b|\bpayment successful\b|\btransaction number \w+ for\b|\bthank you for using\b.{0,50}\bcard\b.{0,20}\bfor (?=inr|rs|₹)|\b(?:for|of) (?:rs|inr|₹)\.?\s*[0-9][^\n]{0,70}\bon card ending\b""")
    private val future = Rx("""\b(?:will|shall|would|to) be (?:auto[- ]?)?(?:debited|deducted|credited|charged|processed|refunded)\b|\b(?:is|are) due\b|\bdue (?:on|date|by)\b|\bmandate\b.{0,60}\b(?:created|registered|set ?up|approved)\b|\breceived\b.{0,20}\bfor (?:processing|clearing)\b|\brefund (?:is |has been )?initiated\b|\b(?:amount|value)\b.{0,30}\bis blocked\b|\breminder\b""")
    private val due = Rx("""\b(?:is|are) due\b|\bdue (?:on|by|date)\b""")
    private val otp = Rx("""\b(?:otp|one[- ]time (?:password|pin|passcode)|verification code|passcode)\b[^.\n]{0,40}?\b\d{4,8}\b|\b\d{4,8}\b[^.\n]{0,30}\b(?:is|as)\b[^.\n]{0,40}\b(?:otp|one[- ]time|code)\b|\botp\d{4,8}\b|\b(?:otp|one[- ]time (?:password|pin|passcode))\b.{0,90}?\bis:?\s*\d{4,8}\b""")
    private val failed = Rx("""\b(?:failed|declined|unsuccessful|rejected|could not be|was not|not (?:been )?(?:processed|completed|successful)|insufficient (?:funds|balance))\b""")
    private val request = Rx("""\brequest(?:ed|ing|s)? (?:money|payment|rs|inr|₹)|\b(?:collect|payment|money) request\b|\bhas requested\b""")
    private val bill = Rx("""\bstatement\b.{0,60}\b(?:generated|ready|is|for)\b|\btotal (?:amt |amount )?due\b|\bmin(?:imum)?\.? (?:amt |amount )?due\b""")
    private val statement = Rx("""\bstatement\b.{0,90}\bsent to your\b""")
    private val promo = Rx("""\bpre-?approved\b|\bapply now\b|\bloan\b|\beligible\b|\boffer\b|% off|\bwin\b|\bupgrade\b|\bup ?to (?:rs|inr|₹)|\bt&c\b|\brecharge (?:now|with)\b""")

    // Spam that borrows the words of a real alert. It has to show more than those words, see [parse].

    private val bait = Rx("""\boffers?\b|\bvouchers?\b|\be-?vouchers?\b|\bcoupons?\b|\bdiscounts?\b|% ?off\b|\d off\b|\bflat (?:rs|inr|₹|\d)|\bget (?:rs|inr|₹|up ?to|flat|\d|extra|free|instant|an? )|\bwin\b|\bbonus\b|\bapply (?:now|for|today|here)\b|\bpre-?approved\b|\bloans?\b|\beligible\b|\bupgrade (?:now|to|your)\b|\bredeem\b|\breward points (?:for|on|worth|are|expir)|\brefer (?:a|your|and)\b|\bfriends?\b|\buse code\b|\bcode [a-z]+\d+\b|\bt&c\b|\bterms apply\b|\bshop (?:at|for|now|with|on)\b|\binvest (?:rs|inr|₹|in|now)\b|\bper month\b|\bunlocks?\b|\blounge\b|\bhurry\b|\blimited period\b|\bvalid (?:till|until|upto)\b|\bplay (?:now|and|rummy)\b|\bup ?to (?:rs|inr|₹)|\bstart(?:ing)? (?:now|today|at|from)\b|\bcongratulations\b|\bin (?:just )?\d+ (?:seconds|secs|mins|minutes)\b|\bpay now\b|\brecharge (?:now|with)\b|\bearn (?:up|\d|rs|inr|₹|more|extra)|\d% ?p\.?a\b|\bavail (?:an?|of|the|your|now|instant|overdraft)\b""")

    /** Selling instalments for a payment that was already reported. */
    private val instalments = Rx("""\b(?:convert|conversion|converted|eligible)\b.{0,90}\b\w*emis?\b|\binto\b.{0,20}\b\w*emis?\b""")
    private val scam = Rx("""\be?-?kyc\b|\b(?:update|verify|link|expired?)\b.{0,30}\b(?:pan|aadhaar|account|a/c|details)\b|\b(?:is|be|been|get) (?:blocked|suspended|deactivated|closed|frozen)\b|\blottery\b|\bjackpot\b|\blucky\b|\bprize\b|\bprocessing fees?\b|\bclaim (?:now|your|it|here)\b|\bclaim\b.{0,12}(?:https?:|www\.)""")
    private val link = Rx("""https?://|\bwww\.|\b(?:bit\.ly|tinyurl|wa\.me|t\.me)\b|\b[a-z0-9\-]+\.[a-z]{2,7}/\S""")

    /** "If Rs 10,000 is debited without your knowledge" and "when you paid with": about what might happen, or about somebody else. */
    private val supposing = Rx("""(?:^|[.!?\n]\s*|,\s*|\d\s|\b(?:off|only|and)\b[^.!?\n]{0,24})\b(?:if|when|once|whenever|on opening)\b(?:[^.!?\n]|\.(?=\d)){0,40}$""")
    /** Some banks leave the number out: "debited from your slice account via UPI". */
    private val named = Rx("""\b(?:a/?c|acct|account|card|upi|atm)\b""")
    private val warning = Rx("""\bfraud(?:s|sters?)\b|\bmany customers\b|\bbeware\b|\bnever asks?\b""")

    /** The other end of a transfer the bank already told about when it left. */
    private val repeat = Rx("""\bcredited to (?:the )?(?:beneficiary|benef|payee)\b|\binterest\b.{0,30}\bpaid on your\b.{0,30}\bdeposit\b""")

    /** "Rs.5000* credited, claim here": a bank never puts a star on money that really arrived. */
    private val starred = Rx("""(?:₹|\brs\.?|\binr\.?)\s*[0-9][0-9,]*(?:\.[0-9]+)?\s?\*""")

    private val refundWord = Rx("""\brefund(?:ed)?\b|\brevers(?:ed|al)\b|\bcashback\b""")
    private val creditDone = Rx("""(?<!be )\b(?:credited|received|reversed|refunded|processed)\b""")
    private val cardBill = Rx("""\b(?:re)?payment\b.{0,70}\b(?:received|credited)\b.{0,70}card\b|\breceived\b.{0,40}\bpayment\b.{0,60}card\b|\bpayment\b.{0,40}\bagainst your\b.{0,30}\bstatement\b""")

    /** "NIPPON INDIA has received Rs 1000.00 from your A/c 3363": told from the other side. */
    private val takenBy = Rx("""^(?:dear customer,?\s*)?([^\n,.]{2,60}?) has received\b.{0,30}\bfrom your\b""")
    private val verbs = listOf(
        Rx("""\b(?:debited|withdrawn|spent|sent|paid|deducted|charged)\b|\btransferred (?:from|to (?!your))|\bwithdrawal\b""") to Direction.Debit,
        Rx("""\b(?:credited|received|deposited|loaded)\b|\btransferred to your\b|\bdeposit of\b""") to Direction.Credit,
    )
    private val anyVerb = Rx("""\b(?:debited|credited|spent|sent|paid|withdrawn|received|deducted|txn|transaction|purchase|payment|refund|used|charged)\b""")
    private val nouns = Rx("""\bused (?:for|at|on)\b|\b(?:txn|transaction|purchase|payment|debit) (?:of|for)\b""")

    private val rupees = Rx("""(?:₹|\brs\.?|\binr\.?|\brupees)\s*:?\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""")

    /** "credited 5000 INR" */
    private val rupeesAfter = Rx("""(?<![\d.,:/\-])([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s?inr\b""")
    private val bareAmount = Rx("""\b(?:(?:debited|credited) (?:by|with|for)|amount of) ([0-9][0-9,]*(?:\.[0-9]{1,2})?)\b""")
    private val foreign = Rx("""\b(USD|EUR|GBP|AED|SGD|THB|AUD|CAD|JPY|CHF|MYR|HKD|SAR|QAR|LKR|IDR|VND|NZD|KRW|CNY)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""")
    private val balanceWord = Rx("""(?:\b|avl|avail)bal(?:ance)?\b|\blimit\b|\blmt\b|\bav(?:l|lb|bl|lbl)\b|\boutstanding\b|\bo/s\b""")

    /** "Wallet balance is debited for INR 20" states what moved, not what is left. */
    private val balance = Rx("""(?:\b|avl|avail)bal(?:ance)?\b(?:(?!\b(?:debited|credited|deducted)\b)[^0-9₹\n]){0,24}?(?:₹|rs\.?|inr\.?)\s*:?\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""")
    private val balanceBefore = Rx("""\bbal(?:ance)?\b[^0-9₹\n]{0,12}([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s?inr\b""")

    /** "Clr Bal 11064.24CR" and "Avl INR 9000.00" */
    private val balancePlain = Rx("""(?:\b|avl|avail)bal(?:ance)?\b[\s:.]{0,3}([0-9][0-9,]*\.[0-9]{1,2})|\bavl\.? inr ([0-9][0-9,]*(?:\.[0-9]{1,2})?)""")

    private val account = Rx("""\b(a/?cs?|acct?s?|account|card|bobcard|cc)(?:\b|(?=[x*•]))\.?(?:\s*\b(?:no|number|ending|with|in|linked|is)\b\.?)*[\s:.\-#]*(?:\d{2,6}(?=[x*•]))?([x*•.]*)\s?\d{0,12}?(\d{3,6})\b(?![/\-]\d)""")

    /** "Sent Rs.205.00 from XXXXXX1234" */
    private val masked = Rx("""\b(?:from|in|to)\s+[x*]{2,}(\d{3,6})\b""")

    private val remaining = Rx("""\b(?:avl|avbl|avlb|avlbl|available|avail)\b\.?(?:\s*(?:credit|cr))?\.?\s*(?:limit|lmt|bal(?:ance)?)?\s*(?:is)?\s*:?\s*(?:rs|inr|₹)|(?:\b|avl)bal(?:ance)?\b.{0,12}\d""")

    /** Only credit cards have a limit, so "Avl Limit" settles it when the text just says "Card". */
    private val creditCard = Rx("""\bcredit card\b|\bsbi card\b|\bonecard\b|\b(?:avl|avbl|available|avail)\.? (?:credit )?(?:limit|lmt)\b""")
    private val vpa = Rx("""\b([a-z0-9][a-z0-9._\-]{1,})@([a-z][a-z0-9]{1,})\b(?!\.[a-z])""")

    private val reference12 = Rx("""\b(?:upi|ref|refno|rrn|utr|imps|reference|txn|transaction)\b[^\n]{0,30}?\b(\d{12})\b""")
    private val referenceAny = Rx("""\b(?:utr|rrn|ref(?:erence)?)\b\.?\s*(?:no|number|id|is)?\b[\s:.#\-]*((?=[a-z0-9]*\d{6})[a-z0-9]{10,22})\b""")
    private val neft = Rx("""\b([A-Z]{4}[A-Z0-9]?\d{11,17}|[A-Z]\d{15})\b""")

    private const val END = """(?=\s+(?:on|ref|refno|upi|via|using|from|by|to|a/c|avl|avbl|bal|txn|dated|info|not|if|thru|through|for|is|was|has|successful\w*|having|with|at \d|\d{1,2}[-/]\d)\b|\s*[\n;,(!]|\.(?:\s|$)|\s*$)"""
    private const val NAME = """([a-z0-9][a-z0-9 .&'*_/\-]{1,48}?)"""
    private val icici = Rx(""";\s*([^;\n]{2,40}?)\s+credited\b""")
    private val to = Rx("""\b(?:to|towards|trf to|transfer to)\s+(?:vpa\s+)?(?!your\b|a/?c\b|acct\b|account\b|block\b|debit card transaction\b|\d{4,}|be\b|hdfc bank a/c|know|avoid|report|dispute)$NAME$END""")
    private val at = Rx("""\b(?:at|@)\s+(?!\d)$NAME$END""")
    private val onAfterDate = Rx("""\bon\s+\d{1,2}[-/ ]?(?:\w{3}|\d{1,2})[-/ ]?\d{2,4}\s+(?:on|at)\s+$NAME$END""")
    private val from = Rx("""\b(?:from|by)\s+(?:vpa\s+)?(?!your\b|a/?c\b|acct\b|account\b|rs\b|inr\b|₹|\d|\w+ bank a/?c)$NAME$END""")
    private val neftName = Rx("""\bneft[ \-]*(?:cr|dr)?[\-*/ ]+[a-z0-9]{6,}[\-*/ ]+([a-z][a-z .&]{2,40})""")
    private val info = Rx("""\binfo\s*:?\s+(?:upi/(?:p2m|p2a|dr|cr)?/?\d*/)?([^.\n]{2,40})""")
    private const val BEFORE_BALANCE = """(?=\s(?:(?:avl|avbl|avail|available|clr|clear|total|closing|a/c)\.?\s+)?bal(?:ance)?\b)"""

    /** UPI/DR/634512345678/RAJU TEA Clear bal INR 900 */
    private val upiName = Rx("""\bupi/[a-z0-9]{1,6}/\d{12}/\s*([^/\n]{2,50}?)[\s/.]*$BEFORE_BALANCE""")
    private val upiNameOnly = Rx("""\bupi/[a-z0-9]{1,6}/\d{12}/\s*([^/.\n]{2,50}?)\s*(?=[/.;,\n]|$)""")

    /** by NEFT ABCDN12345678-RAJU TRADERS Clear bal INR 900 */
    private val narration = Rx("""\bby\s+(?!upi/|your\b|rs\b|inr\b|₹|\d)([^\n]{2,60}?)[\s/.]*$BEFORE_BALANCE""")
    private val bankTransfer = Rx("""^(?:neft|rtgs|imps)\b""")
    private val cheque = Rx("""\b(?:chq|cheque)\b""")
    private val loaded = Rx("""\bloaded to your\b""")
    private val prepaidCard = Rx("""\bprepaid card\b""")
    private val prepaidUse = Rx("""\bprepaid card on\s+(?:your\s+)?([^\n]{2,40}?)(?:\s+account)?$BEFORE_BALANCE""")
    private val myWallet = Rx("""\b(?:your|from(?! your))\s+([a-z0-9]{2,20}(?:\s+[a-z0-9]{2,20}){0,2})\s+wallet\b""")
    private val cash = Rx("""\bwithdrawn\b|\batm\b|\bcash withdrawal\b""")
    private val walletLoad = Rx("""\bupi lite\b.{0,60}\b(?:load|loaded|added|top.?up|topped)\b|\b(?:load|loaded|added|top.?up|topped)\b.{0,60}\bupi lite\b""")

    private val dmy = Rx("""\b(\d{1,2})[-/.](\d{1,2})[-/.](\d{4}|\d{2})\b""")
    private val ymd = Rx("""\b(\d{4})-(\d{2})-(\d{2})(?=\b|T|:)""")
    private val dMMMy = Rx("""\b(\d{1,2})[- ]?(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*[-, ]*(\d{4}|\d{2})\b""")
    private val time = Rx("""^[\s:,T]*(?:at\s+)?(\d{1,2}):(\d{2})(?::(\d{2}))?\s*(am|pm)?""")
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    fun parse(alert: RawAlert): ParseResult {
        val s = shortForms.fold(alert.text.replace('\u00a0', ' ').trim()) { t, (rx, by) -> rx.replace(t, by) }
        if (alert.channel == Channel.Sms && alert.sender != null) {
            if (personalSender.test(alert.sender)) return ignored(IgnoreReason.Untrusted)
            if (Banks.isPromo(alert.sender)) return ignored(IgnoreReason.Promo)
        }

        val moving = verb.first(s)
        val happened = listOfNotNull(moving, noun.first(s)).minByOrNull { it.start }
        if ((happened == null || otpComesFirst(s, happened)) && otp.test(s)) return ignored(IgnoreReason.Otp)
        val refund = refundWord.test(s) && creditDone.test(s)
        val bankBill = cardBill.test(s)
        future.first(s)?.let { f ->
            if (happened == null || f.start <= happened.start) return ignored(IgnoreReason.NotYet)
            if (refund && f.start < (creditDone.first(s)?.start ?: Int.MAX_VALUE)) return ignored(IgnoreReason.NotYet)
        }
        if (!refund && failed.test(s)) return ignored(IgnoreReason.Failed)
        if (starred.test(s)) return ignored(IgnoreReason.Promo)
        if (request.test(s)) return ignored(IgnoreReason.Request)
        if (!bankBill && (happened == null && bill.test(s) || moving == null && due.test(s))) return ignored(IgnoreReason.Bill)
        if (statement.test(s)) return ignored(IgnoreReason.Bill)
        if (repeat.test(s)) return ignored(IgnoreReason.Repeat)
        if (!bankBill && moving != null && (supposing.test(s.substring(0, moving.start)) || warning.test(s))) return ignored(IgnoreReason.NotMoney)
        if (happened == null && !refund && !bankBill) {
            if (scam.test(s)) return ignored(IgnoreReason.Scam)
            if (promo.test(s) || bait.test(s)) return ignored(IgnoreReason.Promo)
            return if (hasMoney(s) && anyVerb.test(s)) ParseResult.Unreadable else ignored(IgnoreReason.NotMoney)
        }

        // The first verb governs: "A/c debited for Rs 1,199; AIRTEL credited" is a debit.
        val payer = takenBy.first(s)?.group(1)
        val governing = verbs.mapNotNull { (rx, d) -> rx.first(s)?.let { it to d } }.minByOrNull { it.first.start }
        val direction = if (payer != null) Direction.Debit else if (refund || bankBill) Direction.Credit
            else governing?.second ?: if (noun.test(s) || nouns.test(s)) Direction.Debit else null
        val moved = direction?.let { amount(s, governing?.first) }
            ?: return if (scam.test(s)) ignored(IgnoreReason.Scam) else if (promo.test(s) || bait.test(s)) ignored(IgnoreReason.Promo)
                else if (hasMoney(s) && moving != null) ParseResult.Unreadable else ignored(IgnoreReason.NotMoney)

        var bank = Banks.identify(alert.sender, Banks.withoutNarration(s))
        val isWalletLoad = walletLoad.test(s)
        val numbers = account(s, isWalletLoad)
        var hint = numbers.hint
        val left = (balance.first(s) ?: balanceBefore.first(s) ?: balancePlain.first(s))?.let { it.group(1) ?: it.group(2) }?.let(::paise)
        // Only whoever holds the account knows its balance, so an unlisted sender that states one is the bank.
        if (bank == null && hint != null && left != null) bank = Banks.code(alert.sender)
        if (hint == null) {
            val known = Banks.code(alert.sender)?.let(Senders.wallets::get)
            val name = myWallet.first(s)?.group(1)
            when {
                prepaidCard.test(s) && bank != null -> hint = AccountHint.prepaid
                known != null && Senders.isWallet(s) -> { hint = AccountHint.wallet; bank = known }
                name != null -> { hint = AccountHint.wallet; bank = Merchants.display(name) }
            }
        }
        val (day, hasTime) = date(s, alert.receivedAt)
        val payee = if (payer != null) Payee(Merchants.display(payer)) else payee(s, direction)
        var merchant = payee.name
        // Wallets rarely say where the money went. Under the wallet's name, one answer sorts them all.
        if ((merchant == null || merchant.lowercase() == "merchant") && hint == AccountHint.wallet && direction == Direction.Debit) merchant = bank?.let { "$it wallet" }
        val reference = (reference12.first(s) ?: referenceAny.first(s) ?: neft.first(s))?.group(1)?.uppercase()
        if (alert.channel == Channel.Sms) {
            // A bank reporting money in has no reason to send a link along.
            val linked = direction == Direction.Credit && !bankBill && link.test(s)
            // An account, a reference or a balance is the least a real alert carries. "Rs 5,000 debited" alone could be anybody's.
            if (hint == null && reference == null && left == null && !bankBill && (scam.test(s) || linked || bait.test(s) || !named.test(s)))
                return ignored(if (scam.test(s) || linked) IgnoreReason.Scam else if (bait.test(s)) IgnoreReason.Promo else IgnoreReason.NotMoney)
            // Only the bank knows the reference, or what is left after the payment.
            val proven = moving != null && (reference != null || left != null || remaining.test(s))
            val dated = moving != null && day != null && hint?.isNumber == true
            if (!proven) {
                if (scam.test(s) || linked) return ignored(IgnoreReason.Scam)
                if (instalments.test(s) || !dated && !bankBill && bait.test(s)) return ignored(IgnoreReason.Promo)
            }
        }
        return ParseResult.Money(Parsed(
            amount = moved.first, currency = moved.second, direction = direction, bank = bank, hint = hint, alias = numbers.alias, isCreditCard = numbers.isCredit,
            merchant = merchant, vpa = payee.vpa, reference = reference, balance = left, date = day, dateHasTime = hasTime, isRefund = refund, isCash = payee.isCash,
            isCardBill = bankBill, isWalletLoad = isWalletLoad, isTopUp = hint?.isNumber == false && loaded.test(s),
        ))
    }

    private fun ignored(why: IgnoreReason) = ParseResult.Ignored(why)

    /** "123456 is the OTP for your payment of Rs 500": the "payment of" is not a completed payment. */
    private fun otpComesFirst(s: String, happened: Rx.Hit): Boolean {
        val o = otp.first(s) ?: return false
        return o.start <= happened.start || happened.group(0)!!.lowercase().endsWith(" of")
    }

    private fun hasMoney(s: String) = rupees.test(s) || rupeesAfter.test(s) || foreign.test(s) || bareAmount.test(s)

    fun paise(s: String): Long? {
        val parts = s.replace(",", "").split(".")
        val whole = parts[0].takeIf { p -> p.isNotEmpty() && p.all { it in '0'..'9' } }?.toLongOrNull() ?: return null
        if (whole >= 1_000_000_000_000) return null
        val cents = parts.getOrNull(1)?.take(2)?.padEnd(2, '0')?.toLongOrNull() ?: 0
        return whole * 100 + cents
    }

    /** How much moved, and in which currency. */
    private fun amount(s: String, verb: Rx.Hit?): Pair<Long, String>? {
        /** True when the figure is a balance or limit rather than what moved. */
        fun isBalance(hit: Rx.Hit, previousEnd: Int): Boolean {
            val before = s.substring(maxOf(previousEnd, hit.start - 44), hit.start)
            val word = balanceWord.all(before).lastOrNull() ?: return false
            return word.start > (anyVerb.all(before).lastOrNull()?.start ?: -1)
        }
        fun pick(hits: List<Rx.Hit>, group: Int): Pair<Rx.Hit, Long>? {
            var previous = 0
            val moved = hits.filter { h -> !isBalance(h, previous).also { previous = h.end } }
            // "Autopay is set up for Rs. 75000. Rs. 2.00 has been debited": the figure next to the verb is the one.
            val h = if (verb == null) moved.firstOrNull() else moved.minByOrNull { if (it.end <= verb.start) verb.start - it.end else it.start - verb.end }
            return h?.let { paise(it.group(group)!!) }?.takeIf { it > 0 }?.let { h to it }
        }
        return pick(rupees.all(s), 1)?.let { it.second to "INR" }
            ?: pick(rupeesAfter.all(s), 1)?.let { it.second to "INR" }
            ?: pick(foreign.all(s), 2)?.let { it.second to it.first.group(1)!!.uppercase() }
            ?: bareAmount.first(s)?.group(1)?.let(::paise)?.takeIf { it > 0 }?.let { it to "INR" }
    }

    private class Numbers(val hint: AccountHint? = null, val alias: AccountHint? = null, val isCredit: Boolean = false)

    private fun account(s: String, isWalletLoad: Boolean): Numbers {
        val hits = account.all(s)
        if (hits.isEmpty()) masked.first(s)?.let { return Numbers(AccountHint(it.group(1)!!, false)) }
        val credit = creditCard.test(s) && !isWalletLoad
        fun hint(h: Rx.Hit) = AccountHint(h.group(3)!!, h.group(1)!!.lowercase().let { it.endsWith("card") || it == "cc" })
        val first = hits.firstOrNull() ?: return Numbers(isCredit = credit)
        val hint = hint(first)
        val isCredit = credit && hint.isCard
        val second = hits.getOrNull(1)
        val alias = if (second != null && hint(second).isCard != hint.isCard && !isCredit) {
            val between = s.substring(first.end, second.start).lowercase()
            if (" to " in between || "credited" in between) null else hint(second)
        } else null
        return Numbers(hint, alias, isCredit)
    }

    private class Payee(val name: String? = null, val vpa: String? = null, val isCash: Boolean = false)

    private fun payee(s: String, direction: Direction): Payee {
        val handle = vpa.first(s)?.group(0)?.lowercase()
        if (direction == Direction.Debit && cash.test(s)) return Payee(vpa = handle, isCash = true)
        fun shown(raw: String) = Merchants.display(raw).takeIf { n -> n.count { it.isLetter() } >= 2 }
        narration.first(s)?.group(1)?.let { raw ->
            if (cheque.test(raw)) return Payee("Cheque", handle)
            // A transfer's name follows its code; other entries lead with what they are.
            val parts = raw.split("-").filter { p -> p.any { it.isLetter() } }
            shown((if (bankTransfer.test(raw)) parts.lastOrNull() else parts.firstOrNull()) ?: raw)?.let { return Payee(it, handle) }
        }
        val order = listOf(upiName, upiNameOnly, prepaidUse) + if (direction == Direction.Debit) listOf(icici, onAfterDate, to, at, info) else listOf(neftName, from, info, at)
        for (rx in order) {
            val raw = rx.first(s)?.group(1) ?: continue
            if ("@" in raw || handle?.startsWith(raw.lowercase()) == true) continue
            shown(raw)?.let { return Payee(it, handle) }
        }
        return Payee(vpa = handle)
    }

    /** The day the text itself names, and whether it gave a time too. */
    private fun date(s: String, received: Long): Pair<Long?, Boolean> {
        val none = null to false
        val year: Int; val month: Int; val day: Int; val stop: Int
        val iso = ymd.first(s)
        if (iso != null) {
            year = iso.group(1)!!.toInt(); month = iso.group(2)!!.toInt(); day = iso.group(3)!!.toInt(); stop = iso.end
        } else {
            val h = listOfNotNull(dmy.first(s), dMMMy.first(s)).minByOrNull { it.start } ?: return none
            day = h.group(1)!!.toInt()
            month = h.group(2)!!.toIntOrNull() ?: (months.indexOf(h.group(2)!!.lowercase()) + 1)
            year = h.group(3)!!.toInt().let { if (it < 100) it + 2000 else it }
            stop = h.end
        }
        val date = try { LocalDate.of(year, month, day) } catch (_: DateTimeException) { return none }
        // A late SMS keeps its real day. Anything further off is a misread, such as a card expiry.
        if (ChronoUnit.DAYS.between(date, received.localDate(india)) !in 0..10) return none
        val t = time.first(s.substring(stop))
        var hour = t?.group(1)?.toInt() ?: 24
        val minute = t?.group(2)?.toInt() ?: 0; val second = t?.group(3)?.toInt() ?: 0
        if (hour >= 24 || minute > 59 || second > 59) return date.atTime(12, 0).atZone(india).toInstant().toEpochMilli() to false
        if (t?.group(4)?.lowercase() == "pm" && hour < 12) hour += 12
        if (t?.group(4)?.lowercase() == "am" && hour == 12) hour = 0
        return date.atTime(hour, minute, second).atZone(india).toInstant().toEpochMilli() to true
    }
}
