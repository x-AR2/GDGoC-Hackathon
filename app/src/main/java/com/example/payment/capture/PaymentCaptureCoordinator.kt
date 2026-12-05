package com.example.payment.capture

import android.content.Context
import android.util.Log
import com.example.BuildConfig
import com.example.data.CustomerOrder
import com.example.data.EvidenceStrength
import com.example.data.MatchState
import com.example.data.ParserConfidence
import com.example.data.PaymentAiRepository
import com.example.data.PaymentEvidence
import com.example.data.SakhiFirestoreRepository
import com.example.data.WorkerAiProvider
import com.example.data.toMatcherSnapshot
import com.example.firebase.ensureFirebaseInitialized
import com.example.payment.matcher.MatchEvaluation
import com.example.payment.matcher.MatchOutcomeType
import com.example.payment.matcher.PaymentEvidenceMatcher
import com.example.payment.parser.FakeAlertEvent
import com.example.payment.parser.ParsedPaymentResult
import com.example.payment.parser.PaymentDirection
import com.example.payment.parser.PaymentParserRegistry
import com.example.payment.parser.SmsSenderEvaluation
import com.example.payment.parser.SmsSenderPolicy
import com.example.payment.parser.TextNormalizerAndHasher
import com.example.payment.parser.TextRedactor
import com.example.whatsapp.BotLocalCache
import com.example.whatsapp.BotUrlPolicy
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import java.util.UUID
import com.example.data.EvidenceSource as EvidenceChannel

data class CaptureBatchSummary(
    val newEvidenceCount: Int = 0,
    val mergedCount: Int = 0,
    val fakeAlertCount: Int = 0,
    val matchedCount: Int = 0
)

data class CaptureIngestResult(
    val changed: Boolean = false,
    val evidence: PaymentEvidence? = null,
    val evaluation: MatchEvaluation? = null,
    val isFakeAlert: Boolean = false,
    val dedupeReason: String = ""
)

/**
 * Coordinates evidence ingestion behind the unified EvidenceSource interface, privacy redaction
 * for the opt-in collector, Firestore dedupe/upsert (isolating real vs synthetic records),
 * order matching, and local match notifications. Never logs or persists raw notification/SMS text.
 */
object PaymentCaptureCoordinator {

    private const val TAG = "PaymentCapture"
    private val recentHashes = ArrayDeque<String>()

