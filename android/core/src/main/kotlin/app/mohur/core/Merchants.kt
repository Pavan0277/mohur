package app.mohur.core

internal class Brand(val key: String, val name: String, val category: Category, val kind: Kind)

/** A shop a cut-off name probably belongs to. Only ever a suggestion: nothing is sorted until the user says so. */
data class ShopGuess(val category: Category, val name: String?)

internal object Merchants {
    private class Shelf(val category: Category, val kind: Kind, vararg val lines: String)

    /** "keyword|keyword=Display". Keywords of four letters or fewer must match a whole word. */
    private val book = listOf(
        Shelf(Category.Food, Kind.Spending, "swiggy=Swiggy", "zomato=Zomato", "eatsure|faasos=EatSure", "dominos|domino=Domino's", "mcdonald=McDonald's", "kfc=KFC",
            "burger king|burgerking=Burger King", "pizza hut|pizzahut=Pizza Hut", "starbucks=Starbucks", "blue tokai|bluetokai=Blue Tokai",
            "third wave|thirdwave=Third Wave Coffee", "chaayos=Chaayos", "chai point|chaipoint=Chai Point", "haldiram=Haldiram's", "subway=Subway",
            "restaurant=", "cafe=", "bakery=", "dhaba=", "biryani=", "sweets="),
        Shelf(Category.Groceries, Kind.Spending, "instamart=Instamart", "blinkit|grofers=Blinkit", "zepto=Zepto", "bigbasket|bbnow=BigBasket", "dmart|avenue supermarts=DMart", "jiomart=JioMart",
            "reliance fresh|reliance smart=Reliance Fresh", "licious=Licious", "country delight=Country Delight", "milkbasket=Milkbasket",
            "kirana=", "supermarket=", "provision=", "grocery="),
        Shelf(Category.Travel, Kind.Spending, "uber=Uber", "ola=Ola", "olacabs=Ola", "rapido=Rapido", "namma yatri|nammayatri=Namma Yatri", "irctc=IRCTC", "indigo|interglobe=IndiGo", "air india|airindia=Air India",
            "akasa=Akasa Air", "redbus=redBus", "makemytrip|make my trip=MakeMyTrip", "goibibo=Goibibo", "cleartrip=Cleartrip", "ixigo=ixigo", "fastag=FASTag", "nhai=NHAI",
            "metro rail|dmrc|bmrc|bmrcl=Metro", "indian oil|indianoil|iocl=Indian Oil", "bpcl|bharat petroleum=Bharat Petroleum", "hpcl|hindustan petroleum=HP Petrol", "petrol|fuel|filling station=", "parking="),
        Shelf(Category.Health, Kind.Spending, "apollo=Apollo", "1mg=Tata 1mg", "tata1mg=Tata 1mg", "pharmeasy=PharmEasy", "netmeds=Netmeds", "medplus=MedPlus", "practo=Practo", "dr lal|lalpathlabs=Dr Lal PathLabs",
            "metropolis=Metropolis", "thyrocare=Thyrocare", "cult fit|cultfit|curefit=Cult.fit", "pharmacy|medical|chemist|hospital|clinic|diagnostic="),
        Shelf(Category.Bills, Kind.Spending, "airtel=Airtel", "jio=Jio", "reliance jio=Jio", "vodafone|vi postpaid|vi prepaid=Vi", "bsnl=BSNL", "act fibernet|actcorp=ACT Fibernet", "hathway=Hathway", "tata power|tatapower=Tata Power",
            "adani electricity=Adani Electricity", "bescom=BESCOM", "mahadiscom|msedcl=Mahavitaran", "bses=BSES", "torrent power=Torrent Power", "mahanagar gas|indraprastha gas|indane|hp gas=Gas",
            "tata play|tataplay=Tata Play", "electricity|broadband|insurance|premium|recharge="),
        Shelf(Category.Entertainment, Kind.Spending, "netflix=Netflix", "spotify=Spotify", "hotstar|jiohotstar=JioHotstar", "prime video|primevideo=Prime Video", "youtube=YouTube", "bookmyshow=BookMyShow", "pvr=PVR INOX", "inox=PVR INOX",
            "sonyliv=SonyLIV", "zee5=ZEE5", "playstation=PlayStation", "steam=Steam", "apple com bill|apple services|itunes=Apple", "google play=Google Play"),
        Shelf(Category.Shopping, Kind.Spending, "amazon|amzn=Amazon", "flipkart=Flipkart", "myntra=Myntra", "ajio=AJIO", "meesho=Meesho", "nykaa=Nykaa", "tata cliq|tatacliq=Tata CLiQ", "croma=Croma", "reliance digital=Reliance Digital",
            "decathlon=Decathlon", "ikea=IKEA", "zara=Zara", "h m=H&M", "uniqlo=Uniqlo", "lenskart=Lenskart", "shoppers stop=Shoppers Stop", "pantaloons=Pantaloons", "westside=Westside", "zudio=Zudio"),
        Shelf(Category.Home, Kind.Spending, "nobroker=NoBroker", "urban company|urbancompany|urbanclap=Urban Company", "pepperfry=Pepperfry", "house rent|rent payment|society maintenance|mygate="),
        Shelf(Category.Education, Kind.Spending, "udemy=Udemy", "coursera=Coursera", "unacademy=Unacademy", "byjus=BYJU'S", "physics wallah|physicswallah=Physics Wallah", "school|college|university|tuition|academy="),
        Shelf(Category.Other, Kind.Transfer, "cred=CRED", "cred club|credclub=CRED", "cheq=CheQ", "credit card payment|cc payment|card bill|creditcard bill=Card bill"),
        Shelf(Category.Other, Kind.Investment, "zerodha=Zerodha", "groww|nextbillion=Groww", "upstox=Upstox", "dhan=Dhan", "angel one|angelone=Angel One", "indmoney=INDmoney", "kuvera=Kuvera", "coin by zerodha=Zerodha",
            "indian clearing corp|iccl|nsccl|bse star=Mutual fund", "mutual fund|mutualfund=Mutual fund", "ppf=PPF", "nps=NPS"),
    )

