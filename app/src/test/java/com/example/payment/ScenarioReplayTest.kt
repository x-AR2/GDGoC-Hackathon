package com.example.payment

import com.example.data.EvidenceSource
import com.example.data.EvidenceStrength
import com.example.data.MatchState
import com.example.data.OrderStatus
import com.example.data.OrderTrustLevel
import com.example.data.ParserConfidence
import com.example.payment.matcher.DedupeResult
import com.example.payment.matcher.EvidenceSnapshot
import com.example.payment.matcher.MatchOutcomeType
import com.example.payment.matcher.OrderSnapshot
import com.example.payment.matcher.PaymentEvidenceMatcher
import com.example.payment.parser.SmsSenderPolicy
import com.example.payment.parser.TextNormalizerAndHasher
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Pure JVM test runner that discovers and replays every JSON scenario file in /scenarios
 * against PaymentEvidenceMatcher and SmsSenderPolicy with zero Android dependencies.
 */
class ScenarioReplayTest {

    @Test
    fun `replay all JSON scenario files against matcher and fail cleanly on mismatch`() {
        val dir = locateScenariosDir()
        val files = dir.listFiles { f -> f.isFile && f.extension.equals("json", ignoreCase = true) }
            ?.sortedBy { it.name }
            ?: emptyList()

        if (files.isEmpty()) {
            fail("No .json scenario files found in ${dir.absolutePath}")
        }

        val failures = mutableListOf<String>()
        for (file in files) {
            try {
                replaySingleScenario(file)
            } catch (err: AssertionError) {
                failures.add("${file.name}: ${err.message}")
            } catch (err: Exception) {
                failures.add("${file.name}: [${err::class.java.simpleName}] ${err.message}")
            }
        }

        if (failures.isNotEmpty()) {
            fail("Scenario replay failed (${failures.size}/${files.size}):\n" + failures.joinToString("\n"))
        }
    }