    suspend fun ingestFromSource(
        context: Context,
        source: EvidenceSource,
        input: RawEvidenceInput,
        existingEvidenceCache: MutableList<PaymentEvidence>? = null,
        existingOrdersCache: List<CustomerOrder>? = null,
        notifyUser: Boolean = true,
        nowMs: Long? = null
    ): CaptureIngestResult {
        val settings = PaymentWatcherPrefs.refresh(context)

        // Real capture stays paused until seller turns it ON; WhatsApp is always blocked.
        if (!source.isSynthetic) {
            if (settings.isPaused) return CaptureIngestResult()
            if (input is RawEvidenceInput.NotificationInput) {
                if (input.packageName in PaymentWatcherPrefs.BLOCKED_MESSAGING_PACKAGES) {
                    return CaptureIngestResult()
                }
                if (input.packageName !in settings.allAllowlistedPackages) {
                    return CaptureIngestResult()
                }
            }
        }

        val signedInUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
            ?: return CaptureIngestResult()
        val ownerUid = BotLocalCache.readOwnerUid(context)
        if (!source.isSynthetic && (ownerUid.isBlank() || ownerUid != signedInUid)) {
            return CaptureIngestResult()
        }

        val captured = source.capture(input) ?: return CaptureIngestResult()

        // Spoofed personal 03XX SMS alert check (applies identically to real SMS and simulator SMS)
        val smsEval = captured.smsEvaluation
        if (smsEval != null && smsEval.triggerFakeAlertWarning) {
            recordSpoofSmsWarning(
                context = context,
                maskedSender = smsEval.normalizedSender,
                timestampMs = (input as? RawEvidenceInput.SmsInput)?.receivedAtMs
                    ?: (input as? RawEvidenceInput.SimulatorInput)?.timestampMs
                    ?: System.currentTimeMillis(),
                notifyUser = notifyUser
            )
            val spoofEval = PaymentEvidenceMatcher.evaluateMatch(
                evidence = com.example.payment.matcher.EvidenceSnapshot(
                    id = "spoof_preview",
                    source = source.channel,
                    strength = EvidenceStrength.MEDIUM,
                    provider = captured.providerHint,
                    amountPkr = (input as? RawEvidenceInput.SimulatorInput)?.amountPkr ?: 0L,
                    senderName = "",
                    senderPhoneMasked = smsEval.normalizedSender,
                    transactionId = "",
                    receivedAtMs = System.currentTimeMillis(),
                    parserId = "spoof_guard_v1",
                    parserConfidence = ParserConfidence.LOW,
                    contentHash = captured.contentHash,
                    isSynthetic = captured.isSynthetic
                ),
                orders = emptyList(),
                senderPersonalOrSpoofed = true
            )
            return CaptureIngestResult(
                changed = false,
                evidence = null,
                evaluation = spoofEval,
                isFakeAlert = true,
                dedupeReason = spoofEval.redFlagReason
            )
        }

        if (smsEval != null && !smsEval.allowedAsEvidence) {
            return CaptureIngestResult()
        }

        if (!captured.isSynthetic && captured.contentHash.isNotBlank()) {
            if (seenRecentlyInMemory("${source.channel.name}:${captured.contentHash}")) {
                return CaptureIngestResult()
            }
        }

        var parsed = captured.parsed
        if (parsed == null &&
            !captured.isSynthetic &&
            settings.aiFallbackEnabled &&
            captured.combinedRawText.isNotBlank() &&
            SmsSenderPolicy.looksLikePaymentAlert(captured.combinedRawText)
        ) {
            val timestamp = when (input) {
                is RawEvidenceInput.NotificationInput -> input.receivedAtMs
                is RawEvidenceInput.SmsInput -> input.receivedAtMs
                is RawEvidenceInput.ReceiptInput -> input.parsed.timestampMs
                is RawEvidenceInput.SimulatorInput -> input.timestampMs
            }
            parsed = runRedactedAiFallback(
                context = context,
                rawText = captured.combinedRawText,
                source = source.channel,
                providerHint = captured.providerHint,
                timestampMs = timestamp,
                contentHash = captured.contentHash
            )
        }

        if (!captured.isSynthetic &&
            settings.sampleCollectorEnabled &&
            captured.combinedRawText.isNotBlank() &&
            SmsSenderPolicy.looksLikePaymentAlert(captured.combinedRawText)
        ) {
            val timestamp = when (input) {
                is RawEvidenceInput.NotificationInput -> input.receivedAtMs
                is RawEvidenceInput.SmsInput -> input.receivedAtMs
                else -> System.currentTimeMillis()
            }
            PaymentWatcherPrefs.addCollectorSampleIfEnabled(
                context = context,
                source = source.channel,
                provider = parsed?.provider ?: captured.providerHint,
                packageOrSender = captured.packageOrSender,
                rawText = captured.combinedRawText,
                knownNames = listOfNotNull(parsed?.senderName?.takeIf { it.isNotBlank() }),
                capturedAtMs = timestamp
            )
        }

        if (parsed == null) return CaptureIngestResult()

        return persistAndMatchParsedPayment(
            context = context,
            uid = signedInUid,
            parsed = parsed,
            isSynthetic = captured.isSynthetic,
            settings = settings,
            existingEvidenceCache = existingEvidenceCache,
            existingOrdersCache = existingOrdersCache,
            notifyUser = notifyUser,
            nowMs = nowMs ?: System.currentTimeMillis()
        )
    }

    suspend fun processWalletNotification(
        context: Context,
        packageName: String,
        title: String,
        body: String,
        receivedAtMs: Long
    ) {
        val settings = PaymentWatcherPrefs.refresh(context)
        val customLabel = settings.customBankPackages[packageName] ?: "Bank App"
        ingestFromSource(
            context = context,
            source = NotificationSource,
            input = RawEvidenceInput.NotificationInput(
                packageName = packageName,
                title = title,
                body = body,
                receivedAtMs = receivedAtMs,
                customAppLabel = customLabel
            ),
            notifyUser = true
        )
    }

    internal fun evaluateAndRecordSpoofSmsPolicy(
        context: Context,
        sender: String,
        body: String,
        timestampMs: Long,
        settings: PaymentWatcherSettings = PaymentWatcherPrefs.refresh(context),
        notifyUser: Boolean = true
    ): Pair<SmsSenderEvaluation, ParsedPaymentResult?> {
        val allowlisted = settings.allowlistedSmsSenders.map { SmsSenderPolicy.normalizeSenderId(it) }.toSet()
        val result = PaymentParserRegistry.parseSms(
            senderId = sender,
            body = body,
            receivedAtMs = timestampMs,
            allowlistedSenders = allowlisted
        )
        val eval = result.first
        if (eval.triggerFakeAlertWarning) {
            recordSpoofSmsWarning(context, eval.normalizedSender, timestampMs, notifyUser)
        }
        return result
    }

