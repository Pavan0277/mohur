import Foundation

struct Brand: Sendable { let key: String; let name: String; let category: Category; let kind: Kind }

enum Merchants {
    /// "keyword|keyword=Display". Keywords of four letters or fewer must match a whole word.
    private static let book: [(Category, Kind, [String])] = [
        (.food, .spending, ["swiggy=Swiggy", "zomato=Zomato", "eatsure|faasos=EatSure", "dominos|domino=Domino's", "mcdonald=McDonald's", "kfc=KFC",
                            "burger king|burgerking=Burger King", "pizza hut|pizzahut=Pizza Hut", "starbucks=Starbucks", "blue tokai|bluetokai=Blue Tokai",
                            "third wave|thirdwave=Third Wave Coffee", "chaayos=Chaayos", "chai point|chaipoint=Chai Point", "haldiram=Haldiram's", "subway=Subway",
                            "restaurant=", "cafe=", "bakery=", "dhaba=", "biryani=", "sweets="]),
        (.groceries, .spending, ["instamart=Instamart", "blinkit|grofers=Blinkit", "zepto=Zepto", "bigbasket|bbnow=BigBasket", "dmart|avenue supermarts=DMart", "jiomart=JioMart",
                                 "reliance fresh|reliance smart=Reliance Fresh", "licious=Licious", "country delight=Country Delight", "milkbasket=Milkbasket",
                                 "kirana=", "supermarket=", "provision=", "grocery="]),
        (.travel, .spending, ["uber=Uber", "ola=Ola", "olacabs=Ola", "rapido=Rapido", "namma yatri|nammayatri=Namma Yatri", "irctc=IRCTC", "indigo|interglobe=IndiGo", "air india|airindia=Air India",
                              "akasa=Akasa Air", "redbus=redBus", "makemytrip|make my trip=MakeMyTrip", "goibibo=Goibibo", "cleartrip=Cleartrip", "ixigo=ixigo", "fastag=FASTag", "nhai=NHAI",
                              "metro rail|dmrc|bmrc|bmrcl=Metro", "indian oil|indianoil|iocl=Indian Oil", "bpcl|bharat petroleum=Bharat Petroleum", "hpcl|hindustan petroleum=HP Petrol", "petrol|fuel|filling station=", "parking="]),
        (.health, .spending, ["apollo=Apollo", "1mg=Tata 1mg", "tata1mg=Tata 1mg", "pharmeasy=PharmEasy", "netmeds=Netmeds", "medplus=MedPlus", "practo=Practo", "dr lal|lalpathlabs=Dr Lal PathLabs",
                              "metropolis=Metropolis", "thyrocare=Thyrocare", "cult fit|cultfit|curefit=Cult.fit", "pharmacy|medical|chemist|hospital|clinic|diagnostic="]),
        (.bills, .spending, ["airtel=Airtel", "jio=Jio", "reliance jio=Jio", "vodafone|vi postpaid|vi prepaid=Vi", "bsnl=BSNL", "act fibernet|actcorp=ACT Fibernet", "hathway=Hathway", "tata power|tatapower=Tata Power",
                             "adani electricity=Adani Electricity", "bescom=BESCOM", "mahadiscom|msedcl=Mahavitaran", "bses=BSES", "torrent power=Torrent Power", "mahanagar gas|indraprastha gas|indane|hp gas=Gas",
                             "tata play|tataplay=Tata Play", "electricity|broadband|insurance|premium|recharge="]),
        (.entertainment, .spending, ["netflix=Netflix", "spotify=Spotify", "hotstar|jiohotstar=JioHotstar", "prime video|primevideo=Prime Video", "youtube=YouTube", "bookmyshow=BookMyShow", "pvr=PVR INOX", "inox=PVR INOX",
                                     "sonyliv=SonyLIV", "zee5=ZEE5", "playstation=PlayStation", "steam=Steam", "apple com bill|apple services|itunes=Apple", "google play=Google Play"]),
        (.shopping, .spending, ["amazon|amzn=Amazon", "flipkart=Flipkart", "myntra=Myntra", "ajio=AJIO", "meesho=Meesho", "nykaa=Nykaa", "tata cliq|tatacliq=Tata CLiQ", "croma=Croma", "reliance digital=Reliance Digital",
                                "decathlon=Decathlon", "ikea=IKEA", "zara=Zara", "h m=H&M", "uniqlo=Uniqlo", "lenskart=Lenskart", "shoppers stop=Shoppers Stop", "pantaloons=Pantaloons", "westside=Westside", "zudio=Zudio"]),
        (.home, .spending, ["nobroker=NoBroker", "urban company|urbancompany|urbanclap=Urban Company", "pepperfry=Pepperfry", "house rent|rent payment|society maintenance|mygate="]),
        (.education, .spending, ["udemy=Udemy", "coursera=Coursera", "unacademy=Unacademy", "byjus=BYJU'S", "physics wallah|physicswallah=Physics Wallah", "school|college|university|tuition|academy="]),
        (.other, .transfer, ["cred=CRED", "cred club|credclub=CRED", "cheq=CheQ", "credit card payment|cc payment|card bill|creditcard bill=Card bill"]),
        (.other, .investment, ["zerodha=Zerodha", "groww|nextbillion=Groww", "upstox=Upstox", "dhan=Dhan", "angel one|angelone=Angel One", "indmoney=INDmoney", "kuvera=Kuvera", "coin by zerodha=Zerodha",
                               "indian clearing corp|iccl|nsccl|bse star=Mutual fund", "mutual fund|mutualfund=Mutual fund", "ppf=PPF", "nps=NPS"]),
    ]