    private fun replaySingleScenario(file: File) {
        val root = SimpleJsonParser(file.readText()).parseObject()
        val scenarioName = root.str("name", file.name)
        val evalMode = root.str("evaluationMode", "MATCHER")
        val nowMs = root.long("nowMs", 1_700_003_600_000L)
        val graceMs = root.long("gracePeriodMs", PaymentEvidenceMatcher.DEFAULT_GRACE_PERIOD_MS)

        val orders = root.objList("orders").map { o ->
            OrderSnapshot(
                id = o.str("id"),
                customerName = o.str("customerName"),
                customerPhone = o.str("customerPhone"),
                orderRef = o.str("orderRef"),
                totalAmount = o.long("totalAmount"),
                paidAmount = o.long("paidAmount"),
                status = OrderStatus.valueOf(o.str("status", "PENDING")),
                createdAtMs = o.long("createdAtMs"),
                expiresAtMs = o.long("expiresAtMs"),
                trustLevel = OrderTrustLevel.valueOf(o.str("trustLevel", "UNCONFIRMED")),
                isSynthetic = o.bool("isSynthetic", true)
            )
        }

        val evidenceStore = root.objList("existingEvidence").map { parseEvidence(it) }.toMutableList()
        val events = root.objList("events")
        if (events.isEmpty()) {
            fail("[$scenarioName] Scenario contains no events.")
        }

        var lastDedupeAction = "NEW"
        var lastEvaluatedEvent: EvidenceSnapshot? = null
        var spoofTriggered = false
        var personalOrSpoofed = false

        for (rawEv in events) {
            val smsSender = rawEv.str("smsSender")
            val rawBody = rawEv.str("rawBody")
            val source = EvidenceSource.valueOf(rawEv.str("source", "NOTIFICATION"))

            if (source == EvidenceSource.SMS && smsSender.isNotBlank()) {
                val bodyForPolicy = rawBody.ifBlank {
                    "${rawEv.str("provider")} Rs ${rawEv.long("amountPkr")} TID ${rawEv.str("transactionId")}"
                }
                val smsEval = SmsSenderPolicy.evaluateIncomingSms(
                    rawSender = smsSender,
                    rawBody = bodyForPolicy
                )
                if (!smsEval.allowedAsEvidence && smsEval.isPersonalMobileNumber) {
                    personalOrSpoofed = true
                    spoofTriggered = smsEval.triggerFakeAlertWarning
                }
            }

            val incomingSnap = parseEvidence(rawEv)
            when (val dedupe = PaymentEvidenceMatcher.deduplicateAndMerge(incomingSnap, evidenceStore)) {
                is DedupeResult.NewEvidence -> {
                    lastDedupeAction = "NEW"
                    evidenceStore.add(dedupe.evidence)
                    lastEvaluatedEvent = dedupe.evidence
                }
                is DedupeResult.UpgradeMerge -> {
                    lastDedupeAction = "UPGRADE_MERGE"
                    val idx = evidenceStore.indexOfFirst { it.id == dedupe.existingId }
                    if (idx >= 0) evidenceStore[idx] = dedupe.merged else evidenceStore.add(dedupe.merged)
                    lastEvaluatedEvent = dedupe.merged
                }
                is DedupeResult.DuplicateIgnored -> {
                    lastDedupeAction = "DUPLICATE_IGNORED"
                    val existing = evidenceStore.firstOrNull { it.id == dedupe.existingId }
                    lastEvaluatedEvent = if (existing?.matchState == MatchState.CONFIRMED) {
                        incomingSnap
                    } else {
                        existing ?: incomingSnap
                    }
                }
            }
        }

        val activeEvent: EvidenceSnapshot = lastEvaluatedEvent
            ?: throw AssertionError("[$scenarioName] No active event after replay.")
        val expected: JsonObj = root.obj("expected")
            ?: throw AssertionError("[$scenarioName] Missing 'expected' object.")

        expected.optStr("dedupeAction")?.let { wantAction ->
            if (lastDedupeAction != wantAction) {
                fail("[$scenarioName] Expected dedupeAction='$wantAction' but got '$lastDedupeAction'")
            }
        }
        expected.optBool("triggerFakeAlert")?.let { wantTrigger ->
            if (spoofTriggered != wantTrigger) {
                fail("[$scenarioName] Expected triggerFakeAlert=$wantTrigger but got $spoofTriggered")
            }
        }

        if (evalMode == "RECEIPT_CROSS_CHECK") {
            val targetOrder = orders.firstOrNull()
            val cross = PaymentEvidenceMatcher.crossCheckReceiptWithPhoneEvidence(
                receiptTid = activeEvent.transactionId,
                detectedAmountPkr = activeEvent.amountPkr,
                expectedAmountPkr = targetOrder?.remainingBalance ?: activeEvent.amountPkr,
                linkedOrderId = targetOrder?.id,
                phoneEvidence = evidenceStore.filter { it.id != activeEvent.id },
                isSynthetic = activeEvent.isSynthetic
            )
            val actualOutcome = if (cross.shouldUpgradeToScamAlert || cross.trustLevel == OrderTrustLevel.RED_FLAG) {
                "RED_FLAG"
            } else {
                "MATCHED"
            }
            expected.optStr("outcome")?.let { wantOutcome ->
                if (actualOutcome != wantOutcome) {
                    fail("[$scenarioName] Expected receipt outcome='$wantOutcome' but got '$actualOutcome' (note=${cross.confidenceNoteEn})")
                }
            }
            expected.optStr("trustLevel")?.let { wantTrust ->
                if (cross.trustLevel.name != wantTrust) {
                    fail("[$scenarioName] Expected trustLevel='$wantTrust' but got '${cross.trustLevel.name}'")
                }
            }
            expected.optBool("shouldUpgradeToScamAlert")?.let { wantAlert ->
                if (cross.shouldUpgradeToScamAlert != wantAlert) {
                    fail("[$scenarioName] Expected shouldUpgradeToScamAlert=$wantAlert but got ${cross.shouldUpgradeToScamAlert}")
                }
            }
            return
        }

        val evaluation = PaymentEvidenceMatcher.evaluateMatch(
            evidence = activeEvent,
            orders = orders,
            existingEvidence = evidenceStore,
            nowMs = nowMs,
            gracePeriodMs = graceMs,
            senderPersonalOrSpoofed = personalOrSpoofed
        )

        expected.optStr("outcome")?.let { wantOutcome ->
            val want = MatchOutcomeType.valueOf(wantOutcome)
            if (evaluation.outcome != want) {
                fail("[$scenarioName] Expected outcome=$want but got ${evaluation.outcome} (reason=${evaluation.redFlagReason})")
            }
        }
        expected.optStr("trustLevel")?.let { wantTrust ->
            val want = OrderTrustLevel.valueOf(wantTrust)
            if (evaluation.trustLevel != want) {
                fail("[$scenarioName] Expected trustLevel=$want but got ${evaluation.trustLevel}")
            }
        }
        expected.optInt("candidateCount")?.let { wantCount ->
            if (evaluation.candidates.size != wantCount) {
                fail("[$scenarioName] Expected candidateCount=$wantCount but got ${evaluation.candidates.size}")
            }
        }
        expected.optStr("matchedOrderId")?.let { wantOrderId ->
            val actualOrderId = evaluation.candidates.firstOrNull()?.order?.id.orEmpty()
            if (actualOrderId != wantOrderId) {
                fail("[$scenarioName] Expected matchedOrderId='$wantOrderId' but got '$actualOrderId'")
            }
        }
        expected.optLong("shortfallAfterPkr")?.let { wantShortfall ->
            if (evaluation.shortfallAfterPkr != wantShortfall) {
                fail("[$scenarioName] Expected shortfallAfterPkr=$wantShortfall but got ${evaluation.shortfallAfterPkr}")
            }
        }
        expected.optLong("overpaidDiffPkr")?.let { wantOverpaid ->
            if (evaluation.overpaidDiffPkr != wantOverpaid) {
                fail("[$scenarioName] Expected overpaidDiffPkr=$wantOverpaid but got ${evaluation.overpaidDiffPkr}")
            }
        }
    }

