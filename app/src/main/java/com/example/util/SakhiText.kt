package com.example.util

import com.example.data.AppLanguage
import com.example.data.EvidenceSource
import com.example.data.EvidenceStrength
import com.example.data.OrderStatus
import com.example.data.OrderTrustLevel
import com.example.data.PaymentVerdict
import com.example.data.ScamReason
import com.example.data.ScamTip
import com.google.firebase.Timestamp
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Locale

fun formatPkr(amount: Long): String {
    val formatter = NumberFormat.getNumberInstance(Locale.US)
    return "Rs. ${formatter.format(amount)}"
}

fun formatShortDate(timestamp: Timestamp?): String {
    val date = (timestamp ?: Timestamp.now()).toDate()
    val fmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.US)
    return fmt.format(date)
}

fun bi(lang: AppLanguage, en: String, romanUrdu: String): String =
    if (lang == AppLanguage.ROMAN_URDU) romanUrdu else en

fun verdictTitle(verdict: PaymentVerdict, lang: AppLanguage): String = when (verdict) {
    PaymentVerdict.SAFE -> bi(lang, "Looks Safe & Complete", "Mehfooz Aur Mukammal Lagta Hai")
    PaymentVerdict.INCOMPLETE -> bi(lang, "Incomplete Payment!", "Adhoori Payment!")
    PaymentVerdict.SCAM_ALERT -> bi(lang, "Scam Alert! Do Not Ship", "Scam Alert! Parcel Na Bhejein")
}

fun verdictBadge(verdict: PaymentVerdict, lang: AppLanguage): String = when (verdict) {
    PaymentVerdict.SAFE -> bi(lang, "SAFE", "SAFE")
    PaymentVerdict.INCOMPLETE -> bi(lang, "SHORT PAID", "KAM PAISAY")
    PaymentVerdict.SCAM_ALERT -> bi(lang, "SCAM ALERT", "SCAM ALERT")
}

fun orderStatusLabel(status: OrderStatus, lang: AppLanguage): String = when (status) {
    OrderStatus.PENDING -> bi(lang, "Unpaid", "Ada Nahi Hua")
    OrderStatus.PARTIAL -> bi(lang, "Partial Paid", "Adha Ada Hua")
    OrderStatus.PAID -> bi(lang, "Fully Paid", "Poora Ada Hua")
    OrderStatus.EXPIRED -> bi(lang, "Expired", "Waqt Khatam")
    OrderStatus.DISPUTED -> bi(lang, "Disputed", "Tanaza Hai")
}

fun orderTrustLabel(trust: OrderTrustLevel, lang: AppLanguage): String = when (trust) {
    OrderTrustLevel.VERIFIED -> bi(lang, "Verified (Phone)", "Verified (Phone)")
    OrderTrustLevel.UNCONFIRMED -> bi(lang, "Unconfirmed", "Tasdeeq Baqi")
    OrderTrustLevel.RED_FLAG -> bi(lang, "Red Flag", "Khatra Alert")
}

fun evidenceStrengthLabel(strength: EvidenceStrength, source: EvidenceSource, lang: AppLanguage): String =
    when {
        source == EvidenceSource.NOTIFICATION && strength == EvidenceStrength.STRONG ->
            bi(lang, "Strong (Wallet Notification)", "Mazboot (Wallet Notification)")
        source == EvidenceSource.SMS || strength == EvidenceStrength.MEDIUM ->
            bi(lang, "Medium (Official SMS)", "Darmiyana (Official SMS)")
        else ->
            bi(lang, "Weak (Buyer Receipt)", "Kamzor (Buyer Receipt)")
    }

fun scamReasonLabel(reason: ScamReason, lang: AppLanguage): String = when (reason) {
    ScamReason.FAKE_RECEIPT -> bi(lang, "Forged Screenshot", "Jaali Screenshot")
    ScamReason.FAKE_SMS -> bi(lang, "Fake Payment SMS", "Jaali Payment SMS")
    ScamReason.INCOMPLETE_PAYMENT -> bi(lang, "Incomplete Payment", "Adhoori Payment")
    ScamReason.OTHER -> bi(lang, "Other Scam", "Doosra Dhoka")
}

val pakistanScamTips: List<ScamTip> = listOf(
    ScamTip(
        id = "tip_sms_codes",
        titleEn = "Check Official SMS Numbers Only",
        titleUrdu = "Sirf Asli SMS Number Check Karein",
        bodyEn = "Real EasyPaisa alerts ONLY come from 3737 and JazzCash ONLY from 8558. If a message comes from a normal 03XX mobile number, it is 100% FAKE!",
        bodyUrdu = "Asli EasyPaisa SMS sirf 3737 se aur JazzCash sirf 8558 se aata hai. Agar kisi aam 03XX mobile number se payment ka SMS aaye toh woh bilkul FAKE hai!",
        badgeEn = "3737 / 8558",
        badgeUrdu = "3737 / 8558",
        highlightTag = "SMS"
    ),
    ScamTip(
        id = "tip_check_app",
        titleEn = "Never Trust Screenshots Alone",
        titleUrdu = "Sirf Screenshot Par Bharosa Na Karein",
        bodyEn = "Scammers use fake receipt apps to edit amounts in 10 seconds. Before packing or handing over the parcel, always open your own EasyPaisa, JazzCash, or Bank app to see your updated balance.",
        bodyUrdu = "Dhokebaaz 10 second mein fake receipt app se rakam badal dete hain. Parcel bhejne se pehle hamesha apni EasyPaisa, JazzCash ya Bank app khol kar apna balance khud check karein.",
        badgeEn = "Verify Balance",
        badgeUrdu = "Balance Check",
        highlightTag = "APP"
    ),
    ScamTip(
        id = "tip_missing_zero",
        titleEn = "Watch Out for the Missing Zero Trick",
        titleUrdu = "Kam Paisay Aur Zero Chupane Ka Dhoka",
        bodyEn = "On a Rs. 3,500 order, a scammer sends Rs. 350 or Rs. 1,500 and rushes you to ship immediately. Always check every digit and track remaining balance here.",
        bodyUrdu = "Rs. 3,500 ke order par dhokebaaz sirf Rs. 350 ya Rs. 1,500 bhej kar jaldi parcel mangwata hai. Hamesha poori rakam aur baqi hisab dhyan se check karein.",
        badgeEn = "Count Digits",
        badgeUrdu = "Rakam Ginein",
        highlightTag = "PKR"
    ),
    ScamTip(
        id = "tip_fake_refund",
        titleEn = "The 'Extra Money Sent' Refund Trap",
        titleUrdu = "'Galti Se Zyada Bhej Diye' Wala Dhoka",
        bodyEn = "If a buyer sends a fake Rs. 10,000 SMS and begs you to urgently transfer Rs. 7,000 back, STOP! Never send money back until your own bank app confirms the money actually arrived.",
        bodyUrdu = "Agar koi fake Rs. 10,000 ka SMS bhej kar bole ke galti se zyada bhej diye aur foran wapis bhejein, toh RUK JAYEIN! Jab tak apni app mein paisay na aayein, kabhi wapis na bhejein.",
        badgeEn = "No Fast Refunds",
        badgeUrdu = "Foran Wapis Na Dein",
        highlightTag = "TRAP"
    )
)
