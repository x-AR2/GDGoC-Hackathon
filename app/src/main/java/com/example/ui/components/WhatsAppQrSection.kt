package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.AppLanguage
import com.example.util.PaymentQrGenerator
import com.example.util.bi
import com.example.whatsapp.BridgePairingResult
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed interface WhatsAppQrRenderState {
    data object Loading : WhatsAppQrRenderState
    data class Ready(val bitmap: Bitmap) : WhatsAppQrRenderState
    data object Failed : WhatsAppQrRenderState
}

@Composable
fun WhatsAppPairingResultBox(
    language: AppLanguage,
    pairing: BridgePairingResult,
    pairingBusy: Boolean,
    onRefreshQr: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.background,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .testTag("bridge_pairing_result_box")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(12.dp)
        ) {
            if (pairing.ok && pairing.code.isNotBlank()) {
                Text(
                    text = bi(language, "WhatsApp Link Code", "WhatsApp Link Code"),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = pairing.code,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = bi(
                        language,
                        "In WhatsApp > Linked Devices > Link with phone number, enter this 8-character code.",
                        "WhatsApp > Linked Devices > Link with phone number mein yeh code darj karein."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (pairing.ok && pairing.qrPayload.isNotBlank()) {
                val qrRenderState by produceState<WhatsAppQrRenderState>(
                    initialValue = WhatsAppQrRenderState.Loading,
                    key1 = pairing.qrPayload
                ) {
                    val bmp = withContext(Dispatchers.Default) {
                        PaymentQrGenerator.generateQrBitmap(
                            content = pairing.qrPayload,
                            sizePx = 420,
                            errorCorrectionLevel = ErrorCorrectionLevel.M
                        )
                    }
                    value = if (bmp != null) {
                        WhatsAppQrRenderState.Ready(bmp)
                    } else {
                        WhatsAppQrRenderState.Failed
                    }
                }
                when (val renderState = qrRenderState) {
                    is WhatsAppQrRenderState.Ready -> {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Image(
                                bitmap = renderState.bitmap.asImageBitmap(),
                                contentDescription = bi(language, "WhatsApp Bridge QR", "WhatsApp Bridge QR"),
                                modifier = Modifier
                                    .padding(10.dp)
                                    .size(196.dp)
                                    .testTag("bridge_qr_image")
                            )
                        }
                    }
                    WhatsAppQrRenderState.Failed -> {
                        Text(
                            text = bi(
                                language,
                                "Could not render QR image. Tap Refresh QR below.",
                                "QR image tayar nahi ho saki. Neeche Naya QR dabayein."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("bridge_qr_render_error")
                        )
                    }
                    WhatsAppQrRenderState.Loading -> {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(196.dp)
                        ) {
                            CircularProgressIndicator(strokeWidth = 2.5.dp)
                        }
                    }
                }
                Text(
                    text = bi(
                        language,
                        "Open WhatsApp > Linked Devices > Link a Device and scan this QR.",
                        "WhatsApp > Linked Devices > Link a Device kholen aur yeh QR scan karein."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (pairing.ok && pairing.pending) {
                CircularProgressIndicator(strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                Text(
                    text = bi(
                        language,
                        pairing.messageEn.ifBlank { "Generating WhatsApp QR code..." },
                        pairing.messageUrdu.ifBlank { "WhatsApp QR code tayar ho raha hai..." }
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    text = bi(language, pairing.messageEn, pairing.messageUrdu),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (pairing.ok && pairing.expiresAtMs > 0L) {
                val expiryLabel = remember(pairing.expiresAtMs) {
                    SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(pairing.expiresAtMs))
                }
                Text(
                    text = bi(language, "Expires around $expiryLabel", "Khatam hone ka waqt: $expiryLabel"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (pairing.ok && pairing.qrPayload.isNotBlank()) {
                    TextButton(
                        onClick = onRefreshQr,
                        enabled = !pairingBusy,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("bridge_refresh_qr_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(bi(language, "Refresh QR", "Naya QR"))
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("bridge_dismiss_pairing_button")
                ) {
                    Text(bi(language, "Dismiss", "Band Karein"))
                }
            }
        }
    }
}

const val DEV_SECRET_PASSCODE = "Ghost"

@Composable
fun DevPasscodeDialog(
    language: AppLanguage,
    onUnlockSuccess: () -> Unit,
    onDismiss: () -> Unit
) {
    var codeInput by remember { mutableStateOf("") }
    var showCode by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val tryUnlock = {
        if (codeInput.trim() == DEV_SECRET_PASSCODE) {
            errorText = null
            codeInput = ""
            onUnlockSuccess()
        } else {
            errorText = bi(
                language,
                "Incorrect secret code.",
                "Galat secret code."
            )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = bi(language, "Developer Section Locked", "Developer Section Lock Hai"),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = bi(
                        language,
                        "Enter the secret code to open Developer tools.",
                        "Developer section kholne ke liye secret code darj karein."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = codeInput,
                    onValueChange = {
                        codeInput = it.take(32)
                        errorText = null
                    },
                    label = { Text(bi(language, "Secret Code", "Secret Code")) },
                    singleLine = true,
                    visualTransformation = if (showCode) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showCode = !showCode }) {
                            Icon(
                                imageVector = if (showCode) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = null
                            )
                        }
                    },
                    isError = errorText != null,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dev_passcode_input")
                )
                errorText?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("dev_passcode_error_text")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = tryUnlock,
                modifier = Modifier.testTag("dev_passcode_submit_button")
            ) {
                Text(bi(language, "Unlock", "Kholen"))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("dev_passcode_cancel_button")
            ) {
                Text(bi(language, "Cancel", "Cancel"))
            }
        },
        modifier = Modifier.testTag("dev_passcode_dialog")
    )
}
