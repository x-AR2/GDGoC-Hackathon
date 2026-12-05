package com.example.data

import android.content.Context
import com.example.R
import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.example.payment.matcher.DedupeResult
import com.example.payment.matcher.EvidenceSnapshot
import com.example.payment.matcher.PaymentEvidenceMatcher
import com.example.payment.parser.ParsedPaymentResult
import com.example.util.PaymentQrGenerator
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.Date

class SakhiFirestoreRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            throw IllegalStateException("Please sign in with Google before saving or viewing records.")
        }
        return uid
    }

    // --- 1. SHOP PROFILE & BOT CONFIG ---

    fun observeShopProfile(userId: String): Flow<ShopProfile> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val path = "users/$userId/shop_profile/config"
        emitAll(
            db.collection("users").document(userId)
                .collection("shop_profile").document("config")
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            ShopProfile::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        ) ?: ShopProfile(userId = userId)
                    } else {
                        ShopProfile(userId = userId)
                    }
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, path)
                    throw error
                }
        )
    }

    suspend fun saveShopProfile(
        existingProfile: ShopProfile,
        shopName: String,
        whatsappNumber: String,
        paymentMethod: PaymentMethod,
        accountTitle: String,
        accountNumber: String,
        greetingMessage: String,
        allowedEmojis: String = "",
        botActive: Boolean,
        botInstructions: String = existingProfile.botInstructions
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/shop_profile/config"
        return try {
            val uid = requireUserId()
            val cleanName = shopName.trim().take(80)
            require(cleanName.isNotBlank()) { "Shop name is required." }
            val cleanAllowedEmojis = com.example.util.SakhiOutputSanitizer.capAllowedEmojis(allowedEmojis, 40)
            val cleanInstructions = botInstructions.trim().take(600)

            val docRef = db.collection("users").document(uid)
                .collection("shop_profile").document("config")
            path = docRef.path

            val snap = docRef.get().await()
            if (snap.exists()) {
                val updates = mutableMapOf<String, Any>(
                    "shopName" to cleanName,
                    "whatsappNumber" to whatsappNumber.trim().take(30),
                    "paymentMethod" to paymentMethod.name,
                    "accountTitle" to accountTitle.trim().take(80),
                    "accountNumber" to accountNumber.trim().take(40),
                    "greetingMessage" to greetingMessage.trim().take(300),
                    "allowedEmojis" to cleanAllowedEmojis,
                    "botInstructions" to cleanInstructions,
                    "botActive" to botActive,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (!snap.contains("userId")) {
                    updates["userId"] = uid
                }
                if (!snap.contains("createdAt")) {
                    updates["createdAt"] = FieldValue.serverTimestamp()
                }
                docRef.update(updates).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "shopName" to cleanName,
                        "whatsappNumber" to whatsappNumber.trim().take(30),
                        "paymentMethod" to paymentMethod.name,
                        "accountTitle" to accountTitle.trim().take(80),
                        "accountNumber" to accountNumber.trim().take(40),
                        "greetingMessage" to greetingMessage.trim().take(300),
                        "allowedEmojis" to cleanAllowedEmojis,
                        "botInstructions" to cleanInstructions,
                        "botActive" to botActive,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun setBotActive(active: Boolean): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/shop_profile/config"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid)
                .collection("shop_profile").document("config")
            path = docRef.path
            val snap = docRef.get().await()
            if (!snap.exists()) {
                return Result.failure(IllegalStateException("Please save your shop name & payment details first."))
            }
            docRef.update(
                mapOf(
                    "botActive" to active,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateWhitelistedNumbers(numbers: List<String>): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/shop_profile/config"
        return try {
            val uid = requireUserId()
            val cleanList = numbers.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(50)
            val docRef = db.collection("users").document(uid)
                .collection("shop_profile").document("config")
            path = docRef.path
            val snap = docRef.get().await()
            if (!snap.exists()) {
                return Result.failure(IllegalStateException("Save your shop profile in Bot Setup before updating whitelist."))
            }
            docRef.update(
                mapOf(
                    "whitelistedNumbers" to cleanList,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateBotBehavior(
        botInstructions: String,
        dailyCap: Int,
        repliesPerMinCap: Int,
        customerHourlyCap: Int,
        delayMinMs: Int,
        delayMaxMs: Int
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/shop_profile/config"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid)
                .collection("shop_profile").document("config")
            path = docRef.path
            val snap = docRef.get().await()
            if (!snap.exists()) {
                return Result.failure(IllegalStateException("Save your shop profile in Bot Setup first."))
            }
            val safeMin = delayMinMs.coerceIn(0, 30_000)
            val safeMax = delayMaxMs.coerceIn(safeMin, 60_000)
            docRef.update(
                mapOf(
                    "botInstructions" to botInstructions.trim().take(600),
                    "botDailyCap" to dailyCap.coerceIn(1, 5000),
                    "botRepliesPerMin" to repliesPerMinCap.coerceIn(1, 120),
                    "botCustomerHourlyCap" to customerHourlyCap.coerceIn(1, 500),
                    "botDelayMinMs" to safeMin,
                    "botDelayMaxMs" to safeMax,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- 2. PRODUCT CATALOGUE ---

    fun observeCatalogue(userId: String): Flow<List<CatalogProduct>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val path = "users/$userId/catalogue"
        emitAll(
            db.collection("users").document(userId).collection("catalogue")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CatalogProduct::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, path)
                    throw error
                }
        )
    }

    suspend fun addCatalogProduct(
        name: String,
        pricePkr: Long,
        category: String,
        description: String
    ): Result<String> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/catalogue"
        return try {
            val uid = requireUserId()
            val cleanName = name.trim().take(80)
            require(cleanName.isNotBlank()) { "Product name is required." }
            val safePrice = pricePkr.coerceIn(1L, 100_000_000L)

            val docRef = db.collection("users").document(uid)
                .collection("catalogue").document()
            path = docRef.path

            docRef.set(
                mapOf(
                    "userId" to uid,
                    "name" to cleanName,
                    "pricePkr" to safePrice,
                    "category" to category.trim().take(40),
                    "description" to description.trim().take(200),
                    "available" to true,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun toggleProductAvailability(productId: String, available: Boolean): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/catalogue/$productId"
        return try {
            val uid = requireUserId()
            require(productId.isNotBlank()) { "Product ID must not be blank" }
            val docRef = db.collection("users").document(uid)
                .collection("catalogue").document(productId)
            path = docRef.path
            docRef.update(
                mapOf(
                    "available" to available,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteCatalogProduct(productId: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/catalogue/$productId"
        return try {
            val uid = requireUserId()
            require(productId.isNotBlank()) { "Product ID must not be blank" }
            val docRef = db.collection("users").document(uid)
                .collection("catalogue").document(productId)
            path = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- 3. PAYMENT CHECKS ---

    fun observePaymentChecks(userId: String): Flow<List<PaymentCheck>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val path = "users/$userId/payment_checks"
        emitAll(
            db.collection("users").document(userId).collection("payment_checks")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        PaymentCheck::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, path)
                    throw error
                }
        )
    }

    suspend fun savePaymentCheck(
        result: AnalysisResult,
        isSynthetic: Boolean = false
    ): Result<String> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/payment_checks"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid)
                .collection("payment_checks").document()
            path = docRef.path

            val payload = mapOf(
                "userId" to uid,
                "checkType" to result.checkType.name,
                "verdict" to result.verdict.name,
                "expectedAmount" to result.expectedAmount.coerceIn(0L, 100_000_000L),
                "detectedAmount" to result.detectedAmount.coerceIn(0L, 100_000_000L),
                "shortfallAmount" to result.shortfallAmount.coerceIn(0L, 100_000_000L),
                "provider" to result.provider.trim().take(60),
                "senderName" to result.senderName.trim().take(100),
                "senderPhone" to result.senderPhone.trim().take(30),
                "transactionId" to result.transactionId.trim().take(80),
                "summaryEn" to result.summaryEn.trim().ifBlank { "Payment checked." }.take(500),
                "summaryUrdu" to result.summaryUrdu.trim().ifBlank { "Payment check ho gayi." }.take(500),
                "redFlags" to result.redFlags.take(10).map { it.trim().take(180) },
                "isSynthetic" to isSynthetic,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun deletePaymentCheck(checkId: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/payment_checks/$checkId"
        return try {
            val uid = requireUserId()
            require(checkId.isNotBlank()) { "Check ID must not be blank" }
            val docRef = db.collection("users").document(uid)
                .collection("payment_checks").document(checkId)
            path = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- 4. CUSTOMER ORDERS & TRANSACTIONS ---

    fun observeOrders(userId: String): Flow<List<CustomerOrder>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val path = "users/$userId/orders"
        emitAll(
            db.collection("users").document(userId).collection("orders")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CustomerOrder::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedWith(
                        compareBy<CustomerOrder> { it.parsedStatus == OrderStatus.PAID }
                            .thenByDescending { it.createdAt ?: Timestamp(0, 0) }
                    )
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, path)
                    throw error
                }
        )
    }

    suspend fun createOrder(
        customerName: String,
        customerPhone: String,
        itemNote: String,
        totalAmount: Long,
        paidAmount: Long,
        orderRef: String = PaymentQrGenerator.generateOrderRef(),
        source: OrderSource = OrderSource.MANUAL,
        paymentLink: String = "",
        verified: Boolean = false,
        expiryHours: Int = 24,
        isSynthetic: Boolean = false
    ): Result<String> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/orders"
        return try {
            val uid = requireUserId()
            val cleanName = customerName.trim().take(100)
            require(cleanName.isNotBlank()) { "Customer name is required." }
            val safeTotal = totalAmount.coerceIn(1L, 100_000_000L)
            val safePaid = paidAmount.coerceIn(0L, safeTotal)
            val status = when {
                safePaid >= safeTotal -> OrderStatus.PAID.name
                safePaid > 0L -> OrderStatus.PARTIAL.name
                else -> OrderStatus.PENDING.name
            }
            val safeHours = expiryHours.coerceIn(1, 168)
            val expiresAt = Timestamp(Date(System.currentTimeMillis() + safeHours * 3600_000L))
            val initialTrust = if (verified && status == OrderStatus.PAID.name) {
                OrderTrustLevel.VERIFIED.name
            } else {
                OrderTrustLevel.UNCONFIRMED.name
            }

            val docRef = db.collection("users").document(uid)
                .collection("orders").document()
            path = docRef.path

            val payload = mapOf(
                "userId" to uid,
                "customerName" to cleanName,
                "customerPhone" to customerPhone.trim().take(30),
                "itemNote" to itemNote.trim().take(200),
                "orderRef" to orderRef.trim().ifBlank { PaymentQrGenerator.generateOrderRef() }.take(30),
                "source" to source.name,
                "paymentLink" to paymentLink.trim().take(300),
                "verified" to verified,
                "totalAmount" to safeTotal,
                "paidAmount" to safePaid,
                "status" to status,
                "expiresAt" to expiresAt,
                "evidenceIds" to emptyList<String>(),
                "trustLevel" to initialTrust,
                "notifyBuyer" to false,
                "isSynthetic" to isSynthetic,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun recordOrderPayment(
        order: CustomerOrder,
        addedAmount: Long,
        markVerified: Boolean = false
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/orders/${order.id}"
        return try {
            val uid = requireUserId()
            require(order.id.isNotBlank()) { "Order ID must not be blank" }
            require(order.parsedStatus != OrderStatus.PAID) { "Order is already fully paid." }
            require(addedAmount > 0L) { "Payment amount must be greater than zero." }

            val newPaid = (order.paidAmount + addedAmount).coerceAtMost(order.totalAmount)
            val newStatus = if (newPaid >= order.totalAmount) {
                OrderStatus.PAID.name
            } else {
                OrderStatus.PARTIAL.name
            }
            val newTrust = if (markVerified) {
                OrderTrustLevel.VERIFIED.name
            } else {
                order.parsedTrustLevel.name
            }
            val shouldNotify = !order.isSynthetic && (
                order.customerPhone.isNotBlank() ||
                    order.parsedSource == OrderSource.WHATSAPP_BOT
                )

            val docRef = db.collection("users").document(uid)
                .collection("orders").document(order.id)
            path = docRef.path

            docRef.update(
                mapOf(
                    "paidAmount" to newPaid,
                    "status" to newStatus,
                    "verified" to (order.verified || markVerified),
                    "trustLevel" to newTrust,
                    "notifyBuyer" to shouldNotify,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun confirmPaymentMatch(
        order: CustomerOrder,
        evidence: PaymentEvidence,
        amountToApply: Long,
        trustLevel: OrderTrustLevel,
        markNotifyBuyer: Boolean
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/orders/${order.id}"
        return try {
            val uid = requireUserId()
            require(order.id.isNotBlank() && evidence.id.isNotBlank()) { "Order and evidence IDs are required." }
            require(order.parsedStatus != OrderStatus.PAID) { "Order is already marked PAID." }
            require(amountToApply > 0L) { "Payment amount must be positive." }

            val newPaid = (order.paidAmount + amountToApply).coerceAtMost(order.totalAmount)
            val newStatus = if (newPaid >= order.totalAmount) {
                OrderStatus.PAID.name
            } else {
                OrderStatus.PARTIAL.name
            }
            val updatedEvidenceIds = (order.evidenceIds + evidence.id).distinct().take(20)
            val isVerifiedStrong = trustLevel == OrderTrustLevel.VERIFIED

            val orderRef = db.collection("users").document(uid)
                .collection("orders").document(order.id)
            val evidenceRef = db.collection("users").document(uid)
                .collection("payment_evidence").document(evidence.id)
            path = orderRef.path

            val safeNotifyBuyer = if (order.isSynthetic) false else markNotifyBuyer

            db.runBatch { batch ->
                batch.update(
                    orderRef,
                    mapOf(
                        "paidAmount" to newPaid,
                        "status" to newStatus,
                        "verified" to (order.verified || isVerifiedStrong),
                        "trustLevel" to trustLevel.name,
                        "evidenceIds" to updatedEvidenceIds,
                        "notifyBuyer" to safeNotifyBuyer,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.update(
                    evidenceRef,
                    mapOf(
                        "matchedOrderId" to order.id,
                        "matchState" to MatchState.CONFIRMED.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateOrderStatusAndTrust(
        orderId: String,
        status: OrderStatus,
        trustLevel: OrderTrustLevel? = null
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/orders/$orderId"
        return try {
            val uid = requireUserId()
            require(orderId.isNotBlank()) { "Order ID must not be blank" }
            val docRef = db.collection("users").document(uid)
                .collection("orders").document(orderId)
            path = docRef.path
            val updates = mutableMapOf<String, Any>(
                "status" to status.name,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (trustLevel != null) {
                updates["trustLevel"] = trustLevel.name
            }
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun acknowledgeBuyerNotified(orderId: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/orders/$orderId"
        return try {
            val uid = requireUserId()
            require(orderId.isNotBlank()) { "Order ID must not be blank" }
            val docRef = db.collection("users").document(uid)
                .collection("orders").document(orderId)
            path = docRef.path
            docRef.update(
                mapOf(
                    "notifyBuyer" to false,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteOrder(orderId: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/orders/$orderId"
        return try {
            val uid = requireUserId()
            require(orderId.isNotBlank()) { "Order ID must not be blank" }
            val docRef = db.collection("users").document(uid)
                .collection("orders").document(orderId)
            path = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- 4B. PAYMENT EVIDENCE (ON-DEVICE NOTIFICATION & SMS PARSING) ---

    data class UpsertedEvidenceResult(
        val evidence: PaymentEvidence,
        val isNewOrUpgraded: Boolean,
        val reason: String
    )

    fun observePaymentEvidence(userId: String): Flow<List<PaymentEvidence>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val path = "users/$userId/payment_evidence"
        emitAll(
            db.collection("users").document(userId).collection("payment_evidence")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        PaymentEvidence::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending {
                        (it.receivedAt ?: it.createdAt) ?: Timestamp(0, 0)
                    }
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, path)
                    throw error
                }
        )
    }

    suspend fun fetchEvidenceAndOrdersOnce(userId: String): Pair<List<PaymentEvidence>, List<CustomerOrder>> {
        val evidenceSnap = db.collection("users").document(userId)
            .collection("payment_evidence")
            .get()
            .await()
        val ordersSnap = db.collection("users").document(userId)
            .collection("orders")
            .get()
            .await()
        val evidence = evidenceSnap.toObjects(
            PaymentEvidence::class.java,
            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
        )
        val orders = ordersSnap.toObjects(
            CustomerOrder::class.java,
            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
        )
        return evidence to orders
    }

    suspend fun upsertParsedPaymentEvidence(
        parsed: ParsedPaymentResult,
        existingList: List<PaymentEvidence>? = null,
        isSynthetic: Boolean = false
    ): Result<UpsertedEvidenceResult> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/payment_evidence"
        return try {
            val uid = requireUserId()
            val currentList = existingList ?: db.collection("users").document(uid)
                .collection("payment_evidence")
                .get()
                .await()
                .toObjects(
                    PaymentEvidence::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )

            val existingSnapshots = currentList.map { it.toMatcherSnapshot() }
            val incomingSnapshot = EvidenceSnapshot(
                id = "",
                source = parsed.source,
                strength = parsed.strength,
                provider = parsed.provider,
                amountPkr = parsed.amountPkr,
                senderName = parsed.senderName,
                senderPhoneMasked = parsed.senderPhoneMasked,
                senderPhoneRaw = parsed.senderPhoneRaw,
                transactionId = parsed.transactionId,
                receivedAtMs = parsed.timestampMs,
                parserId = parsed.parserId,
                parserConfidence = parsed.parserConfidence,
                contentHash = parsed.contentHash,
                matchedOrderId = "",
                matchState = MatchState.UNMATCHED,
                extractedOrderRef = parsed.extractedOrderRef,
                isSynthetic = isSynthetic
            )

            when (val dedupe = PaymentEvidenceMatcher.deduplicateAndMerge(incomingSnapshot, existingSnapshots)) {
                is DedupeResult.DuplicateIgnored -> {
                    val existing = currentList.firstOrNull { it.id == dedupe.existingId }
                        ?: PaymentEvidence(id = dedupe.existingId)
                    Result.success(
                        UpsertedEvidenceResult(
                            evidence = existing,
                            isNewOrUpgraded = false,
                            reason = dedupe.reason
                        )
                    )
                }

                is DedupeResult.UpgradeMerge -> {
                    val existingDoc = currentList.firstOrNull { it.id == dedupe.existingId }
                    val merged = dedupe.merged
                    val docRef = db.collection("users").document(uid)
                        .collection("payment_evidence").document(dedupe.existingId)
                    path = docRef.path
                    val receivedTs = Timestamp(Date(merged.receivedAtMs))
                    val updateMap = mapOf(
                        "source" to merged.source.name,
                        "strength" to merged.strength.name,
                        "provider" to merged.provider.trim().ifBlank { "Wallet / Bank" }.take(60),
                        "amountPkr" to merged.amountPkr.coerceIn(1L, 100_000_000L),
                        "senderName" to merged.senderName.trim().take(100),
                        "senderPhoneMasked" to merged.senderPhoneMasked.trim().take(30),
                        "transactionId" to merged.transactionId.trim().take(80),
                        "receivedAt" to receivedTs,
                        "parserId" to merged.parserId.trim().take(60),
                        "parserConfidence" to merged.parserConfidence.name,
                        "contentHash" to merged.contentHash,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    docRef.update(updateMap).await()
                    val updatedModel = (existingDoc ?: PaymentEvidence(id = dedupe.existingId, userId = uid)).copy(
                        source = merged.source.name,
                        strength = merged.strength.name,
                        provider = updateMap["provider"] as String,
                        amountPkr = merged.amountPkr,
                        senderName = updateMap["senderName"] as String,
                        senderPhoneMasked = updateMap["senderPhoneMasked"] as String,
                        transactionId = updateMap["transactionId"] as String,
                        receivedAt = receivedTs,
                        parserId = updateMap["parserId"] as String,
                        parserConfidence = merged.parserConfidence.name,
                        contentHash = merged.contentHash
                    )
                    Result.success(
                        UpsertedEvidenceResult(
                            evidence = updatedModel,
                            isNewOrUpgraded = true,
                            reason = dedupe.reason
                        )
                    )
                }

                is DedupeResult.NewEvidence -> {
                    val docRef = db.collection("users").document(uid)
                        .collection("payment_evidence").document()
                    path = docRef.path
                    val receivedTs = Timestamp(Date(parsed.timestampMs))
                    val cleanProvider = parsed.provider.trim().ifBlank { "Wallet / Bank" }.take(60)
                    val cleanSender = parsed.senderName.trim().take(100)
                    val cleanPhone = parsed.senderPhoneMasked.trim().take(30)
                    val cleanTid = parsed.transactionId.trim().take(80)
                    val cleanParserId = parsed.parserId.trim().ifBlank { "generic_v1" }.take(60)

                    // Strict Firestore field set: NEVER stores raw notification/SMS text
                    val payload = mapOf(
                        "userId" to uid,
                        "source" to parsed.source.name,
                        "strength" to parsed.strength.name,
                        "provider" to cleanProvider,
                        "amountPkr" to parsed.amountPkr.coerceIn(1L, 100_000_000L),
                        "senderName" to cleanSender,
                        "senderPhoneMasked" to cleanPhone,
                        "transactionId" to cleanTid,
                        "receivedAt" to receivedTs,
                        "parserId" to cleanParserId,
                        "parserConfidence" to parsed.parserConfidence.name,
                        "contentHash" to parsed.contentHash,
                        "matchedOrderId" to "",
                        "matchState" to MatchState.UNMATCHED.name,
                        "isSynthetic" to isSynthetic,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    docRef.set(payload).await()
                    val created = PaymentEvidence(
                        id = docRef.id,
                        userId = uid,
                        source = parsed.source.name,
                        strength = parsed.strength.name,
                        provider = cleanProvider,
                        amountPkr = parsed.amountPkr.coerceIn(1L, 100_000_000L),
                        senderName = cleanSender,
                        senderPhoneMasked = cleanPhone,
                        transactionId = cleanTid,
                        receivedAt = receivedTs,
                        parserId = cleanParserId,
                        parserConfidence = parsed.parserConfidence.name,
                        contentHash = parsed.contentHash,
                        matchedOrderId = "",
                        matchState = MatchState.UNMATCHED.name,
                        isSynthetic = isSynthetic
                    )
                    Result.success(
                        UpsertedEvidenceResult(
                            evidence = created,
                            isNewOrUpgraded = true,
                            reason = "Created new ${parsed.strength.name} evidence record."
                        )
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateEvidenceMatch(
        evidenceId: String,
        matchedOrderId: String,
        matchState: MatchState
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/payment_evidence/$evidenceId"
        return try {
            val uid = requireUserId()
            require(evidenceId.isNotBlank()) { "Evidence ID must not be blank" }
            val docRef = db.collection("users").document(uid)
                .collection("payment_evidence").document(evidenceId)
            path = docRef.path
            docRef.update(
                mapOf(
                    "matchedOrderId" to matchedOrderId.take(128),
                    "matchState" to matchState.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteAllPaymentEvidence(): Result<Int> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/payment_evidence"
        return try {
            val uid = requireUserId()
            val collectionRef = db.collection("users").document(uid).collection("payment_evidence")
            path = collectionRef.path
            val snapshot = collectionRef.get().await()
            val docs = snapshot.documents
            var deleted = 0
            docs.chunked(400).forEach { chunk ->
                db.runBatch { batch ->
                    chunk.forEach { doc -> batch.delete(doc.reference) }
                }.await()
                deleted += chunk.size
            }
            Result.success(deleted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteAllSandboxData(): Result<Int> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val userDoc = db.collection("users").document(uid)
            val collections = listOf("orders", "payment_evidence", "payment_checks")
            var deleted = 0
            collections.forEach { col ->
                val colRef = userDoc.collection(col)
                path = colRef.path
                val docs = colRef.whereEqualTo("isSynthetic", true).get().await().documents
                docs.chunked(400).forEach { chunk ->
                    db.runBatch { batch ->
                        chunk.forEach { doc -> batch.delete(doc.reference) }
                    }.await()
                    deleted += chunk.size
                }
            }
            Result.success(deleted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- 5. FLAGGED BUYERS / SCAMMER WATCHLIST ---

    fun observeFlaggedBuyers(userId: String): Flow<List<FlaggedBuyer>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val path = "users/$userId/flagged_buyers"
        emitAll(
            db.collection("users").document(userId).collection("flagged_buyers")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FlaggedBuyer::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, path)
                    throw error
                }
        )
    }

    suspend fun flagBuyer(
        buyerName: String,
        phoneNumber: String,
        reason: ScamReason,
        notes: String
    ): Result<String> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/flagged_buyers"
        return try {
            val uid = requireUserId()
            val cleanName = buyerName.trim().ifBlank { phoneNumber.trim() }.take(100)
            require(cleanName.isNotBlank()) { "Buyer name or phone number is required." }

            val docRef = db.collection("users").document(uid)
                .collection("flagged_buyers").document()
            path = docRef.path

            val payload = mapOf(
                "userId" to uid,
                "buyerName" to cleanName,
                "phoneNumber" to phoneNumber.trim().take(30),
                "reason" to reason.name,
                "notes" to notes.trim().take(300),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteFlaggedBuyer(buyerId: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/flagged_buyers/$buyerId"
        return try {
            val uid = requireUserId()
            require(buyerId.isNotBlank()) { "Buyer ID must not be blank" }
            val docRef = db.collection("users").document(uid)
                .collection("flagged_buyers").document(buyerId)
            path = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- BRIDGE DIAGNOSTIC LOGS (READ-ONLY) ---

    fun observeBridgeLogs(userId: String): Flow<List<BridgeLogEvent>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val path = "bridge_logs/$userId/events"
        emitAll(
            db.collection("bridge_logs").document(userId)
                .collection("events")
                .orderBy("ts", Query.Direction.DESCENDING)
                .limit(200)
                .snapshots()
                .map { snapshot ->
                    snapshot.documents.map { doc ->
                        val data = doc.data.orEmpty()
                        val tsVal = when (val rawTs = data["ts"]) {
                            is Number -> rawTs.toLong()
                            is Timestamp -> rawTs.toDate().time
                            else -> 0L
                        }
                        BridgeLogEvent(
                            id = doc.id,
                            ts = tsVal,
                            level = (data["level"] as? String).orEmpty().ifBlank { "info" },
                            step = (data["step"] as? String).orEmpty(),
                            message = (data["message"] as? String).orEmpty(),
                            jid = (data["jid"] as? String).orEmpty()
                        )
                    }
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, path)
                    throw error
                }
        )
    }

    fun observeBridgeConfig(): Flow<BridgeConfig> = flow {
        val path = "bridge_config/current"
        emitAll(
            db.collection("bridge_config").document("current")
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) {
                        BridgeConfig()
                    } else {
                        val data = snapshot.data.orEmpty()
                        val rawUrl = (data["url"] as? String).orEmpty().trim()
                        val updatedAt = data["updatedAt"] as? Timestamp
                        BridgeConfig(
                            id = snapshot.id,
                            url = rawUrl,
                            updatedAt = updatedAt
                        )
                    }
                }
                .catch { error ->
                    val uid = auth.currentUser?.uid.orEmpty()
                    if (uid.isNotBlank()) {
                        logStreamErrorIfActive(error, uid, path)
                    }
                    emit(BridgeConfig())
                }
        )
    }

    private fun logStreamErrorIfActive(error: Throwable, uid: String, path: String) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) return
        val toLog = firestoreError ?: (error as? Exception)
        if (toLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(toLog, OperationType.LIST, path)
        }
    }
}

fun PaymentEvidence.toMatcherSnapshot(
    senderPhoneRaw: String = "",
    extractedOrderRef: String = ""
): EvidenceSnapshot = EvidenceSnapshot(
    id = id,
    source = parsedSource,
    strength = parsedStrength,
    provider = provider,
    amountPkr = amountPkr,
    senderName = senderName,
    senderPhoneMasked = senderPhoneMasked,
    senderPhoneRaw = senderPhoneRaw,
    transactionId = transactionId,
    receivedAtMs = receivedAtMs,
    parserId = parserId,
    parserConfidence = parsedConfidence,
    contentHash = contentHash,
    matchedOrderId = matchedOrderId,
    matchState = parsedMatchState,
    extractedOrderRef = extractedOrderRef,
    isSynthetic = isSynthetic
)

fun CustomerOrder.toMatcherSnapshot(defaultExpiryMs: Long = PaymentEvidenceMatcher.DEFAULT_ORDER_EXPIRY_MS): com.example.payment.matcher.OrderSnapshot {
    val createdMs = createdAtMs
    val expMs = if (expiresAtMs > 0L) {
        expiresAtMs
    } else if (createdMs > 0L) {
        createdMs + defaultExpiryMs
    } else {
        0L
    }
    return com.example.payment.matcher.OrderSnapshot(
        id = id,
        customerName = customerName,
        customerPhone = customerPhone,
        orderRef = orderRef,
        totalAmount = totalAmount,
        paidAmount = paidAmount,
        status = parsedStatus,
        createdAtMs = createdMs,
        expiresAtMs = expMs,
        evidenceIds = evidenceIds,
        trustLevel = parsedTrustLevel,
        isSynthetic = isSynthetic
    )
}
