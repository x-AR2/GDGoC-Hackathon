package com.example.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BookmarkAdded
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.AnalysisResult
import com.example.data.AppLanguage
import com.example.data.CheckType
import com.example.data.CustomerOrder
import com.example.data.FlaggedBuyer
import com.example.data.OrderStatus
import com.example.data.OrderTrustLevel
import com.example.data.PaymentVerdict
import com.example.data.ScamReason
import com.example.ui.components.InlineErrorBanner
import com.example.ui.components.StepNumberBadge
import com.example.ui.components.VerdictBadgeChip
import com.example.ui.components.boutiqueAtmosphere
import com.example.ui.components.verdictPalette
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.DangerCrimsonBorder
import com.example.ui.theme.DangerCrimsonContainer
import com.example.ui.theme.SafeEmerald
import com.example.ui.theme.SafeEmeraldContainer
import com.example.ui.theme.WarningAmber
import com.example.util.bi
import com.example.util.formatPkr
import com.example.util.orderTrustLabel
import com.example.util.verdictTitle
import com.example.viewmodel.CheckUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VerifyPaymentScreen(
    language: AppLanguage,
    linkedOrder: CustomerOrder?,
    checkState: CheckUiState,
    flaggedMatchLookup: (phone: String, name: String) -> FlaggedBuyer?,
    onAnalyzeScreenshot: (Bitmap, Long, String, String, String?) -> Unit,
    onAnalyzeSms: (String, String, Long, String, String?) -> Unit,
    onSaveCheck: (AnalysisResult) -> Unit,
    onApplyToLinkedOrder: (AnalysisResult, CustomerOrder) -> Unit,
    onCreateOrderFromIncomplete: (AnalysisResult) -> Unit,
    onFlagScammer: (name: String, phone: String, reason: ScamReason, notes: String) -> Unit,
    onUnflagBuyer: (String) -> Unit = {},
    onResetResult: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current

    var selectedMode by rememberSaveable { mutableStateOf(CheckType.SCREENSHOT) }
    var expectedAmountText by remember(linkedOrder?.id) {
        mutableStateOf(
            linkedOrder?.let { (it.remainingAmount.takeIf { r -> r > 0L } ?: it.totalAmount).toString() } ?: ""
        )
    }
    var customerName by remember(linkedOrder?.id) {
        mutableStateOf(linkedOrder?.customerName ?: "")
    }
    var customerPhone by remember(linkedOrder?.id) {
        mutableStateOf(linkedOrder?.customerPhone ?: "")
    }
    var smsText by rememberSaveable { mutableStateOf("") }
    var smsSenderId by rememberSaveable { mutableStateOf("") }
    var selectedImageUri by remember { mutableStateOf<Uri?>(null) }
    var localInputError by remember { mutableStateOf<String?>(null) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            selectedImageUri = uri
            localInputError = null
        }
    }

    val lookupPhone = if (selectedMode == CheckType.SMS) smsSenderId else customerPhone
    val flaggedMatch = remember(lookupPhone, customerName) {
        flaggedMatchLookup(lookupPhone, customerName)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("verify_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Column {
                        Text(
                            text = bi(language, "Verify Payment", "Payment Verify Karein"),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (linkedOrder != null) {
                            Text(
                                text = "${linkedOrder.orderRef} • ${linkedOrder.customerName}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Box(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier
                .fillMaxSize()
                .boutiqueAtmosphere()
                .padding(innerPadding)
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                AnimatedVisibility(visible = flaggedMatch != null) {
                    flaggedMatch?.let { match ->
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = DangerCrimsonContainer,
                            border = BorderStroke(1.5.dp, DangerCrimsonBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Icon(Icons.Filled.GppBad, contentDescription = null, tint = DangerCrimson)
                                Text(
                                    text = bi(
                                        language,
                                        "WARNING: ${match.buyerName} (${match.phoneNumber}) is on your Scammer List!",
                                        "KHABARDAR: ${match.buyerName} aap ki Scammer List mein hai!"
                                    ),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = DangerCrimson,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedButton(
                                    onClick = { onUnflagBuyer(match.id) },
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, SafeEmerald),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = SafeEmerald),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.testTag("verify_unflag_buyer_button")
                                ) {
                                    Text(bi(language, "Unflag", "Unflag"), style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }

                // Active AI Verification Result
                AnimatedVisibility(
                    visible = checkState is CheckUiState.ResultReady,
                    enter = fadeIn() + expandVertically(spring(stiffness = Spring.StiffnessMediumLow))
                ) {
                    if (checkState is CheckUiState.ResultReady) {
                        VerifyResultCard(
                            result = checkState.result,
                            linkedOrder = linkedOrder,
                            language = language,
                            onSave = { onSaveCheck(checkState.result) },
                            onApplyToOrder = { order ->
                                onApplyToLinkedOrder(checkState.result, order)
                                onBack()
                            },
                            onTrackBalance = {
                                onCreateOrderFromIncomplete(checkState.result)
                                onBack()
                            },
                            onFlagBuyer = {
                                val r = checkState.result
                                val reason = when {
                                    r.verdict == PaymentVerdict.INCOMPLETE -> ScamReason.INCOMPLETE_PAYMENT
                                    r.checkType == CheckType.SMS -> ScamReason.FAKE_SMS
                                    else -> ScamReason.FAKE_RECEIPT
                                }
                                onFlagScammer(
                                    r.senderName.ifBlank { customerName.ifBlank { "Unknown Buyer" } },
                                    r.senderPhone.ifBlank { lookupPhone },
                                    reason,
                                    r.summaryEn
                                )
                            },
                            onReset = {
                                selectedImageUri = null
                                smsText = ""
                                smsSenderId = ""
                                onResetResult()
                            }
                        )
                    }
                }

                // Step 1: Expected Amount
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            StepNumberBadge("1")
                            Text(
                                text = bi(language, "Expected Amount (PKR)", "Matlooba Rakam (PKR)"),
                                style = MaterialTheme.typography.titleMedium
                            )
                        }

                        OutlinedTextField(
                            value = expectedAmountText,
                            onValueChange = { expectedAmountText = it.filter(Char::isDigit).take(8); localInputError = null },
                            label = { Text(bi(language, "Expected Rs.", "Matlooba Rs.")) },
                            prefix = { Text("Rs. ", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("verify_expected_amount_input")
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            listOf(500L, 1500L, 2500L, 3500L, 5000L).forEach { preset ->
                                val selected = expectedAmountText == preset.toString()
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(50))
                                        .semantics { this.selected = selected }
                                        .clickable(role = Role.RadioButton) { expectedAmountText = preset.toString(); localInputError = null }
                                ) {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp)) {
                                        Text(
                                            text = formatPkr(preset),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = customerName,
                                onValueChange = { customerName = it.take(60) },
                                label = { Text(bi(language, "Buyer Name", "Customer Ka Naam")) },
                                leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            if (selectedMode == CheckType.SCREENSHOT) {
                                OutlinedTextField(
                                    value = customerPhone,
                                    onValueChange = { customerPhone = it.take(20) },
                                    label = { Text(bi(language, "Phone", "Phone Number")) },
                                    leadingIcon = { Icon(Icons.Filled.Phone, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                // Step 2: Receipt Screenshot or Payment SMS
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            StepNumberBadge("2")
                            Text(
                                text = bi(language, "Upload Receipt or Paste SMS", "Receipt Upload Ya SMS Paste Karein"),
                                style = MaterialTheme.typography.titleMedium
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            VerifyModeToggle(
                                icon = Icons.Filled.Image,
                                title = bi(language, "Receipt Photo", "Receipt Photo"),
                                selected = selectedMode == CheckType.SCREENSHOT,
                                onClick = { selectedMode = CheckType.SCREENSHOT; localInputError = null },
                                modifier = Modifier.weight(1f).testTag("verify_mode_screenshot")
                            )
                            VerifyModeToggle(
                                icon = Icons.Filled.Sms,
                                title = bi(language, "Payment SMS", "Payment SMS"),
                                selected = selectedMode == CheckType.SMS,
                                onClick = { selectedMode = CheckType.SMS; localInputError = null },
                                modifier = Modifier.weight(1f).testTag("verify_mode_sms")
                            )
                        }

                        if (selectedMode == CheckType.SCREENSHOT) {
                            val dashColor = if (selectedImageUri != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline
                            }
                            Surface(
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.large)
                                    .drawBehind {
                                        drawRoundRect(
                                            color = dashColor,
                                            cornerRadius = CornerRadius(26.dp.toPx(), 26.dp.toPx()),
                                            style = Stroke(
                                                width = 2.dp.toPx(),
                                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f), 0f)
                                            )
                                        )
                                    }
                                    .clickable(role = Role.Button) {
                                        photoPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    }
                                    .testTag("pick_receipt_image_button")
                            ) {
                                if (selectedImageUri != null) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(14.dp)) {
                                        AsyncImage(
                                            model = selectedImageUri,
                                            contentDescription = "Selected payment screenshot",
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.fillMaxWidth().height(200.dp).clip(MaterialTheme.shapes.small)
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(
                                            text = bi(language, "Tap to change screenshot", "Screenshot badalne ke liye tap karein"),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                } else {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 16.dp)
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            modifier = Modifier.size(56.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    Icons.Filled.ReceiptLong,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(28.dp)
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Text(
                                            text = bi(language, "Tap to Pick Receipt Screenshot", "Gallery Se Receipt Screenshot Chunein"),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Text(
                                            text = bi(language, "EasyPaisa, JazzCash, SadaPay, NayaPay or Bank slip", "EasyPaisa, JazzCash, SadaPay ya Bank screenshot"),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        } else {
                            OutlinedTextField(
                                value = smsSenderId,
                                onValueChange = { smsSenderId = it.take(30); localInputError = null },
                                label = { Text(bi(language, "Sender Number (3737, 8558 or 03XX)", "Kis Number Se Aaya? (3737/8558/03XX)")) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("verify_sms_sender_input")
                            )
                            OutlinedTextField(
                                value = smsText,
                                onValueChange = { smsText = it.take(700); localInputError = null },
                                label = { Text(bi(language, "Paste Payment SMS Text", "SMS Paste Karein")) },
                                minLines = 3,
                                maxLines = 5,
                                modifier = Modifier.fillMaxWidth().testTag("verify_sms_body_input")
                            )
                        }

                        if (!localInputError.isNullOrBlank()) InlineErrorBanner(message = localInputError!!)
                        if (checkState is CheckUiState.Error) {
                            InlineErrorBanner(message = checkState.message)
                            if (checkState.visionUnavailable && selectedMode == CheckType.SCREENSHOT) {
                                OutlinedButton(
                                    onClick = {
                                        selectedMode = CheckType.SMS
                                        localInputError = null
                                        onResetResult()
                                    },
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("switch_to_sms_verification_button")
                                ) {
                                    Icon(Icons.Filled.Sms, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        bi(
                                            language,
                                            "Vision Unavailable: Verify Payment SMS Instead",
                                            "Tasveer Check Band Hai: SMS Se Verify Karein"
                                        )
                                    )
                                }
                            }
                        }

                        val isAnalyzing = checkState is CheckUiState.Analyzing
                        Button(
                            onClick = {
                                val expectedAmt = expectedAmountText.toLongOrNull() ?: 0L
                                if (expectedAmt <= 0L) {
                                    localInputError = bi(language, "Enter expected amount in Rs.", "Expected rakam likhein.")
                                    return@Button
                                }
                                if (selectedMode == CheckType.SCREENSHOT) {
                                    val uri = selectedImageUri
                                    if (uri == null) {
                                        localInputError = bi(language, "Pick a receipt screenshot first.", "Pehle screenshot chunein.")
                                        return@Button
                                    }
                                    val bmp = decodeBitmapSafely(context, uri)
                                    if (bmp == null) {
                                        localInputError = bi(language, "Could not open image.", "Tasveer khul nahi saki.")
                                        return@Button
                                    }
                                    onAnalyzeScreenshot(bmp, expectedAmt, customerName, customerPhone, linkedOrder?.id)
                                } else {
                                    if (smsText.isBlank()) {
                                        localInputError = bi(language, "Paste the payment SMS first.", "Pehle SMS paste karein.")
                                        return@Button
                                    }
                                    onAnalyzeSms(smsText, smsSenderId, expectedAmt, customerName, linkedOrder?.id)
                                }
                            },
                            enabled = !isAnalyzing,
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(vertical = 15.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 54.dp)
                                .testTag("run_verify_payment_button")
                        ) {
                            if (isAnalyzing) {
                                CircularProgressIndicator(color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.5.dp, modifier = Modifier.size(20.dp))
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(bi(language, "Verifying payment...", "Payment check ho rahi hai..."))
                            } else {
                                Icon(Icons.Filled.VerifiedUser, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(bi(language, "Verify Payment Now", "Payment Check Karein"))
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun VerifyModeToggle(
    icon: ImageVector,
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .heightIn(min = 56.dp)
            .clip(MaterialTheme.shapes.medium)
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(12.dp)
        ) {
            Icon(icon, contentDescription = null, tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun VerifyResultCard(
    result: AnalysisResult,
    linkedOrder: CustomerOrder?,
    language: AppLanguage,
    onSave: () -> Unit,
    onApplyToOrder: (CustomerOrder) -> Unit,
    onTrackBalance: () -> Unit,
    onFlagBuyer: () -> Unit,
    onReset: () -> Unit
) {
    val palette = verdictPalette(result.verdict)
    val summaryText = if (language == AppLanguage.ROMAN_URDU) result.summaryUrdu else result.summaryEn

    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(2.dp, palette.border),
        modifier = Modifier.fillMaxWidth().testTag("verify_result_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.container)
                    .padding(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Surface(shape = CircleShape, color = palette.accent, modifier = Modifier.size(44.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(palette.icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(26.dp))
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        VerdictBadgeChip(verdict = result.verdict, language = language)
                        Text(
                            text = verdictTitle(result.verdict, language),
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.accent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(16.dp)) {
                Text(text = summaryText, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)

                val targetProgress = if (result.expectedAmount > 0L) {
                    (result.detectedAmount.toFloat() / result.expectedAmount.toFloat()).coerceIn(0f, 1f)
                } else 0f
                val animatedProgress by animateFloatAsState(targetValue = targetProgress, label = "verify_progress")
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    color = palette.accent,
                    trackColor = MaterialTheme.colorScheme.outlineVariant,
                    strokeCap = StrokeCap.Round,
                    modifier = Modifier.fillMaxWidth().height(10.dp)
                )

                Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "${bi(language, "Expected", "Matlooba")}: ${formatPkr(result.expectedAmount)}",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        text = "${bi(language, "Found", "Mili Rakam")}: ${formatPkr(result.detectedAmount)}",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.accent,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (result.checkType == CheckType.SCREENSHOT) {
                    val trustBg = when (result.crossCheckTrustLevel) {
                        OrderTrustLevel.VERIFIED -> SafeEmeraldContainer
                        OrderTrustLevel.RED_FLAG -> DangerCrimsonContainer
                        OrderTrustLevel.UNCONFIRMED -> MaterialTheme.colorScheme.surfaceVariant
                    }
                    val trustFg = when (result.crossCheckTrustLevel) {
                        OrderTrustLevel.VERIFIED -> SafeEmerald
                        OrderTrustLevel.RED_FLAG -> DangerCrimson
                        OrderTrustLevel.UNCONFIRMED -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    val trustIcon = when (result.crossCheckTrustLevel) {
                        OrderTrustLevel.VERIFIED -> Icons.Filled.VerifiedUser
                        OrderTrustLevel.RED_FLAG -> Icons.Filled.GppBad
                        OrderTrustLevel.UNCONFIRMED -> Icons.Filled.ReceiptLong
                    }
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = trustBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Icon(trustIcon, contentDescription = null, tint = trustFg, modifier = Modifier.size(18.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${bi(language, "Phone Cross-Check", "Phone Tasdeeq")}: ${orderTrustLabel(result.crossCheckTrustLevel, language)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = trustFg
                                )
                                Text(
                                    text = result.confidenceNote,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = trustFg
                                )
                            }
                        }
                    }
                }

                if (result.redFlags.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        result.redFlags.forEach { flag ->
                            Text(text = "• $flag", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                // If verifying a specific order and payment is SAFE or INCOMPLETE -> 1-tap apply to order!
                if (linkedOrder != null && linkedOrder.parsedStatus != OrderStatus.PAID && result.verdict != PaymentVerdict.SCAM_ALERT && result.detectedAmount > 0L) {
                    Button(
                        onClick = { onApplyToOrder(linkedOrder) },
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (result.verdict == PaymentVerdict.SAFE) SafeEmerald else WarningAmber
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .testTag("apply_verified_payment_button")
                    ) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (result.verdict == PaymentVerdict.SAFE) {
                                bi(language, "Confirm & Mark ${linkedOrder.orderRef} PAID", "${linkedOrder.orderRef} Verified Paid Mark Karein")
                            } else {
                                bi(language, "Record Partial ${formatPkr(result.detectedAmount)} on Order", "Partial ${formatPkr(result.detectedAmount)} Save Karein")
                            }
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    FilledTonalButton(
                        onClick = onSave,
                        enabled = !result.savedToHistory,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) {
                        Icon(
                            if (result.savedToHistory) Icons.Filled.BookmarkAdded else Icons.Filled.BookmarkBorder,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (result.savedToHistory) bi(language, "Saved", "Save Ho Gaya") else bi(language, "Save Check", "Check Save Karein"))
                    }

                    if (result.verdict == PaymentVerdict.SCAM_ALERT) {
                        Button(
                            onClick = onFlagBuyer,
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(containerColor = DangerCrimson),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Filled.Flag, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(bi(language, "Flag Scammer", "Scammer Flag Karein"))
                        }
                    } else if (linkedOrder == null && result.verdict == PaymentVerdict.INCOMPLETE) {
                        Button(
                            onClick = onTrackBalance,
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(containerColor = WarningAmber),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text(bi(language, "Track Balance", "Baqi Track Karein"))
                        }
                    }
                }

                OutlinedButton(
                    onClick = onReset,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(bi(language, "Check Another", "Naya Check Karein"))
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
private fun decodeBitmapSafely(context: Context, uri: Uri): Bitmap? {
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                decoder.isMutableRequired = false
            }
        } else {
            MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
        }
    } catch (_: Exception) {
        null
    }
}