    private class Entry(val word: String, val compact: String, val brand: Brand)

    private val entries = book.flatMap { shelf ->
        shelf.lines.flatMap { line ->
            val (words, name) = line.split("=")
            // No display name means a generic word ("cafe"): keep the merchant's own name and key.
            val key = if (name.isEmpty()) "" else "brand:" + name.lowercase()
            words.split("|").map { Entry(it, it.replace(" ", ""), Brand(key, name, shelf.category, shelf.kind)) }
        }
        // Named brands before generic words, so "Apollo Pharmacy" is Apollo; longer names first, so Instamart beats Swiggy only when named.
    }.sortedWith(compareBy({ it.brand.key.isEmpty() }, { -it.compact.length }))

    fun lookup(raw: String): Brand? {
        val words = normalise(raw).split(" ").filter { it.isNotEmpty() }
        // "Amazon Pay wallet" was spent somewhere, not necessarily at Amazon.
        if (words.isEmpty() || words.last() == "wallet") return null
        val compact = words.joinToString("")
        return entries.firstOrNull { if (it.compact.length <= 4) it.word in words else it.compact in compact }?.brand
    }

    /** BCCB prints only the first 6 letters, so "blinki" is probably Blinkit. Nothing when they could start shops of two kinds. */
    fun cutShort(key: String): ShopGuess? {
        val start = key.replace(" ", "")
        if (key.length > 6 || start.length < 5) return null
        val found = entries.filter { it.brand.kind == Kind.Spending && it.compact.length > start.length && it.compact.startsWith(start) }.map { it.brand }
        val category = found.firstOrNull()?.category ?: return null
        if (found.any { it.category != category }) return null
        return ShopGuess(category, found.map { it.name }.distinct().singleOrNull()?.ifEmpty { null })
    }

    fun normalise(s: String) = s.lowercase().map { if (it.isLetterOrDigit() || it.category in marks) it else ' ' }.joinToString("").trim().replace(whitespace, " ")
    private val marks = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK)

    private val gateway = Rx("""^(?:upi[-/ ]|vpa |paytm\s?\*|razorpay\s?\*|rzp\s?\*|pyu\s?\*|payu\s?\*|bharatpe\s?\*|m/s\.?\s|mr\.?\s|mrs\.?\s|ms\.?\s)+""")

    /** "RAZORPAY*BLUE TOKAI COFFEE" becomes "Blue Tokai Coffee". */
    fun display(raw: String): String {
        var s = raw.trim().replace(whitespace, " ")
        gateway.first(s)?.let { s = s.substring(it.end) }
        s = s.trim(*" .,-:;*/_'\"".toCharArray())
        val letters = s.filter { it.isLetter() }
        return if (letters.isNotEmpty() && (letters == letters.uppercase() || letters == letters.lowercase())) capitalised(s) else s
    }

    /** Readable name from "blue.tokai@okhdfcbank". QR and phone-number handles stay as they are. */
    fun displayVpa(vpa: String): String {
        val local = vpa.substringBefore("@")
        if (local.count { it.isDigit() } >= 5 || local.length <= 2) return vpa
        val words = local.split('.', '-', '_').map { w -> w.trim { it.isDigit() } }.filter { it.length > 1 }
        return if (words.isEmpty()) vpa else capitalised(words.joinToString(" "))
    }

    private fun capitalised(s: String): String {
        var previous = ' '
        return s.lowercase().map { c -> (if (previous.isLetter() || previous == '\'') c else c.titlecaseChar()).also { previous = c } }.joinToString("")
    }
}
