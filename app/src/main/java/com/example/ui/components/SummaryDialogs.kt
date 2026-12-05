package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.AppLanguage
import com.example.data.CustomerOrder
import com.example.data.ScamReason
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.DangerCrimsonContainer
import com.example.util.bi
import com.example.util.formatPkr
import com.example.util.scamReasonLabel

@Composable
fun QuickNewOrderDialog(
    language: AppLanguage,
    onDismiss: () -> Unit,
    onConfirm: (name: String, phone: String, item: String, total: Long, paid: Long) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var item by remember { mutableStateOf("") }
    var totalText by remember { mutableStateOf("") }
    var paidText by remember { mutableStateOf("0") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(bi(language, "New Order & Payment QR", "Naya Order Aur QR"), style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(100); error = null },
                    label = { Text(bi(language, "Customer Name *", "Customer Naam *")) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth().testTag("dialog_order_name")
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it.take(30) },
                    label = { Text(bi(language, "WhatsApp Number", "WhatsApp Number")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = item,
                    onValueChange = { item = it.take(180) },
                    label = { Text(bi(language, "Item (e.g. 1x Pink Suit)", "Cheez (maslan 1x Pink Suit)")) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = totalText,
                        onValueChange = { totalText = it.filter(Char::isDigit).take(8); error = null },
                        label = { Text(bi(language, "Total Rs. *", "Total Rs. *"), maxLines = 1, softWrap = false) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.weight(1f).testTag("dialog_order_total")
                    )
                    OutlinedTextField(
                        value = paidText,
                        onValueChange = { paidText = it.filter(Char::isDigit).take(8); error = null },
                        label = { Text(bi(language, "Paid Rs.", "Mila Rs."), maxLines = 1, softWrap = false) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (!error.isNullOrBlank()) {
                    Text(text = error!!, color = DangerCrimson, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val total = totalText.toLongOrNull() ?: 0L
                    val paid = paidText.toLongOrNull() ?: 0L
                    when {
                        name.isBlank() -> error = bi(language, "Enter customer name.", "Customer ka naam likhein.")
                        total <= 0L -> error = bi(language, "Total must be > 0.", "Total rakam 0 se zyada ho.")
                        paid > total -> error = bi(language, "Paid cannot exceed total.", "Mila paisa total se zyada nahi ho sakta.")
                        else -> onConfirm(name, phone, item, total, paid)
                    }
                },
                shape = CircleShape,
                modifier = Modifier.heightIn(min = 48.dp).testTag("dialog_order_save_button")
            ) {
                Text(bi(language, "Create & Get QR", "Order Aur QR Banayein"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(bi(language, "Cancel", "Mansookh"))
            }
        }
    )
}

@Composable
fun QuickAddPaymentDialog(
    language: AppLanguage,
    order: CustomerOrder,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit
) {
    var amountText by remember { mutableStateOf(order.remainingAmount.toString()) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(bi(language, "Record Cash / Payment", "Cash / Payment Darj Karein"), style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = bi(
                        language,
                        "${order.customerName} owes ${formatPkr(order.remainingAmount)}.",
                        "${order.customerName} ke ${formatPkr(order.remainingAmount)} baqi hain."
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it.filter(Char::isDigit).take(8); error = null },
                    label = { Text(bi(language, "Amount Received (Rs.)", "Mili Rakam (Rs.)")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!error.isNullOrBlank()) {
                    Text(text = error!!, color = DangerCrimson, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val amt = amountText.toLongOrNull() ?: 0L
                    if (amt <= 0L) error = bi(language, "Enter valid amount.", "Sahi rakam likhein.")
                    else onConfirm(amt)
                },
                shape = CircleShape,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(bi(language, "Save", "Save Karein"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(bi(language, "Cancel", "Mansookh"))
            }
        }
    )
}

@Composable
fun QuickFlagBuyerDialog(
    language: AppLanguage,
    onDismiss: () -> Unit,
    onConfirm: (name: String, phone: String, reason: ScamReason, notes: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf(ScamReason.FAKE_RECEIPT) }
    var notes by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(bi(language, "Flag Scammer", "Scammer Add Karein"), style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(100); error = null },
                    label = { Text(bi(language, "Buyer Name *", "Naam *")) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it.take(30); error = null },
                    label = { Text(bi(language, "Phone Number", "Phone Number")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ScamReason.entries.forEach { itemReason ->
                        val isSelected = reason == itemReason
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) DangerCrimsonContainer else MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, if (isSelected) DangerCrimson else MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .semantics { selected = isSelected }
                                .clickable(role = Role.RadioButton) { reason = itemReason }
                        ) {
                            Box(contentAlignment = Alignment.CenterStart, modifier = Modifier.padding(horizontal = 12.dp)) {
                                Text(
                                    text = scamReasonLabel(itemReason, language),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isSelected) DangerCrimson else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it.take(300) },
                    label = { Text(bi(language, "Note (Optional)", "Note")) },
                    maxLines = 2,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!error.isNullOrBlank()) {
                    Text(text = error!!, color = DangerCrimson, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isBlank() && phone.isBlank()) {
                        error = bi(language, "Enter name or phone.", "Naam ya phone likhein.")
                    } else {
                        onConfirm(name.ifBlank { phone }, phone, reason, notes)
                    }
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = DangerCrimson),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(bi(language, "Flag", "Flag Karein"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(bi(language, "Cancel", "Mansookh"))
            }
        }
    )
}

@Composable
fun CustomAmountQrDialog(
    language: AppLanguage,
    onDismiss: () -> Unit,
    onGenerate: (amountPkr: Long, customerName: String, note: String) -> Unit
) {
    var amountText by remember { mutableStateOf("") }
    var customerName by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Filled.QrCode2,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = bi(language, "Custom Amount QR", "Custom Rakam QR"),
                    style = MaterialTheme.typography.titleLarge
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = bi(
                        language,
                        "Create a one-tap payment QR & WhatsApp link for any custom PKR amount. Saved to Orders so you can verify later.",
                        "Kisi bhi rakam ka Payment QR aur WhatsApp link banayein. Order list mein khud save hoga."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it.filter(Char::isDigit).take(8); error = null },
                    label = { Text(bi(language, "Amount in PKR *", "Rakam Rupees Mein *")) },
                    placeholder = { Text(bi(language, "e.g. 2500", "maslan 2500")) },
                    prefix = { Text("Rs. ", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_amount_pkr_input")
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    listOf(500L, 1000L, 2500L, 5000L).forEach { preset ->
                        val selected = amountText == preset.toString()
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(50))
                                .semantics { this.selected = selected }
                                .clickable(role = Role.RadioButton) {
                                    amountText = preset.toString()
                                    error = null
                                }
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 14.dp)
                            ) {
                                Text(
                                    text = formatPkr(preset),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    }
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = customerName,
                    onValueChange = { customerName = it.take(100) },
                    label = { Text(bi(language, "Customer Name (Optional)", "Customer Naam (Optional)")) },
                    placeholder = { Text(bi(language, "e.g. Hina Tariq", "maslan Hina Tariq")) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_amount_name_input")
                )

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(180) },
                    label = { Text(bi(language, "Note (Optional)", "Note (Optional)")) },
                    placeholder = { Text(bi(language, "e.g. Advance payment, Delivery charges", "maslan Advance ya Delivery")) },
                    maxLines = 2,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_amount_note_input")
                )

                if (!error.isNullOrBlank()) {
                    Text(
                        text = error!!,
                        color = DangerCrimson,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val amount = amountText.toLongOrNull() ?: 0L
                    when {
                        amount <= 0L -> error = bi(
                            language,
                            "Enter an amount greater than 0 PKR.",
                            "0 se zyada rakam likhein."
                        )
                        amount > 100_000_000L -> error = bi(
                            language,
                            "Amount cannot exceed Rs. 100,000,000.",
                            "Rakam Rs. 100,000,000 se kam rakhein."
                        )
                        else -> onGenerate(amount, customerName, note)
                    }
                },
                shape = CircleShape,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("custom_amount_generate_button")
            ) {
                Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(bi(language, "Generate QR & Link", "QR Aur Link Banayein"))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(bi(language, "Cancel", "Mansookh"))
            }
        }
    )
}