    private struct Entry { let word: String; let compact: String; let brand: Brand }
    private static let entries: [Entry] = book.flatMap { category, kind, lines in
        lines.flatMap { line -> [Entry] in
            let halves = line.split(separator: "=", omittingEmptySubsequences: false).map(String.init)
            return halves[0].split(separator: "|").map { k in
                let word = String(k)
                // No display name means a generic word ("cafe"): keep the merchant's own name and key.
                let key = halves[1].isEmpty ? "" : "brand:" + halves[1].lowercased()
                return Entry(word: word, compact: word.replacingOccurrences(of: " ", with: ""),
                             brand: Brand(key: key, name: halves[1], category: category, kind: kind))
            }
        }
    }
    // Named brands before generic words, so "Apollo Pharmacy" is Apollo; longer names first, so Instamart beats Swiggy only when named.
    .sorted { ($0.brand.key.isEmpty ? 1 : 0, -$0.compact.count) < ($1.brand.key.isEmpty ? 1 : 0, -$1.compact.count) }

    static func lookup(_ raw: String) -> Brand? {
        let words = normalise(raw).split(separator: " ").map(String.init)
        // "Amazon Pay wallet" was spent somewhere, not necessarily at Amazon.
        guard !words.isEmpty, words.last != "wallet" else { return nil }
        let set = Set(words), compact = words.joined()
        return entries.first { $0.compact.count <= 4 ? set.contains($0.word) : compact.contains($0.compact) }?.brand
    }

    /// BCCB prints only the first 6 letters, so "blinki" is probably Blinkit. Nothing when they could start shops of two kinds.
    static func cutShort(_ key: String) -> Look? {
        let start = key.replacingOccurrences(of: " ", with: "")
        guard key.count <= 6, start.count >= 5 else { return nil }
        let found = entries.filter { $0.brand.kind == .spending && $0.compact.count > start.count && $0.compact.hasPrefix(start) }.map(\.brand)
        guard let c = found.first?.category, found.allSatisfy({ $0.category == c }) else { return nil }
        let names = Set(found.map(\.name))
        return .shop(c, name: names.count == 1 && names != [""] ? names.first : nil)
    }

    static func normalise(_ s: String) -> String {
        String(s.lowercased().unicodeScalars.map { CharacterSet.alphanumerics.contains($0) ? Character($0) : " " })
            .split(separator: " ").joined(separator: " ")
    }

    private static let gateway = Rx(#"^(?:upi[-/ ]|vpa |paytm\s?\*|razorpay\s?\*|rzp\s?\*|pyu\s?\*|payu\s?\*|bharatpe\s?\*|m/s\.?\s|mr\.?\s|mrs\.?\s|ms\.?\s)+"#)

    /// "RAZORPAY*BLUE TOKAI COFFEE" becomes "Blue Tokai Coffee".
    static func display(_ raw: String) -> String {
        var s = raw.split(whereSeparator: \.isWhitespace).joined(separator: " ")
        if let g = gateway.first(s as NSString) { s = (s as NSString).substring(from: g.end) }
        s = s.trimmingCharacters(in: CharacterSet(charactersIn: " .,-:;*/_'\""))
        let letters = s.filter(\.isLetter)
        if !letters.isEmpty, letters == letters.uppercased() || letters == letters.lowercased() { s = s.lowercased().capitalized }
        return s
    }

    /// Readable name from "blue.tokai@okhdfcbank". QR and phone-number handles stay as they are.
    static func display(vpa: String) -> String {
        let local = vpa.split(separator: "@").first.map(String.init) ?? vpa
        let digits = local.filter(\.isNumber).count
        guard digits < 5, local.count > 2 else { return vpa }
        let words = local.split(whereSeparator: { ".-_".contains($0) }).map { $0.trimmingCharacters(in: .decimalDigits) }.filter { $0.count > 1 }
        return words.isEmpty ? vpa : words.joined(separator: " ").capitalized
    }
}
