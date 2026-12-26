import Foundation

/// Shows how a text is worded without showing what it says: names, places and codes become W, digits become 9.
enum Mask {
    private static let known = Set("""
    a an the is was has have been be will shall would to by for from on at via with of in and or if not no your you we our dear customer user sir madam \
    a/c ac acct account card debit credit prepaid debited credited deducted paid payment pay received receive sent spent used transfer transferred withdrawn deposited reversed refund \
    ref number txn transaction id upi imps neft rtgs atm pos ach nach cash cheque chq avl avbl available bal balance limit clear clr total amount amt inr rs bank ltd using towards \
    call sms block dial dispute report immediately successful successfully failed declined due date bill statement mandate autopay auto standing instruction instructions registered created \
    scheduled request requested otp valid minutes loan emi offer apply click link interest sip fund mutual invest merchant favor favour favouring before after today tomorrow maintain sufficient \
    wallet amazon apay pay slice quadrillion garagepreneurs internet private pvt technologies fintech payments services livquik transcorp pine labs qwikcilver bookmyshow swiggy zepto metro ncmc loaded paytm phonepe mobikwik freecharge simpl lazypay yes balance is loaded load added cashback reward \
    charges charge fee gst min minimum linked e-mandate execute executed processed process presented presentation revoke revoked cancel paused month monthly next subscription
    """.split(whereSeparator: \.isWhitespace).map(String.init))

    static func apply(_ s: String) -> String {
        s.replacing(#/a\/c|e-mandate|[^\W\d_]+|\d/#.ignoresCase()) { m in
            let w = String(m.output)
            return w.first!.isNumber ? "9" : known.contains(w.lowercased()) ? w : "W"
        }
        .replacing(#/W(?:[ .&_\-*]*W)+/#, with: "W+").replacing(#/\s+/#, with: " ")
    }
}
