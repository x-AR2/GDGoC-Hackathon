package com.example.payment.capture

import com.example.data.EvidenceStrength
import com.example.data.ParserConfidence
import com.example.payment.parser.ParsedPaymentResult
import com.example.payment.parser.PaymentDirection
import com.example.payment.parser.PaymentParserRegistry
import com.example.payment.parser.SmsSenderEvaluation
import com.example.payment.parser.SmsSenderPolicy
import com.example.payment.parser.TextNormalizerAndHasher
import com.example.data.EvidenceSource as EvidenceChannel

sealed interface RawEvidenceInput {
    data class NotificationInput(
        val packageName: String,
        val title: String,
        val body: String,
        val receivedAtMs: Long,
        val customAppLabel: String = "Bank App"
    ) : RawEvidenceInput

    data class SmsInput(
        val senderId: String,
        val body: String,
        val receivedAtMs: Long,
        val allowlistedSenders: Set<String>
    ) : RawEvidenceInput

    data class ReceiptInput(
        val parsed: ParsedPaymentResult
    ) : RawEvidenceInput

    data class SimulatorInput(
        val channel: EvidenceChannel,
        val provider: String,
        val amountPkr: Long,
        val senderName: String,
        val senderPhoneOrId: String,
        val transactionId: String,
        val timestampMs: Long,
        val rawSummaryText: String = "",
        val extractedOrderRef: String = "",
        val parserConfidence: ParserConfidence = ParserConfidence.HIGH
    ) : RawEvidenceInput
}

data class CapturedEvidence(
    val parsed: ParsedPaymentResult?,
    val isSynthetic: Boolean,
    val contentHash: String,
    val combinedRawText: String = "",
    val providerHint: String = "",
    val packageOrSender: String = "",
    val smsEvaluation: SmsSenderEvaluation? = null
)

/**
 * Abstraction over all payment evidence producers (Notification listener, SMS receiver/scanner,
 * receipt cross-check, and sandbox simulator). Downstream dedupe, matcher, notifications,
 * confirm sheet, and order states treat all CapturedEvidence identically while isolating
 * isSynthetic records.
 */
interface EvidenceSource {
    val sourceId: String
    val channel: EvidenceChannel
    val isSynthetic: Boolean

    fun capture(input: RawEvidenceInput): CapturedEvidence?
}

object NotificationSource : EvidenceSource {
    override val sourceId: String = "notification_listener"
    override val channel: EvidenceChannel = EvidenceChannel.NOTIFICATION
    override val isSynthetic: Boolean = false

    override fun capture(input: RawEvidenceInput): CapturedEvidence? {
        val notif = input as? RawEvidenceInput.NotificationInput ?: return null
        if (notif.packageName in PaymentWatcherPrefs.BLOCKED_MESSAGING_PACKAGES) return null

        val combined = listOf(notif.title.trim(), notif.body.trim())
            .filter { it.isNotBlank() }
            .joinToString(" ")
        if (combined.isBlank()) return null

        val contentHash = TextNormalizerAndHasher.sha256Hex(
            TextNormalizerAndHasher.normalizeForHash(combined)
        )
        val parsed = PaymentParserRegistry.parseNotification(
            packageName = notif.packageName,
            title = notif.title,
            body = notif.body,
            receivedAtMs = notif.receivedAtMs,
            customAppLabel = notif.customAppLabel
        )
        val providerHint = parsed?.provider
            ?: PaymentParserRegistry.resolveProviderForPackage(notif.packageName)?.displayName
            ?: notif.customAppLabel

        return CapturedEvidence(
            parsed = parsed,
            isSynthetic = false,
            contentHash = contentHash,
            combinedRawText = combined,
            providerHint = providerHint,
            packageOrSender = notif.packageName
        )
    }
}

object SmsSource : EvidenceSource {
    override val sourceId: String = "sms_receiver_and_scanner"
    override val channel: EvidenceChannel = EvidenceChannel.SMS
    override val isSynthetic: Boolean = false

    override fun capture(input: RawEvidenceInput): CapturedEvidence? {
        val sms = input as? RawEvidenceInput.SmsInput ?: return null
        if (sms.senderId.isBlank() || sms.body.isBlank()) return null

        val (eval, parsed) = PaymentParserRegistry.parseSms(
            senderId = sms.senderId,
            body = sms.body,
            receivedAtMs = sms.receivedAtMs,
            allowlistedSenders = sms.allowlistedSenders
        )
        val contentHash = TextNormalizerAndHasher.sha256Hex(
            TextNormalizerAndHasher.normalizeForHash(sms.body)
        )
        val providerHint = parsed?.provider
            ?: PaymentParserRegistry.resolveProviderForSmsSender(sms.senderId)?.displayName
            ?: sms.senderId

        return CapturedEvidence(
            parsed = parsed,
            isSynthetic = false,
            contentHash = contentHash,
            combinedRawText = sms.body,
            providerHint = providerHint,
            packageOrSender = eval.normalizedSender,
            smsEvaluation = eval
        )
    }
}