    private fun parseEvidence(m: JsonObj): EvidenceSnapshot {
        val id = m.str("id")
        val source = EvidenceSource.valueOf(m.str("source", "NOTIFICATION"))
        val strength = EvidenceStrength.valueOf(m.str("strength", "STRONG"))
        val provider = m.str("provider", "EasyPaisa")
        val amount = m.long("amountPkr")
        val tid = m.str("transactionId")
        val ts = m.long("receivedAtMs")
        val contentHash = m.str("contentHash").ifBlank {
            TextNormalizerAndHasher.sha256Hex("SCENARIO|$id|${source.name}|$provider|$amount|$tid|$ts")
        }
        return EvidenceSnapshot(
            id = id,
            source = source,
            strength = strength,
            provider = provider,
            amountPkr = amount,
            senderName = m.str("senderName"),
            senderPhoneMasked = m.str("senderPhoneMasked"),
            senderPhoneRaw = m.str("senderPhoneRaw"),
            transactionId = tid,
            receivedAtMs = ts,
            parserId = m.str("parserId", "scenario_fixture_v1"),
            parserConfidence = ParserConfidence.valueOf(m.str("parserConfidence", "HIGH")),
            contentHash = contentHash,
            matchedOrderId = m.str("matchedOrderId"),
            matchState = MatchState.valueOf(m.str("matchState", "UNMATCHED")),
            extractedOrderRef = m.str("extractedOrderRef"),
            isSynthetic = m.bool("isSynthetic", true)
        )
    }

    private fun locateScenariosDir(): File {
        val candidates = listOf(
            File("scenarios"),
            File("../scenarios"),
            File("../../scenarios")
        )
        return candidates.firstOrNull { it.exists() && it.isDirectory }
            ?: error("Unable to locate /scenarios directory from working dir ${File(".").absolutePath}")
    }