    private fun recordSpoofSmsWarning(
        context: Context,
        maskedSender: String,
        timestampMs: Long,
        notifyUser: Boolean
    ) {
        val fakeEvent = FakeAlertEvent(
            id = UUID.randomUUID().toString(),
            maskedSender = maskedSender,
            receivedAtMs = timestampMs,
            summaryEn = "Payment-like SMS from personal number $maskedSender ignored. Official alerts never come from 03XX numbers.",
            summaryUrdu = "Personal number $maskedSender se payment SMS aaya jo ignore kiya gaya. Asli alert 03XX se nahi aata."
        )
        PaymentWatcherPrefs.addFakeAlertWarning(context, fakeEvent)
        if (notifyUser) {
            PaymentMatchNotifier.notifyFakeSmsWarning(context, maskedSender)
        }
    }

    suspend fun processSmsMessage(
        context: Context,
        sender: String,
        body: String,
        timestampMs: Long,
        existingEvidenceCache: MutableList<PaymentEvidence>? = null,
        existingOrdersCache: List<CustomerOrder>? = null,
        notifyUser: Boolean = true
    ): Int {
        val settings = PaymentWatcherPrefs.refresh(context)
        if (settings.isPaused) return 0
        if (sender.isBlank() || body.isBlank()) return 0

        val allowlisted = settings.allowlistedSmsSenders
            .map { SmsSenderPolicy.normalizeSenderId(it) }
            .toSet()

        val result = ingestFromSource(
            context = context,
            source = SmsSource,
            input = RawEvidenceInput.SmsInput(
                senderId = sender,
                body = body,
                receivedAtMs = timestampMs,
                allowlistedSenders = allowlisted
            ),
            existingEvidenceCache = existingEvidenceCache,
            existingOrdersCache = existingOrdersCache,
            notifyUser = notifyUser
        )
        return when {
            result.isFakeAlert -> -1
            result.changed -> 1
            else -> 0
        }
    }

    private suspend fun runRedactedAiFallback(
        context: Context,
        rawText: String,
        source: EvidenceChannel,
        providerHint: String,
        timestampMs: Long,
        contentHash: String
    ): ParsedPaymentResult? {
        return runCatching {
            val redacted = TextRedactor.redact(rawText)
            val aiRepo = PaymentAiRepository(
                WorkerAiProvider(
                    proxyUrlProvider = {
                        BotUrlPolicy.resolveEffectiveAiProxyUrl(
                            savedUrl = BotLocalCache.readAiProxyUrl(context),
                            buildConfigUrl = BuildConfig.AI_PROXY_URL
                        )
                    },
                    fallbackProxyUrlProvider = {
                        BotLocalCache.readBridgeUrl(context)
                    }
                )
            )
            val fallback = aiRepo.extractRedactedPaymentFallback(redacted, providerHint) ?: return@runCatching null
            ParsedPaymentResult(
                amountPkr = fallback.amountPkr,
                amountDecimalFormatted = fallback.amountPkr.toString(),
                senderName = "",
                senderPhoneRaw = "",
                senderPhoneMasked = "",
                transactionId = "",
                timestampMs = timestampMs,
                direction = PaymentDirection.INCOMING,
                provider = fallback.provider,
                source = source,
                strength = if (source == EvidenceChannel.NOTIFICATION) EvidenceStrength.STRONG else EvidenceStrength.MEDIUM,
                parserId = "ai_redacted_fallback_v1",
                parserVersion = 1,
                parserConfidence = ParserConfidence.LOW,
                contentHash = contentHash,
                extractedOrderRef = fallback.orderRef,
                requiresFieldReview = true
            )
        }.onFailure { err ->
            Log.w(TAG, "Optional redacted AI fallback skipped: ${err::class.java.simpleName}")
        }.getOrNull()
    }