class ReceiptSource(
    override val isSynthetic: Boolean = false
) : EvidenceSource {
    override val sourceId: String = "receipt_upload_or_crosscheck"
    override val channel: EvidenceChannel = EvidenceChannel.RECEIPT

    override fun capture(input: RawEvidenceInput): CapturedEvidence? {
        val receipt = input as? RawEvidenceInput.ReceiptInput ?: return null
        return CapturedEvidence(
            parsed = receipt.parsed.copy(
                source = EvidenceChannel.RECEIPT,
                strength = EvidenceStrength.WEAK
            ),
            isSynthetic = isSynthetic,
            contentHash = receipt.parsed.contentHash,
            providerHint = receipt.parsed.provider
        )
    }

    companion object {
        val Live = ReceiptSource(isSynthetic = false)
        val Sandbox = ReceiptSource(isSynthetic = true)
    }
}

class SimulatorSource(
    override val channel: EvidenceChannel
) : EvidenceSource {
    override val sourceId: String = "sandbox_simulator_${channel.name.lowercase()}"
    override val isSynthetic: Boolean = true

    override fun capture(input: RawEvidenceInput): CapturedEvidence? {
        val sim = input as? RawEvidenceInput.SimulatorInput ?: return null
        val activeChannel = sim.channel
        val summaryLine = sim.rawSummaryText.ifBlank {
            "${sim.provider} Rs ${sim.amountPkr} from ${sim.senderName} TID ${sim.transactionId}"
        }
        val hashInput = TextNormalizerAndHasher.normalizeForHash(
            "SIM:${activeChannel.name}|${sim.provider}|${sim.amountPkr}|${sim.senderName}|${sim.transactionId}|${sim.timestampMs}"
        )
        val contentHash = TextNormalizerAndHasher.sha256Hex(hashInput)

        if (activeChannel == EvidenceChannel.SMS && sim.senderPhoneOrId.isNotBlank()) {
            val normalizedSenders = SmsSenderPolicy.DEFAULT_OFFICIAL_SENDERS
            val eval = SmsSenderPolicy.evaluateIncomingSms(
                rawSender = sim.senderPhoneOrId,
                rawBody = summaryLine,
                allowlistedSenders = normalizedSenders
            )
            if (eval.triggerFakeAlertWarning) {
                return CapturedEvidence(
                    parsed = null,
                    isSynthetic = true,
                    contentHash = contentHash,
                    combinedRawText = summaryLine,
                    providerHint = sim.provider,
                    packageOrSender = eval.normalizedSender,
                    smsEvaluation = eval
                )
            }
        }

        val cleanPhoneDigits = sim.senderPhoneOrId.filter { it.isDigit() }
        val maskedPhone = if (cleanPhoneDigits.length >= 7) {
            TextNormalizerAndHasher.maskPhone(cleanPhoneDigits)
        } else {
            sim.senderPhoneOrId.take(24)
        }

        val strength = when (activeChannel) {
            EvidenceChannel.NOTIFICATION -> EvidenceStrength.STRONG
            EvidenceChannel.SMS -> EvidenceStrength.MEDIUM
            EvidenceChannel.RECEIPT -> EvidenceStrength.WEAK
        }

        val parsed = ParsedPaymentResult(
            amountPkr = sim.amountPkr.coerceAtLeast(0L),
            amountDecimalFormatted = "${sim.amountPkr.coerceAtLeast(0L)}.00",
            senderName = sim.senderName.trim().take(80),
            senderPhoneRaw = cleanPhoneDigits,
            senderPhoneMasked = maskedPhone,
            transactionId = sim.transactionId.trim().uppercase(),
            timestampMs = sim.timestampMs,
            direction = PaymentDirection.INCOMING,
            provider = sim.provider.ifBlank { "EasyPaisa" },
            source = activeChannel,
            strength = strength,
            parserId = "simulator_${activeChannel.name.lowercase()}_v1",
            parserVersion = 1,
            parserConfidence = sim.parserConfidence,
            contentHash = contentHash,
            extractedOrderRef = sim.extractedOrderRef,
            requiresFieldReview = sim.parserConfidence == ParserConfidence.LOW
        )

        return CapturedEvidence(
            parsed = parsed,
            isSynthetic = true,
            contentHash = contentHash,
            combinedRawText = summaryLine,
            providerHint = sim.provider,
            packageOrSender = sim.senderPhoneOrId.ifBlank { sim.provider }
        )
    }
}
