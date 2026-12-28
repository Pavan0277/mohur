package app.mohur.core

/** The only SMS senders Mohur listens to: banks, cards and wallets. Everyone else, spam included, is never even opened. */
object Senders {
    /** Sender code to bank, as in "AD-BCCBNK-S" and "ICICIT-S". */
    val banks: Map<String, String> by lazy {
        Senders::class.java.getResourceAsStream("/banks.txt")!!.bufferedReader().useLines { lines ->
            lines.filter { !it.startsWith("#") }.flatMap { l -> l.substringAfter(" | ").split(" ").map { it to l.substringBefore(" | ") } }.toMap()
        }
    }

    /** Sender code to wallet. These also text about other things, so only their wallet or prepaid card messages count. */
    val wallets = mapOf(
        "JUSPAY" to "Amazon Pay", "QCAMZN" to "Amazon Pay", "MOBIKW" to "MobiKwik", "PAYZAP" to "PayZapp", "IPAYTM" to "Paytm", "PHONPE" to "PhonePe",
        "LZYPAY" to "LazyPay", "PLUXEE" to "Pluxee",
    )

    private val walletWords = Rx("""\bwallet\b|\bprepaid card\b|\bapay balance\b|\blazypay\b|\bpluxee\b""")
    internal fun isWallet(text: String) = walletWords.test(text)

    /** The whole sender has to be one of the registered codes, or one the user picked. A look-alike, a phone number or an offers sender ("-P") never is. */
    fun knows(sender: String?, picked: Set<String> = emptySet()): Boolean {
        if (sender == null || Banks.isPromo(sender)) return false
        val code = Banks.code(sender) ?: return false
        return code in banks || code in wallets || code in picked
    }

    fun accepts(a: RawAlert, picked: Set<String> = emptySet()) = knows(a.sender, picked) && (Banks.code(a.sender) !in wallets || isWallet(a.text))
}

object Banks {
    private class Bank(val name: String, code: String, text: String) { val code = Rx(code); val text = Rx(text) }

    /** Display name, fragment of the SMS header, name as written in the text. */
    private val table = listOf(
        Bank("BCCB", "bccb", "bassein catholic|\\bbccb\\b"), Bank("SBI Card", "sbicrd|sbicard", "sbi (?:credit )?card"),
        Bank("HDFC Bank", "hdfc", "hdfc"), Bank("ICICI Bank", "icici", "icici"), Bank("Axis Bank", "axis", "axis bank"),
        Bank("Kotak", "kotak", "kotak"), Bank("SBI", "sbi", "\\bsbi\\b|state bank"), Bank("Canara Bank", "canbnk|canara", "canara"),
        Bank("PNB", "pnb", "\\bpnb\\b|punjab national"), Bank("Bank of Baroda", "bobtxn|bobsms|bobcrd|bobfin|barod|bobone", "bank of baroda|\\bbob\\b"),
        Bank("Union Bank", "union", "union bank"), Bank("IDFC FIRST", "idfc", "idfc"), Bank("IndusInd", "indus", "indusind"),
        Bank("Yes Bank", "yesb", "yes bank"), Bank("Federal Bank", "fedbnk|federal", "federal bank"), Bank("IDBI Bank", "idbi", "idbi"),
        Bank("Bank of India", "boiind|bankofindia", "bank of india|\\bboi\\b"), Bank("Central Bank", "centbk|cbin", "central bank"),
        Bank("Indian Bank", "indbnk|indianbank", "indian bank"), Bank("RBL Bank", "rbl", "\\brbl\\b"), Bank("AU Bank", "aubank|aubnk", "au (?:small finance )?bank"),
        Bank("Indian Overseas", "iobchn|iob", "indian overseas|\\biob\\b"), Bank("Standard Chartered", "scbank|scbl|stanc", "standard chartered|stanchart"),
        Bank("HSBC", "hsbc", "\\bhsbc\\b"), Bank("Amex", "amex|americanexpress", "american express|\\bamex\\b"), Bank("DBS", "dbs", "\\bdbs\\b|digibank"),
        Bank("Bandhan Bank", "bandhn|bandhan", "bandhan"), Bank("UCO Bank", "ucobnk|ucobk", "\\buco\\b"), Bank("Karnataka Bank", "karbnk|ktkbnk", "karnataka bank"),
        Bank("KVB", "kvbank|kvb", "karur vysya|\\bkvb\\b"), Bank("South Indian Bank", "sibsms|sibl", "south indian bank"),
        Bank("Airtel Bank", "airbnk", "airtel payments bank"), Bank("India Post Bank", "ippb", "\\bippb\\b"), Bank("OneCard", "onecrd|onecard", "onecard"),
        Bank("Jupiter", "jupitr|jupiter", "jupiter"), Bank("slice", "slice", "\\bslice\\b"),
    )

    /** Some phones show the header without its two-letter operator prefix. */
    private val header = Rx("""^(?:[A-Z]{2}-)?((?=[0-9]*[A-Z])[A-Z0-9]{3,9})(?:-[A-Z])?$""")
    private val promoHeader = Rx("""^(?:[A-Z]{2}-)?[A-Z0-9]{3,9}-P$""")

    /** "by UPI/DR/634512345678/AXIS BANK LTD Clear bal": a name in there is the payee's, not this bank's. */
    private val narration = Rx("""\bby\s+(?!rs\b|inr\b|₹|\d)[^\n]+?(?=\s(?:\w+\s+)?bal(?:ance)?\b)""")

    /** The sender's own code: "AD-XYZBNK-S" is XYZBNK. Null for people and email addresses. */
    fun code(sender: String?): String? = sender?.let { header.first(it)?.group(1)?.uppercase() }
    fun isPromo(sender: String) = promoHeader.test(sender)

    internal fun withoutNarration(s: String): String = narration.first(s)?.let { s.removeRange(it.start, it.end) } ?: s

    /** Trust the sender first: the text often names the *other* person's bank too. */
    internal fun identify(sender: String?, text: String): String? {
        if (!sender.isNullOrEmpty()) (Senders.banks[code(sender)] ?: table.firstOrNull { it.code.test(sender) }?.name)?.let { return it }
        return table.mapNotNull { b -> b.text.first(text)?.let { b.name to it.start } }.minByOrNull { it.second }?.first
    }
}