    private class JsonObj(val map: Map<String, Any?>) {
        fun str(key: String, default: String = ""): String = (map[key] as? String) ?: default
        fun optStr(key: String): String? = map[key] as? String
        fun long(key: String, default: Long = 0L): Long = (map[key] as? Number)?.toLong() ?: default
        fun optLong(key: String): Long? = (map[key] as? Number)?.toLong()
        fun optInt(key: String): Int? = (map[key] as? Number)?.toInt()
        fun bool(key: String, default: Boolean = false): Boolean = (map[key] as? Boolean) ?: default
        fun optBool(key: String): Boolean? = map[key] as? Boolean
        fun obj(key: String): JsonObj? = (map[key] as? Map<*, *>)?.let {
            @Suppress("UNCHECKED_CAST")
            JsonObj(it as Map<String, Any?>)
        }
        fun objList(key: String): List<JsonObj> {
            val raw = map[key] as? List<*> ?: return emptyList()
            return raw.mapNotNull { item ->
                @Suppress("UNCHECKED_CAST")
                (item as? Map<String, Any?>)?.let { JsonObj(it) }
            }
        }
    }

    private class SimpleJsonParser(private val src: String) {
        private var pos = 0

        fun parseObject(): JsonObj {
            skipWhitespace()
            return JsonObj(readObject())
        }

        private fun readValue(): Any? {
            skipWhitespace()
            if (pos >= src.length) error("Unexpected end of JSON")
            return when (val ch = src[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't', 'f' -> readBoolean()
                'n' -> readNull()
                '-', in '0'..'9' -> readNumber()
                else -> error("Unexpected token '$ch' at index $pos")
            }
        }

        private fun readObject(): Map<String, Any?> {
            expect('{')
            val out = linkedMapOf<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return out
            }
            while (true) {
                skipWhitespace()
                val key = readString()
                skipWhitespace()
                expect(':')
                val value = readValue()
                out[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return out
                    }
                    else -> error("Expected ',' or '}' at index $pos")
                }
            }
        }

        private fun readArray(): List<Any?> {
            expect('[')
            val out = mutableListOf<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                return out
            }
            while (true) {
                out.add(readValue())
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return out
                    }
                    else -> error("Expected ',' or ']' at index $pos")
                }
            }
        }

        private fun readString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        val esc = src.getOrNull(pos++) ?: error("Unterminated escape")
                        when (esc) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                val hex = src.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            error("Unterminated JSON string")
        }

        private fun readNumber(): Number {
            val start = pos
            if (src[pos] == '-') pos++
            while (pos < src.length && (src[pos].isDigit() || src[pos] == '.' || src[pos] == 'e' || src[pos] == 'E' || src[pos] == '+' || src[pos] == '-')) {
                if ((src[pos] == '-' || src[pos] == '+') && pos != start && src[pos - 1] != 'e' && src[pos - 1] != 'E') break
                pos++
            }
            val token = src.substring(start, pos)
            return if (token.contains('.') || token.contains('e') || token.contains('E')) {
                token.toDouble()
            } else {
                token.toLong()
            }
        }

        private fun readBoolean(): Boolean {
            return if (src.startsWith("true", pos)) {
                pos += 4
                true
            } else if (src.startsWith("false", pos)) {
                pos += 5
                false
            } else {
                error("Invalid boolean at index $pos")
            }
        }

        private fun readNull(): Any? {
            if (src.startsWith("null", pos)) {
                pos += 4
                return null
            }
            error("Invalid null at index $pos")
        }

        private fun expect(ch: Char) {
            skipWhitespace()
            if (pos >= src.length || src[pos] != ch) {
                error("Expected '$ch' at index $pos")
            }
            pos++
        }

        private fun peek(): Char? = if (pos < src.length) src[pos] else null

        private fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }
    }
}
