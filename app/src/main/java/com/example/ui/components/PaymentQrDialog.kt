package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import android.graphics.Bitmap
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.AppLanguage
import com.example.data.CustomerOrder
import com.example.data.ShopProfile
import com.example.ui.theme.RoseSilkEnd
import com.example.ui.theme.RoseSilkMid
import com.example.ui.theme.RoseSilkStart
import com.example.util.PaymentQrGenerator
import com.example.util.bi
import com.example.util.formatPkr

@Composable
fun PaymentQrDialog(
    language: AppLanguage,
    shopProfile: ShopProfile,
    order: CustomerOrder,
    onDismiss: () -> Unit,
    onVerifyOrderClick: () -> Unit,
    onCopiedNotice: (String) -> Unit
) {
    val context = LocalContext.current

    val amountToPay = order.remainingAmount.takeIf { it > 0L } ?: order.totalAmount
    val ref = order.orderRef.ifBlank { "SK-ORDER" }
    val checkCode = remember(ref, amountToPay, shopProfile.accountNumber) {
        PaymentQrGenerator.computeCheckCode(ref, amountToPay, shopProfile.accountNumber)
    }
    val paymentLink = remember(shopProfile, order) {
        order.paymentLink.ifBlank {
            PaymentQrGenerator.buildPaymentLink(
                shop = shopProfile,
                orderRef = ref,
                amountPkr = amountToPay,
                itemSummary = order.itemNote
            )
        }
    }
    val qrPayload = remember(shopProfile, order, paymentLink) {
        PaymentQrGenerator.buildQrPayload(
            shop = shopProfile,
            orderRef = ref,
            amountPkr = amountToPay,
            itemSummary = order.itemNote,
            paymentLink = paymentLink
        )
    }
    val qrBitmap by produceState<Bitmap?>(initialValue = null, qrPayload) {
        value = withContext(Dispatchers.Default) {
            PaymentQrGenerator.generateQrBitmap(qrPayload, 512)
        }
    }
    val coroutineScope = rememberCoroutineScope()
    var sharingQrCard by remember { mutableStateOf(false) }
    val whatsappMessage = remember(shopProfile, order, paymentLink) {
        PaymentQrGenerator.buildWhatsAppPaymentMessage(
            shop = shopProfile,
            orderRef = ref,
            itemSummary = order.itemNote.ifBlank { bi(language, "Your Order", "Aap Ka Order") },
            amountPkr = amountToPay,
            paymentLink = paymentLink
        )
    }
    val bracketColor = MaterialTheme.colorScheme.primary

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            shape = MaterialTheme.shapes.extraLarge,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 24.dp)
                .testTag("payment_qr_dialog")
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                // Rose-Silk Header Banner with Amount
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                colors = listOf(RoseSilkStart, RoseSilkMid, RoseSilkEnd)
                            )
                        )
                        .padding(horizontal = 18.dp, vertical = 16.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.QrCode2,
                                    contentDescription = null,
                                    tint = Color.White
                                )
                                Text(
                                    text = bi(language, "Payment QR & Link", "Payment QR Aur Link"),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            IconButton(onClick = onDismiss) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = bi(language, "Close", "Band Karein"),
                                    tint = Color.White
                                )
                            }
                        }

                        Text(
                            text = "${shopProfile.shopName.ifBlank { "Seller Shield Shop" }} • $ref • ${bi(language, "Code", "Code")} $checkCode",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.9f)
                        )
                        Text(
                            text = formatPkr(amountToPay),
                            style = MaterialTheme.typography.displaySmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                        if (order.itemNote.isNotBlank()) {
                            Text(
                                text = "${order.customerName} • ${order.itemNote}",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.9f),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp)
                ) {
                    // Scannable QR Code Frame with Rose Corner Brackets
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = Color.White,
                        shadowElevation = 2.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.padding(vertical = 4.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .padding(14.dp)
                                .drawBehind {
                                    val stroke = 3.5.dp.toPx()
                                    val len = 20.dp.toPx()
                                    val inset = 2.dp.toPx()
                                    // Top-left
                                    drawLine(bracketColor, Offset(inset, inset), Offset(inset + len, inset), stroke, StrokeCap.Round)
                                    drawLine(bracketColor, Offset(inset, inset), Offset(inset, inset + len), stroke, StrokeCap.Round)
                                    // Top-right
                                    drawLine(bracketColor, Offset(size.width - inset, inset), Offset(size.width - inset - len, inset), stroke, StrokeCap.Round)
                                    drawLine(bracketColor, Offset(size.width - inset, inset), Offset(size.width - inset, inset + len), stroke, StrokeCap.Round)
                                    // Bottom-left
                                    drawLine(bracketColor, Offset(inset, size.height - inset), Offset(inset + len, size.height - inset), stroke, StrokeCap.Round)
                                    drawLine(bracketColor, Offset(inset, size.height - inset), Offset(inset, size.height - inset - len), stroke, StrokeCap.Round)
                                    // Bottom-right
                                    drawLine(bracketColor, Offset(size.width - inset, size.height - inset), Offset(size.width - inset - len, size.height - inset), stroke, StrokeCap.Round)
                                    drawLine(bracketColor, Offset(size.width - inset, size.height - inset), Offset(size.width - inset, size.height - inset - len), stroke, StrokeCap.Round)
                                }
                                .padding(8.dp)
                        ) {
                            val currentBitmap = qrBitmap
                            if (currentBitmap != null) {
                                Image(
                                    bitmap = currentBitmap.asImageBitmap(),
                                    contentDescription = "Scannable Payment QR Code for $ref",
                                    modifier = Modifier
                                        .size(204.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                )
                            } else {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.size(204.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(32.dp),
                                        strokeWidth = 3.dp
                                    )
                                }
                            }
                        }
                    }

                    // Direct Account Info
                    Text(
                        text = "${shopProfile.parsedPaymentMethod.displayName}: ${shopProfile.accountNumber.ifBlank { bi(language, "Set in Bot Setup", "Bot Setup mein add karein") }}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (shopProfile.accountTitle.isNotBlank()) {
                        Text(
                            text = shopProfile.accountTitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Clickable Payment Link Box
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable(role = Role.Button) {
                                        PaymentQrGenerator.openPaymentLink(context, paymentLink, whatsappMessage)
                                    }
                                    .padding(horizontal = 4.dp)
                                    .testTag("open_payment_link_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = bi(language, "Open payment link", "Payment link kholen"),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = paymentLink,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            IconButton(
                                onClick = {
                                    copyTextToClipboard(context, "Seller Shield Payment Link", paymentLink)
                                    onCopiedNotice(
                                        bi(
                                            language,
                                            "Payment link copied!",
                                            "Payment link copy ho gaya!"
                                        )
                                    )
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ContentCopy,
                                    contentDescription = bi(language, "Copy payment link", "Payment link copy karein"),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    // Primary Share QR Image to WhatsApp CTA (existing PNG flow)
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
                                            customerName = order.customerName,
                                            itemNote = order.itemNote,
                                            amountPkr = amountToPay,
                                            paymentLink = paymentLink
                                        )
                                    }
                                    if (cardUri != null) {
                                        PaymentQrGenerator.shareQrCardToWhatsApp(
                                            context = context,
                                            qrCardUri = cardUri,
                                            captionText = whatsappMessage,
                                            chooserTitle = bi(language, "Share Payment QR on WhatsApp", "QR Card WhatsApp Par Bhejein")
                                        )
                                    } else {
                                        PaymentQrGenerator.openWhatsAppWithPaymentText(context, order.customerPhone, whatsappMessage)
                                    }
                                } finally {
                                    sharingQrCard = false
                                }
                            }
                        },
                        shape = RoundedCornerShape(50),
                        elevation = ButtonDefaults.buttonElevation(defaultElevation = 3.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .testTag("share_qr_whatsapp_button")
                    ) {
                        if (sharingQrCard) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(20.dp))
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = bi(language, "Share QR Card on WhatsApp", "QR Card WhatsApp Par Bhejein"),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }

                    // Copy Link + Share Link as Text
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        FilledTonalButton(
                            onClick = {
                                copyTextToClipboard(context, "SakhiSafe Payment Link", paymentLink)
                                onCopiedNotice(
                                    bi(language, "Payment link copied!", "Payment link copy ho gaya!")
                                )
                            },
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("copy_payment_link_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(bi(language, "Copy Link", "Link Copy"))
                        }

                        FilledTonalButton(
                            onClick = {
                                PaymentQrGenerator.sharePaymentLinkAsText(
                                    context = context,
                                    messageText = whatsappMessage,
                                    chooserTitle = bi(language, "Share Payment Link", "Payment Link Share Karein")
                                )
                            },
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("share_link_text_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(bi(language, "Share Text", "Text Share"))
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onVerifyOrderClick()
                        },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("verify_from_qr_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VerifiedUser,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(bi(language, "Verify Payment Later", "Payment Verify Karein"))
                    }
                }
            }
        }
    }
}