    private suspend fun persistAndMatchParsedPayment(
        context: Context,
        uid: String,
        parsed: ParsedPaymentResult,
        isSynthetic: Boolean,
        settings: PaymentWatcherSettings,
        existingEvidenceCache: MutableList<PaymentEvidence>? = null,
        existingOrdersCache: List<CustomerOrder>? = null,
        notifyUser: Boolean,
        nowMs: Long
    ): CaptureIngestResult {
        return runCatching {
            ensureFirebaseInitialized(context.applicationContext)
            val repo = SakhiFirestoreRepository(context.applicationContext)
            val (existingEvidence, orders) = if (existingEvidenceCache != null && existingOrdersCache != null) {
                existingEvidenceCache.toList() to existingOrdersCache
            } else {
                repo.fetchEvidenceAndOrdersOnce(uid)
            }

            val scopedExisting = existingEvidence.filter { it.isSynthetic == isSynthetic }
            val scopedOrders = orders.filter { it.isSynthetic == isSynthetic }

            val upsertResult = repo.upsertParsedPaymentEvidence(
                parsed = parsed,
                existingList = scopedExisting,
                isSynthetic = isSynthetic
            ).getOrThrow()

            if (!upsertResult.isNewOrUpgraded) {
                // Still evaluate duplicate against confirmed TID for caller diagnostics if needed
                val dupEval = PaymentEvidenceMatcher.evaluateMatch(
                    evidence = upsertResult.evidence.toMatcherSnapshot(
                        senderPhoneRaw = parsed.senderPhoneRaw,
                        extractedOrderRef = parsed.extractedOrderRef
                    ),
                    orders = scopedOrders.map { it.toMatcherSnapshot(settings.orderExpiryHours * 3600_000L) },
                    existingEvidence = scopedExisting.map { it.toMatcherSnapshot() },
                    nowMs = nowMs,
                    gracePeriodMs = settings.gracePeriodMinutes * 60_000L
                )
                return@runCatching CaptureIngestResult(
                    changed = false,
                    evidence = upsertResult.evidence,
                    evaluation = dupEval,
                    dedupeReason = upsertResult.reason
                )
            }

            val savedEvidence = upsertResult.evidence
            if (existingEvidenceCache != null) {
                val idx = existingEvidenceCache.indexOfFirst { it.id == savedEvidence.id }
                if (idx >= 0) existingEvidenceCache[idx] = savedEvidence else existingEvidenceCache.add(0, savedEvidence)
            }

            // Do not overwrite an already seller-confirmed or manually rejected evidence state
            if (savedEvidence.parsedMatchState == MatchState.CONFIRMED ||
                savedEvidence.parsedMatchState == MatchState.REJECTED
            ) {
                return@runCatching CaptureIngestResult(
                    changed = true,
                    evidence = savedEvidence,
                    dedupeReason = upsertResult.reason
                )
            }

            val expiryMs = settings.orderExpiryHours * 3600_000L
            val graceMs = settings.gracePeriodMinutes * 60_000L
            val evaluation = PaymentEvidenceMatcher.evaluateMatch(
                evidence = savedEvidence.toMatcherSnapshot(
                    senderPhoneRaw = parsed.senderPhoneRaw,
                    extractedOrderRef = parsed.extractedOrderRef
                ),
                orders = scopedOrders.map { it.toMatcherSnapshot(expiryMs) },
                existingEvidence = scopedExisting.map { it.toMatcherSnapshot() },
                nowMs = nowMs,
                gracePeriodMs = graceMs
            )

            val (nextState, nextOrderId) = when (evaluation.outcome) {
                MatchOutcomeType.MATCHED,
                MatchOutcomeType.PARTIAL,
                MatchOutcomeType.OVERPAID -> {
                    MatchState.SUGGESTED to evaluation.candidates.firstOrNull()?.order?.id.orEmpty()
                }
                MatchOutcomeType.AMBIGUOUS -> {
                    MatchState.SUGGESTED to ""
                }
                MatchOutcomeType.NO_MATCH,
                MatchOutcomeType.DUPLICATE,
                MatchOutcomeType.RED_FLAG -> {
                    MatchState.UNMATCHED to ""
                }
            }

            val finalEvidence = savedEvidence.copy(
                matchedOrderId = nextOrderId,
                matchState = nextState.name
            )
            if (nextState != savedEvidence.parsedMatchState || nextOrderId != savedEvidence.matchedOrderId) {
                repo.updateEvidenceMatch(savedEvidence.id, nextOrderId, nextState)
                if (existingEvidenceCache != null) {
                    val idx = existingEvidenceCache.indexOfFirst { it.id == finalEvidence.id }
                    if (idx >= 0) existingEvidenceCache[idx] = finalEvidence
                }
            }

            if (notifyUser) {
                PaymentMatchNotifier.notifyMatch(context.applicationContext, finalEvidence, evaluation)
            }
            CaptureIngestResult(
                changed = true,
                evidence = finalEvidence,
                evaluation = evaluation,
                dedupeReason = upsertResult.reason
            )
        }.onFailure { err ->
            Log.e(TAG, "Failed persisting parsed evidence [${err::class.java.simpleName}]")
        }.getOrDefault(CaptureIngestResult())
    }

    private fun seenRecentlyInMemory(key: String): Boolean {
        synchronized(recentHashes) {
            if (recentHashes.contains(key)) return true
            recentHashes.addLast(key)
            if (recentHashes.size > 80) recentHashes.removeFirst()
            return false
        }
    }
}
