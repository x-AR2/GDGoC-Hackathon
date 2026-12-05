package com.example.ui.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import android.graphics.Bitmap
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.AppLanguage
import com.example.data.BotChatMessage
import com.example.data.CatalogProduct
import com.example.data.CustomerOrder
import com.example.data.ShopProfile
import com.example.ui.components.CustomAmountQrDialog
import com.example.ui.components.InlineErrorBanner
import com.example.ui.components.PaymentQrDialog
import com.example.ui.components.boutiqueAtmosphere
import com.example.ui.components.copyTextToClipboard
import com.example.ui.theme.MintOnDarkBanner
import com.example.ui.theme.RoseSilkEnd
import com.example.ui.theme.RoseSilkStart
import com.example.ui.theme.SafeEmerald
import com.example.ui.theme.SafeEmeraldContainer
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WarningAmberContainer
import com.example.util.PaymentQrGenerator
import com.example.util.bi
import com.example.util.formatPkr

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BotLiveChatScreen(
    language: AppLanguage,
    shopProfile: ShopProfile,
    catalogue: List<CatalogProduct>,
    messages: List<BotChatMessage>,
    isReplying: Boolean,
    errorMessage: String?,
    onSendMessage: (String) -> Unit,
    onRetryLastMessage: () -> Unit,
    onResetChat: () -> Unit,
    onOpenBotSetup: () -> Unit,
    onCreateCustomAmountOrder: (
        amountPkr: Long,
        customerName: String,
        note: String,
        onDraftReady: (CustomerOrder) -> Unit,
        onSavedOrderId: (orderRef: String, savedId: String) -> Unit
    ) -> Unit,
    onVerifyOrder: (CustomerOrder) -> Unit,
    onVerifyOrderId: (String?) -> Unit,
    onCopiedNotice: (String) -> Unit,
    onBack: () -> Unit
) {
    var draftText by remember { mutableStateOf("") }
    var showCustomAmountDialog by remember { mutableStateOf(false) }
    var customQrOrder by remember { mutableStateOf<CustomerOrder?>(null) }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, isReplying) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size)
        }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = onBack, modifier = Modifier.testTag("bot_chat_back_button")) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = SafeEmeraldContainer,
                                border = BorderStroke(1.dp, SafeEmerald.copy(alpha = 0.35f)),
                                modifier = Modifier.size(38.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Filled.SmartToy, contentDescription = null, tint = SafeEmerald, modifier = Modifier.size(20.dp))
                                }
                            }
                            Column {
                                Text(
                                    text = shopProfile.shopName.ifBlank { "Seller Shield Shop Bot" },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(SafeEmerald)
                                    )
                                    Text(
                                        text = bi(
                                            language,
                                            "${catalogue.count { it.available }} catalogue items live • Free AI",
                                            "${catalogue.count { it.available }} items catalogue mein • Free AI"
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = SafeEmerald,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { showCustomAmountDialog = true },
                            modifier = Modifier.testTag("bot_chat_topbar_custom_qr_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.QrCode2,
                                contentDescription = bi(language, "Custom Amount QR", "Custom Rakam QR"),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(onClick = onResetChat, modifier = Modifier.testTag("reset_bot_chat_button")) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Start new test chat")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Box(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier
                .fillMaxSize()
                .boutiqueAtmosphere()
                .padding(innerPadding)
                .imePadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
            ) {
                if (!errorMessage.isNullOrBlank()) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        InlineErrorBanner(message = errorMessage)
                        OutlinedButton(
                            onClick = onRetryLastMessage,
                            enabled = !isReplying,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("retry_bot_message_button")
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(bi(language, "Retry Reply", "Dobara Koshish Karein"))
                        }
                    }
                }

                if (catalogue.none { it.available }) {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = WarningAmberContainer,
                        border = BorderStroke(1.dp, WarningAmber.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Text(
                                text = bi(
                                    language,
                                    "Add at least 1 product in Bot Setup so your AI bot can quote prices and book orders.",
                                    "AI bot ko orders book karne ke liye Bot Setup mein kam az kam 1 product add karein."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = WarningAmber,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            FilledTonalButton(
                                onClick = onOpenBotSetup,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("bot_chat_open_setup_button")
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(bi(language, "Setup", "Setup"))
                            }
                        }
                    }
                }

                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (messages.isEmpty()) {
                        item {
                            Card(
                                shape = MaterialTheme.shapes.extraLarge,
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(18.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Filled.SmartToy,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = bi(language, "Try Chatting As A Customer!", "Customer Ban Kar Test Karein!"),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Text(
                                        text = bi(
                                            language,
                                            "Ask for prices, pick items from your catalogue, and say 'Confirm'. The bot will book the order and generate a scannable Payment QR & Link right here!",
                                            "Catalogue se qeemat puchein, item chunein aur 'Confirm' bolein. Bot khud order book kar ke Payment QR aur Link bana dega!"
                                        ),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    items(messages, key = { it.id }) { msg ->
                        ChatBubbleItem(
                            message = msg,
                            shopProfile = shopProfile,
                            language = language,
                            onVerifyOrderId = onVerifyOrderId,
                            onCopiedNotice = onCopiedNotice
                        )
                    }

                    if (isReplying) {
                        item {
                            TypingIndicatorBubble(language = language)
                        }
                    }
                }

                // Quick Customer Tap Prompts for ultra-easy testing
                val firstProduct = catalogue.firstOrNull { it.available }?.name ?: "suit"
                val quickPrompts = listOf(
                    bi(language, "Assalam-o-Alaikum, what is available?", "Assalam-o-Alaikum, kya available hai?"),
                    bi(language, "I want 1x $firstProduct", "Mujhe 1 $firstProduct chahiye"),
                    bi(language, "Yes, confirm my order!", "Haan, mera order confirm kar dein!")
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shadowElevation = 1.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable(role = Role.Button) { showCustomAmountDialog = true }
                            .testTag("bot_chat_custom_amount_button")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.QrCode2,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = bi(language, "Custom Amount QR", "Custom Rakam QR"),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    quickPrompts.forEachIndexed { idx, promptText ->
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surface,
                            shadowElevation = 1.dp,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(50))
                                .clickable(enabled = !isReplying, role = Role.Button) { onSendMessage(promptText) }
                                .testTag("quick_prompt_$idx")
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                                Text(
                                    text = promptText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                // Message Composer Bar
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val canSend = !isReplying && draftText.isNotBlank()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        OutlinedTextField(
                            value = draftText,
                            onValueChange = { draftText = it.take(400) },
                            placeholder = {
                                Text(bi(language, "Type a customer message...", "Customer ka message likhein..."))
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("bot_chat_input")
                        )
                        Surface(
                            shape = CircleShape,
                            color = if (canSend) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .clickable(enabled = canSend, role = Role.Button) {
                                    val toSend = draftText
                                    draftText = ""
                                    onSendMessage(toSend)
                                }
                                .testTag("bot_chat_send_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = "Send message",
                                    tint = if (canSend) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCustomAmountDialog) {
        CustomAmountQrDialog(
            language = language,
            onDismiss = { showCustomAmountDialog = false },
            onGenerate = { amountPkr, customerName, note ->
                showCustomAmountDialog = false
                onCreateCustomAmountOrder(
                    amountPkr,
                    customerName,
                    note,
                    { draft -> customQrOrder = draft },
                    { ref, savedId ->
                        if (customQrOrder?.orderRef == ref) {
                            customQrOrder = customQrOrder?.copy(id = savedId)
                        }
                    }
                )
            }
        )
    }

    customQrOrder?.let { order ->
        PaymentQrDialog(
            language = language,
            shopProfile = shopProfile,
            order = order,
            onDismiss = { customQrOrder = null },
            onVerifyOrderClick = { onVerifyOrder(order) },
            onCopiedNotice = onCopiedNotice
        )
    }
}

@Composable
private fun TypingIndicatorBubble(language: AppLanguage) {
    val transition = rememberInfiniteTransition(label = "typing_dots")
    val dot1 by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(550, delayMillis = 0, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dot1"
    )
    val dot2 by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(550, delayMillis = 160, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dot2"
    )
    val dot3 by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(550, delayMillis = 320, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dot3"
    )

    Surface(
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 20.dp, bottomStart = 6.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 1.dp
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            listOf(dot1, dot2, dot3).forEach { dotAlpha ->
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .alpha(dotAlpha)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = bi(language, "Typing...", "Likh raha hai..."),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ChatBubbleItem(
    message: BotChatMessage,
    shopProfile: ShopProfile,
    language: AppLanguage,
    onVerifyOrderId: (String?) -> Unit,
    onCopiedNotice: (String) -> Unit
) {
    val context = LocalContext.current

    Column(
        horizontalAlignment = if (message.fromCustomer) Alignment.End else Alignment.Start,
        modifier = Modifier.fillMaxWidth()
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = if (message.fromCustomer) 20.dp else 6.dp,
                bottomEnd = if (message.fromCustomer) 6.dp else 20.dp
            ),
            color = if (message.fromCustomer) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.surface
            },
            shadowElevation = if (message.fromCustomer) 2.dp else 1.dp,
            border = if (message.fromCustomer) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (message.fromCustomer) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 15.dp, vertical = 11.dp)
            )
        }

        // 1-tap WhatsApp Co-Pilot forwarding on every AI reply bubble
        if (!message.fromCustomer && message.qrPayload.isNullOrBlank()) {
            TextButton(
                onClick = {
                    PaymentQrGenerator.openWhatsAppWithPaymentText(
                        context = context,
                        phone = "",
                        message = message.text
                    )
                },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = bi(language, "Send Reply on WhatsApp", "Yeh Jawab WhatsApp Par Bhejein"),
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        // Auto-Generated In-Chat Scannable Payment QR & Link Card on Order Confirmation!
        if (!message.fromCustomer && !message.qrPayload.isNullOrBlank() && message.orderAmountPkr != null) {
            val qrBitmap by produceState<Bitmap?>(initialValue = null, message.qrPayload) {
                value = withContext(Dispatchers.Default) {
                    PaymentQrGenerator.generateQrBitmap(message.qrPayload, 440)
                }
            }
            val coroutineScope = rememberCoroutineScope()
            var sharingQrCard by remember { mutableStateOf(false) }
            val ref = message.orderRef ?: "SK-ORDER"
            val amount = message.orderAmountPkr
            val itemsNote = message.orderItems ?: "Confirmed Order"
            val link = message.paymentLink ?: ""
            val checkCode = remember(ref, amount, shopProfile.accountNumber) {
                PaymentQrGenerator.computeCheckCode(ref, amount, shopProfile.accountNumber)
            }
            val waMessage = remember(shopProfile, ref, itemsNote, amount, link) {
                PaymentQrGenerator.buildWhatsAppPaymentMessage(
                    shop = shopProfile,
                    orderRef = ref,
                    itemSummary = itemsNote,
                    amountPkr = amount,
                    paymentLink = link
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Card(
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.5.dp, SafeEmerald.copy(alpha = 0.55f)),
                elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                modifier = Modifier
                    .widthIn(max = 324.dp)
                    .testTag("bot_confirmed_qr_card")
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    // Rose-Silk Header Strip
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Brush.linearGradient(listOf(RoseSilkStart, RoseSilkEnd)))
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = null,
                                tint = MintOnDarkBanner,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = bi(language, "Confirmed • $ref • $checkCode", "Confirm • $ref • $checkCode"),
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Text(
                            text = formatPkr(amount),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )

                        Text(
                            text = itemsNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )

                        val currentBitmap = qrBitmap
                        if (currentBitmap != null) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = Color.White,
                                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Image(
                                    bitmap = currentBitmap.asImageBitmap(),
                                    contentDescription = "Generated Order Payment QR Code",
                                    modifier = Modifier
                                        .padding(10.dp)
                                        .size(175.dp)
                                )
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = Color.White,
                                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .padding(10.dp)
                                        .size(175.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(28.dp),
                                        strokeWidth = 3.dp
                                    )
                                }
                            }
                        }

                        Text(
                            text = "${shopProfile.parsedPaymentMethod.displayName}: ${shopProfile.accountNumber.ifBlank { "Set in Bot Setup" }}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        if (link.isNotBlank()) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable(role = Role.Button) {
                                        PaymentQrGenerator.openPaymentLink(context, link, waMessage)
                                    }
                                    .testTag("bot_chat_open_payment_link")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = "Open payment link",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = link,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        Button(
                            enabled = !sharingQrCard,
                            onClick = {
                                if (sharingQrCard) return@Button
                                sharingQrCard = true
                                coroutineScope.launch {
                                    try {
                                        val cardUri = withContext(Dispatchers.IO) {
                                            PaymentQrGenerator.createShareableQrCardUri(
                                                context = context,
                                                shop = shopProfile,
                                                orderRef = ref,
                                                customerName = "Customer",
                                                itemNote = itemsNote,
                                                amountPkr = amount,
                                                paymentLink = link
                                            )
                                        }
                                        if (cardUri != null) {
                                            PaymentQrGenerator.shareQrCardToWhatsApp(context, cardUri, waMessage)
                                        } else {
                                            PaymentQrGenerator.openWhatsAppWithPaymentText(context, "", waMessage)
                                        }
                                    } finally {
                                        sharingQrCard = false
                                    }
                                }
                            },
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                        ) {
                            if (sharingQrCard) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(bi(language, "Share QR on WhatsApp", "QR WhatsApp Par Bhejein"))
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    copyTextToClipboard(
                                        context,
                                        "Seller Shield Payment Link",
                                        link.ifBlank { waMessage }
                                    )
                                    onCopiedNotice(
                                        bi(language, "Payment link copied!", "Payment link copy ho gaya!")
                                    )
                                },
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(bi(language, "Copy Link", "Link Copy Karein"))
                            }

                            OutlinedButton(
                                onClick = { onVerifyOrderId(message.confirmedOrderId) },
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.Filled.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(bi(language, "Verify", "Verify Karein"))
                            }
                        }
                    }
                }
            }
        }
    }
}
