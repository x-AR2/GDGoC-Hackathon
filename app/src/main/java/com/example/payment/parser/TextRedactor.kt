package com.example.payment.parser

/**
 * Pure-Kotlin redactor that scrubs names, phone numbers, account/IBAN/CNIC numbers,
 * and transaction IDs before any sample text is shown in the local Sample Collector,
 * exported to a text file, or sent to the optional AI fallback.
 */
object TextRedactor {

    // Bounded non-backtracking regex patterns
    private val IBAN_REGEX = Regex("""\bPK[0-9]{2}[A-Z0-9]{4}[0-9]{16}\b""", RegexOption.IGNORE_CASE)
    private val CNIC_REGEX = Regex("""\b[0-9]{5}-[0-9]{7}-[0-9]\b""")
    private val PHONE_PK_REGEX = Regex("""(?:\+?92|0092|0)?3[0-9]{2}[-\s]?[0-9]{7}\b""")
    private val TID_LABEL_REGEX = Regex(
        """(?i)\b(TID|Trx\s?ID|Txn\s?ID|Transaction\s?ID|Ref(?:\s?No)?|Reference)\s*[:#-]?\s*([A-Z0-9-]{5,32})\b"""
    )
    private val ACCOUNT_LABEL_REGEX = Regex(
        """(?i)\b(A/C|Acc(?:ount)?(?:\s?No)?|IBAN|Wallet|Card)\s*[:#-]?\s*([X*0-9-]{4,24})\b"""
    )
    private val LONG_DIGITS_REGEX = Regex("""\b[0-9]{8,20}\b""")
    private val NAME_AFTER_PREP_REGEX = Regex(
        """(?i)\b(from|by|sender|customer|mr\.?|mrs\.?|ms\.?)\s+([A-Z][a-zA-Z]{1,20}(?:\s+[A-Z][a-zA-Z]{1,20}){0,2})"""
    )
    private val GREETING_NAME_REGEX = Regex(
        """(?i)\b(dear|hi|hello)\s+([A-Z][a-zA-Z]{1,20}(?:\s+[A-Z][a-zA-Z]{1,20}){0,1})"""
    )

    fun redact(rawText: String, knownNames: List<String> = emptyList()): String {
        if (rawText.isBlank()) return ""
        var out = rawText.trim()

        // 1. Explicit known names first (longest first)
        knownNames
            .asSequence()
            .map { it.trim() }
            .filter { it.length >= 3 }
            .sortedByDescending { it.length }
            .forEach { name ->
                out = out.replace(Regex("""\b${Regex.escape(name)}\b""", RegexOption.IGNORE_CASE), "<NAME>")
            }

        // 2. IBAN and CNIC
        out = IBAN_REGEX.replace(out, "<IBAN>")
        out = CNIC_REGEX.replace(out, "<CNIC>")

        // 3. Transaction / Reference IDs
        out = TID_LABEL_REGEX.replace(out) { match ->
            "${match.groupValues[1]} <TID>"
        }

        // 4. Account / Card numbers
        out = ACCOUNT_LABEL_REGEX.replace(out) { match ->
            "${match.groupValues[1]} <ACCOUNT>"
        }

        // 5. Pakistani mobile numbers
        out = PHONE_PK_REGEX.replace(out, "<PHONE>")

        // 6. Any remaining long numeric sequences (TIDs, account numbers)
        out = LONG_DIGITS_REGEX.replace(out, "<ID_NUM>")

        // 7. Names following sender/greeting labels
        out = NAME_AFTER_PREP_REGEX.replace(out) { match ->
            "${match.groupValues[1]} <NAME>"
        }
        out = GREETING_NAME_REGEX.replace(out) { match ->
            "${match.groupValues[1]} <NAME>"
        }

        return out
    }
}
