package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.AppLanguage
import com.example.payment.capture.DeniedAction
import com.example.payment.capture.InstalledAppOption
import com.example.payment.capture.PaymentWatcherPrefs
import com.example.payment.capture.PaymentWatcherSettings
import com.example.payment.capture.PermissionHelper
import com.example.payment.capture.PermissionSnapshot
import com.example.payment.capture.PermissionType
import com.example.payment.capture.SmsInboxScanner
import com.example.payment.parser.PaymentParserRegistry
import com.example.ui.components.boutiqueAtmosphere
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.DangerCrimsonBorder
import com.example.ui.theme.DangerCrimsonContainer
import com.example.ui.theme.SafeEmerald
import com.example.ui.theme.SafeEmeraldContainer
import com.example.util.PaymentQrGenerator
import com.example.util.bi
import com.example.util.formatShortDate
import com.google.firebase.Timestamp
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeepRunningHelpScreen(
    language: AppLanguage,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var batteryIgnored by remember {
        mutableStateOf(PermissionHelper.isIgnoringBatteryOptimizations(context))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryIgnored = PermissionHelper.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("keep_running_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Text(
                        text = bi(language, "Keep Seller Shield Running", "Seller Shield Ko Chalta Rakhein"),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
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
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                Text(
                    text = bi(
                        language,
                        "Many phones pause background apps to save battery. Follow your phone brand steps below so wallet notifications and SMS alerts never stop.",
                        "Kai phones battery bachane ke liye apps ko band kar dete hain. Neeche apne phone ke mutabiq settings kar lein taake alerts na rukein."
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )

                Button(
                    onClick = { PaymentWatcherPrefs.openBatteryOptimizationSettings(context) },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag("battery_optimization_settings_button")
                ) {
                    Icon(Icons.Filled.BatteryChargingFull, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        if (batteryIgnored) {
                            bi(language, "Battery Unrestricted (Open Settings)", "Battery Unrestricted Hai (Settings Kholein)")
                        } else {
                            bi(language, "Open Battery Optimization Settings", "Battery Settings Kholein")
                        }
                    )
                }

                OutlinedButton(
                    onClick = { PaymentQrGenerator.openAppDetailsSettings(context) },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text(bi(language, "Open Seller Shield App Info", "App Info Settings Kholein"))
                }

                OemGuideCard(
                    brand = "Xiaomi / Redmi / Poco (MIUI & HyperOS)",
                    stepsEn = "1. Open Battery Optimization above -> choose 'All apps' -> Seller Shield -> 'Don't optimize' (No restrictions).\n2. Open App Info -> Autostart -> Turn ON.\n3. Open Recent Apps -> long press Seller Shield -> tap the Lock icon.",
                    stepsUrdu = "1. Upar Battery Settings mein Seller Shield ko 'No restrictions' par rakhein.\n2. App Info mein 'Autostart' ON karein.\n3. Recent Apps mein Seller Shield par lock lagayein.",
                    language = language
                )
                OemGuideCard(
                    brand = "Oppo / Realme (ColorOS)",
                    stepsEn = "1. App Info -> Battery usage -> Allow background activity & Allow auto-launch.\n2. Recent Apps -> tap menu -> Lock Seller Shield.",
                    stepsUrdu = "1. App Info -> Battery usage mein 'Allow background activity' aur 'Auto-launch' ON karein.\n2. Recent Apps mein Seller Shield ko lock karein.",
                    language = language
                )
                OemGuideCard(
                    brand = "Vivo / iQOO (Funtouch OS)",
                    stepsEn = "1. Settings -> Battery -> Background power consumption management -> Seller Shield -> High background power usage.\n2. iManager -> App manager -> Autostart -> Turn ON Seller Shield.",
                    stepsUrdu = "1. Battery settings mein Seller Shield ko 'High background power usage' dein.\n2. iManager mein 'Autostart' ON karein.",
                    language = language
                )
                OemGuideCard(
                    brand = "Samsung (One UI)",
                    stepsEn = "1. App Info -> Battery -> Choose 'Unrestricted'.\n2. Settings -> Device care -> Battery -> Background usage limits -> Never sleeping apps -> Add Seller Shield.\n3. If Notification Access or APK settings appear locked, check Settings -> Security and privacy -> Auto Blocker.",
                    stepsUrdu = "1. App Info -> Battery -> 'Unrestricted' chunein.\n2. Device care mein 'Never sleeping apps' mein Seller Shield add karein.\n3. Agar Notification Access band lage toh Settings -> Security and privacy -> Auto Blocker check karein.",
                    language = language
                )
            }
        }
    }
}

@Composable
private fun OemGuideCard(
    brand: String,
    stepsEn: String,
    stepsUrdu: String,
    language: AppLanguage
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(14.dp)) {
            Text(text = brand, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                text = if (language == AppLanguage.ROMAN_URDU) stepsUrdu else stepsEn,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermissionsAndPrivacyScreen(
    language: AppLanguage,
    settings: PaymentWatcherSettings,
    onTogglePause: (Boolean) -> Unit,
    onDeleteAllEvidence: () -> Unit,
    onSmsPermissionGranted: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = remember(context) { context.findPermissionActivity() }
    val isSamsung = remember { PermissionHelper.isSamsungOneUiDevice() }
    val isSideloaded = remember(context) { PermissionHelper.isSideloadedApp(context) }

    var showDeleteConfirm by remember { mutableStateOf(false) }
    var pendingRationaleType by remember { mutableStateOf<PermissionType?>(null) }
    var showOpenSettingsForType by remember { mutableStateOf<PermissionType?>(null) }
    var showRestrictedSettingsDialog by remember { mutableStateOf(false) }

    var smsDeniedCount by remember { mutableIntStateOf(0) }
    var smsRequestedBefore by remember { mutableStateOf(false) }
    var smsNeedsOpenSettings by remember { mutableStateOf(false) }

    var postNotifDeniedCount by remember { mutableIntStateOf(0) }
    var postNotifRequestedBefore by remember { mutableStateOf(false) }
    var postNotifNeedsOpenSettings by remember { mutableStateOf(false) }

    var smsGranted by remember {
        mutableStateOf(
            SmsInboxScanner.hasReadSmsPermission(context) && SmsInboxScanner.hasReceiveSmsPermission(context)
        )
    }
    var notifPostGranted by remember {
        mutableStateOf(SmsInboxScanner.hasPostNotificationsPermission(context))
    }
    var listenerEnabled by remember {
        mutableStateOf(PaymentQrGenerator.isNotificationListenerEnabled(context))
    }
    var batteryIgnored by remember {
        mutableStateOf(PermissionHelper.isIgnoringBatteryOptimizations(context))
    }

    fun refreshAllPermissionStates() {
        val nextSms = SmsInboxScanner.hasReadSmsPermission(context) && SmsInboxScanner.hasReceiveSmsPermission(context)
        val nextPost = SmsInboxScanner.hasPostNotificationsPermission(context)
        val nextListener = PaymentQrGenerator.isNotificationListenerEnabled(context)
        val nextBattery = PermissionHelper.isIgnoringBatteryOptimizations(context)
        if (!smsGranted && nextSms) {
            onSmsPermissionGranted()
        }
        smsGranted = nextSms
        notifPostGranted = nextPost
        listenerEnabled = nextListener
        batteryIgnored = nextBattery
        if (nextSms) smsNeedsOpenSettings = false
        if (nextPost) postNotifNeedsOpenSettings = false
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshAllPermissionStates()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val smsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val ok = result[Manifest.permission.RECEIVE_SMS] == true &&
            result[Manifest.permission.READ_SMS] == true
        smsRequestedBefore = true
        smsGranted = ok || (SmsInboxScanner.hasReadSmsPermission(context) && SmsInboxScanner.hasReceiveSmsPermission(context))
        if (smsGranted) {
            smsNeedsOpenSettings = false
            onSmsPermissionGranted()
        } else {
            smsDeniedCount += 1
            val shouldShowRationale = activity?.let {
                ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.READ_SMS) ||
                    ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.RECEIVE_SMS)
            } ?: false
            val offerSettings = PermissionHelper.shouldOfferOpenSettingsAfterDenial(
                permissionGranted = false,
                denialCount = smsDeniedCount,
                shouldShowRationale = shouldShowRationale,
                hasRequestedBefore = smsRequestedBefore
            )
            if (offerSettings) {
                smsNeedsOpenSettings = true
                showOpenSettingsForType = PermissionType.SMS
            }
        }
    }

    val postNotifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        postNotifRequestedBefore = true
        notifPostGranted = granted || SmsInboxScanner.hasPostNotificationsPermission(context)
        if (notifPostGranted) {
            postNotifNeedsOpenSettings = false
        } else {
            postNotifDeniedCount += 1
            val shouldShowRationale = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && activity != null) {
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
            } else {
                false
            }
            val offerSettings = PermissionHelper.shouldOfferOpenSettingsAfterDenial(
                permissionGranted = false,
                denialCount = postNotifDeniedCount,
                shouldShowRationale = shouldShowRationale,
                hasRequestedBefore = postNotifRequestedBefore
            )
            if (offerSettings) {
                postNotifNeedsOpenSettings = true
                showOpenSettingsForType = PermissionType.POST_NOTIFICATIONS
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("permissions_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Text(
                        text = bi(language, "Permissions & Privacy", "Ijazat Aur Privacy"),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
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
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                // Instant Pause Switch
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = bi(language, "Pause Payment Watcher", "Payment Watcher Rokein"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = bi(
                                    language,
                                    "Stops reading all wallet notifications and SMS immediately.",
                                    "Foran tamaam wallet notifications aur SMS parhna band karta hai."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.isPaused,
                            onCheckedChange = onTogglePause,
                            modifier = Modifier.testTag("privacy_pause_switch")
                        )
                    }
                }

                // 1. Notification Access Permission Card
                PermissionExplanationCard(
                    icon = Icons.Filled.NotificationsActive,
                    title = bi(language, "1. Wallet Notification Access", "1. Wallet Notification Ijazat"),
                    granted = listenerEnabled,
                    whyAndWhatRead = bi(
                        language,
                        "Why: Detects real payment alerts straight from EasyPaisa, JazzCash, SadaPay, NayaPay, and your chosen bank apps (strongest signal).\nWhat is read: ONLY notifications from your allowlisted wallet and bank apps. WhatsApp notifications and every other app's notifications are completely ignored.",
                        "Kyun: EasyPaisa, JazzCash, SadaPay, NayaPay aur aap ki chuni bank apps ke asli alerts foran pakadne ke liye.\nKya parha jata hai: SIRF allowlist ki hui wallet aur bank apps. WhatsApp ya kisi aur app ki notification kabhi nahi parhi jati."
                    ),
                    actionLabel = if (listenerEnabled) {
                        bi(language, "Notification Access ON (Manage)", "Access ON Hai (Check Karein)")
                    } else {
                        bi(language, "Enable Notification Access", "Notification Access On Karein")
                    },
                    onActionClick = {
                        val action = PermissionHelper.evaluateNextDeniedAction(
                            type = PermissionType.NOTIFICATION_LISTENER,
                            snapshot = PermissionSnapshot(
                                notificationListenerEnabled = listenerEnabled,
                                smsGranted = smsGranted,
                                postNotificationsGranted = notifPostGranted,
                                batteryOptimizationIgnored = batteryIgnored
                            ),
                            sdkInt = Build.VERSION.SDK_INT,
                            isSideloaded = isSideloaded,
                            isSamsungDevice = isSamsung,
                            denialCount = 0,
                            shouldShowRationale = false,
                            hasRequestedBefore = false
                        )
                        if (!listenerEnabled && action == DeniedAction.OPEN_RESTRICTED_SETTINGS_GUIDE) {
                            showRestrictedSettingsDialog = true
                        } else {
                            PaymentQrGenerator.openNotificationAccessSettings(context)
                        }
                    },
                    testTag = "grant_notification_listener_button",
                    language = language
                )

                // 2. SMS Permissions Card
                PermissionExplanationCard(
                    icon = Icons.Filled.Sms,
                    title = bi(language, "2. Official SMS Alerts (Receive & Read)", "2. Official SMS Alerts"),
                    granted = smsGranted,
                    whyAndWhatRead = bi(
                        language,
                        "Why: Backup payment detection when internet or app notifications fail, plus 48h catch-up scan.\nWhat is read: ONLY SMS from official shortcodes (3737, 8558, and banks you add). SMS from 03XX personal numbers is never accepted as evidence; fake payment texts trigger a scam warning.",
                        "Kyun: Agar internet ya app notification na aaye toh 3737 / 8558 ke SMS se payment dekhne ke liye.\nKya parha jata hai: SIRF official shortcodes (3737, 8558). Aam 03XX number ka SMS kabhi saboot nahi mana jata."
                    ),
                    actionLabel = when {
                        smsGranted -> bi(language, "SMS Permissions Granted", "SMS Ijazat Mojood Hai")
                        smsNeedsOpenSettings -> bi(language, "Open settings", "Settings Kholein")
                        else -> bi(language, "Grant SMS Permissions", "SMS Ijazat Dein")
                    },
                    onActionClick = {
                        if (smsGranted || smsNeedsOpenSettings) {
                            PaymentQrGenerator.openAppDetailsSettings(context)
                        } else {
                            pendingRationaleType = PermissionType.SMS
                        }
                    },
                    testTag = "grant_sms_permissions_button",
                    language = language
                )

                // 3. Post Notifications Card (Android 13+)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    PermissionExplanationCard(
                        icon = Icons.Filled.Notifications,
                        title = bi(language, "3. Show Match Notifications", "3. Match Notification Dikhana"),
                        granted = notifPostGranted,
                        whyAndWhatRead = bi(
                            language,
                            "Why: Alerts you on your phone when a payment matches a pending order so you can review and tap Confirm.",
                            "Kyun: Jab koi payment order se match ho toh aap ko phone par ittila dene ke liye."
                        ),
                        actionLabel = when {
                            notifPostGranted -> bi(language, "Match Alerts Enabled", "Alerts ON Hain")
                            postNotifNeedsOpenSettings -> bi(language, "Open settings", "Settings Kholein")
                            else -> bi(language, "Allow Match Alerts", "Alerts Ki Ijazat Dein")
                        },
                        onActionClick = {
                            if (notifPostGranted || postNotifNeedsOpenSettings) {
                                PaymentQrGenerator.openAppDetailsSettings(context)
                            } else {
                                pendingRationaleType = PermissionType.POST_NOTIFICATIONS
                            }
                        },
                        testTag = "grant_post_notifications_button",
                        language = language
                    )
                }

                // In-app Privacy Note (English + Roman Urdu)
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = SafeEmeraldContainer.copy(alpha = 0.65f)),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Filled.Lock, contentDescription = null, tint = SafeEmerald)
                            Text(
                                text = bi(language, "Local-First Privacy Promise", "Aap Ka Data Mehfooz Hai"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = SafeEmerald
                            )
                        }
                        Text(
                            text = "English: Raw SMS and notification text stays in your phone's temporary memory only while extracting the amount, sender, and TID, then it is discarded immediately. Raw message text is never logged, never uploaded to Firestore, and never put in crash reports.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = "Roman Urdu: Aap ke asli SMS aur notification ka poora text sirf rakam aur TID nikalne ke liye phone ki memory mein aata hai aur foran mita diya jata hai. Asli message kabhi cloud par save ya upload nahi hota.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                // Delete all payment evidence
                Button(
                    onClick = { showDeleteConfirm = true },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(containerColor = DangerCrimson),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag("delete_all_evidence_button")
                ) {
                    Icon(Icons.Filled.DeleteForever, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(bi(language, "Delete all payment evidence", "Tamam Payment Saboot Delete Karein"))
                }

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(bi(language, "Delete all payment evidence?", "Tamam saboot delete karein?")) },
            text = {
                Text(
                    bi(
                        language,
                        "This removes all saved payment_evidence records from your account and clears local scam warnings and collected samples. Your orders stay safe.",
                        "Is se tamam payment evidence aur local warnings delete ho jayein gi. Aap ke orders mehfooz rahein ge."
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteAllEvidence()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DangerCrimson)
                ) {
                    Text(bi(language, "Delete All", "Haan Delete Karein"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(bi(language, "Cancel", "Mansookh"))
                }
            }
        )
    }

    pendingRationaleType?.let { permType ->
        val isSms = permType == PermissionType.SMS
        AlertDialog(
            onDismissRequest = { pendingRationaleType = null },
            title = {
                Text(
                    if (isSms) {
                        bi(language, "Allow Official Wallet SMS?", "Official Wallet SMS Ki Ijazat Dein?")
                    } else {
                        bi(language, "Allow Payment Match Alerts?", "Payment Match Alerts Ki Ijazat Dein?")
                    }
                )
            },
            text = {
                Text(
                    if (isSms) {
                        bi(
                            language,
                            "Seller Shield only checks official EasyPaisa/JazzCash/bank shortcodes to confirm buyer payments.",
                            "Seller Shield sirf official EasyPaisa/JazzCash/bank shortcodes check karta hai."
                        )
                    } else {
                        bi(
                            language,
                            "Allows Seller Shield to notify you when a buyer payment matches an order.",
                            "Jab payment order se match ho toh phone par alert dikhane ke liye."
                        )
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingRationaleType = null
                        if (isSms) {
                            smsLauncher.launch(
                                arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
                            )
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            postNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                ) {
                    Text(bi(language, "Continue", "Aagay Barhein"))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRationaleType = null }) {
                    Text(bi(language, "Cancel", "Mansookh"))
                }
            }
        )
    }

    showOpenSettingsForType?.let { permType ->
        AlertDialog(
            onDismissRequest = { showOpenSettingsForType = null },
            title = {
                Text(
                    bi(
                        language,
                        "Permission needed in Settings",
                        "Settings Mein Ijazat Zaroori Hai"
                    )
                )
            },
            text = {
                Text(
                    if (permType == PermissionType.SMS) {
                        bi(
                            language,
                            "SMS access was denied. Open Settings > Permissions > SMS and tap Allow.",
                            "SMS ijazat band hai. Open settings dabayein aur Permissions > SMS mein Allow karein."
                        )
                    } else {
                        bi(
                            language,
                            "Notification alerts were denied. Open Settings > Notifications and turn them ON.",
                            "Notifications band hain. Open settings dabayein aur Notifications ON karein."
                        )
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showOpenSettingsForType = null
                        PaymentQrGenerator.openAppDetailsSettings(context)
                    },
                    modifier = Modifier.testTag("permission_open_settings_button")
                ) {
                    Text(bi(language, "Open settings", "Settings Kholein"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showOpenSettingsForType = null }) {
                    Text(bi(language, "Cancel", "Mansookh"))
                }
            }
        )
    }

    if (showRestrictedSettingsDialog) {
        val guide = remember(isSamsung) { PermissionHelper.buildRestrictedSettingsGuide(isSamsung) }
        AlertDialog(
            onDismissRequest = { showRestrictedSettingsDialog = false },
            title = { Text(bi(language, guide.titleEn, guide.titleUrdu)) },
            text = { Text(bi(language, guide.stepsEn, guide.stepsUrdu)) },
            confirmButton = {
                Button(
                    onClick = {
                        showRestrictedSettingsDialog = false
                        PaymentQrGenerator.openNotificationAccessSettings(context)
                    },
                    modifier = Modifier.testTag("restricted_open_notification_access_button")
                ) {
                    Text(bi(language, "Open Notification Access", "Notification Access Kholein"))
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            showRestrictedSettingsDialog = false
                            PaymentQrGenerator.openAppDetailsSettings(context)
                        },
                        modifier = Modifier.testTag("restricted_open_app_info_button")
                    ) {
                        Text(bi(language, "Open App Info", "App Info"))
                    }
                    TextButton(onClick = { showRestrictedSettingsDialog = false }) {
                        Text(bi(language, "Cancel", "Band"))
                    }
                }
            }
        )
    }
}

private tailrec fun Context.findPermissionActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findPermissionActivity()
    else -> null
}

@Composable
private fun PermissionExplanationCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    granted: Boolean,
    whyAndWhatRead: String,
    actionLabel: String,
    onActionClick: () -> Unit,
    testTag: String,
    language: AppLanguage
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(text = title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (granted) SafeEmeraldContainer else MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = if (granted) Icons.Filled.CheckCircle else Icons.Filled.Sms,
                            contentDescription = null,
                            tint = if (granted) SafeEmerald else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = if (granted) bi(language, "ON", "ON") else bi(language, "OFF", "OFF"),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (granted) SafeEmerald else MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Text(
                text = whyAndWhatRead,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(
                onClick = onActionClick,
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag(testTag)
            ) {
                Text(actionLabel)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SampleCollectorSettingsScreen(
    language: AppLanguage,
    settings: PaymentWatcherSettings,
    onToggleSampleCollector: (Boolean) -> Unit,
    onToggleAiFallback: (Boolean) -> Unit,
    onDeleteSample: (String) -> Unit,
    onClearSamples: () -> Unit,
    onExportSamplesTxt: () -> android.net.Uri?,
    onAddSmsSender: (String) -> Boolean,
    onRemoveSmsSender: (String) -> Unit,
    onResetSmsSenders: () -> Unit,
    onToggleBankApp: (pkg: String, label: String, enabled: Boolean) -> Unit,
    onSetOrderExpiryHours: (Int) -> Unit,
    onSetGraceMinutes: (Int) -> Unit,
    onShowMessage: (String) -> Unit,
    onOpenDevTools: (() -> Unit)? = null,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var newSenderText by remember { mutableStateOf("") }
    var showBankPicker by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("detector_settings_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Text(
                        text = bi(language, "Payment Detector & Samples", "Detector Settings Aur Samples"),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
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
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                if (BuildConfig.DEBUG && onOpenDevTools != null) {
                    Card(
                        shape = MaterialTheme.shapes.extraLarge,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.padding(14.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.BugReport,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Column {
                                    Text(
                                        text = bi(language, "Dev (WhatsApp Bridge & Logs)", "Dev (WhatsApp Bridge Aur Logs)"),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = bi(
                                            language,
                                            "Bridge setup, pairing, test reply, and live logs.",
                                            "Bridge setup, pairing, test reply aur live logs."
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = onOpenDevTools,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("settings_open_dev_tools_button")
                            ) {
                                Text(bi(language, "Open Dev", "Dev Kholein"))
                            }
                        }
                    }
                }

                // 1. Sample Collector Card ("Help improve payment detection", OFF by default)
                Card(
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(14.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = bi(language, "Help improve payment detection", "Payment Detection Behtar Banayein"),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = bi(
                                        language,
                                        "Off by default. When ON, saves redacted incoming wallet alerts locally so you can review and export them as a text file.",
                                        "Default mein band hai. ON karne par naam aur number chupa kar local samples save hote hain jo aap export kar sakte hain."
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = settings.sampleCollectorEnabled,
                                onCheckedChange = onToggleSampleCollector,
                                modifier = Modifier.testTag("sample_collector_switch")
                            )
                        }

                        if (settings.collectorSamples.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                Button(
                                    onClick = {
                                        val uri = onExportSamplesTxt()
                                        if (uri == null) {
                                            onShowMessage(bi(language, "Could not export samples.", "Export nahi ho saka."))
                                        } else {
                                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_STREAM, uri)
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            context.startActivity(
                                                Intent.createChooser(
                                                    shareIntent,
                                                    bi(language, "Export Redacted Samples (.txt)", "Samples Share Karein (.txt)")
                                                )
                                            )
                                        }
                                    },
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("export_samples_button")
                                ) {
                                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(bi(language, "Export .txt", "Export .txt"))
                                }

                                OutlinedButton(
                                    onClick = onClearSamples,
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(bi(language, "Clear All", "Sab Hatayein"))
                                }
                            }

                            settings.collectorSamples.forEach { sample ->
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.padding(10.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${sample.source.name} | ${sample.provider} (${sample.packageOrSender})",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            Text(
                                                text = sample.redactedText,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                            Text(
                                                text = formatShortDate(Timestamp(Date(sample.capturedAtMs))),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(onClick = { onDeleteSample(sample.id) }) {
                                            Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete sample")
                                        }
                                    }
                                }
                            }
                        } else {
                            Text(
                                text = bi(
                                    language,
                                    "No redacted samples stored locally yet.",
                                    "Abhi koi redacted sample save nahi hai."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // 2. Allowlisted Wallet & Bank Apps
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = bi(language, "Watched Wallet & Bank Apps", "Allowlisted Wallet Aur Bank Apps"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = bi(
                                language,
                                "Core Pakistani wallets (Play Store verified packages) + bank apps you add. Other apps are ignored.",
                                "Bunyadi wallet apps + jo bank apps aap chunein. Baqi sab apps ignore hoti hain."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        PaymentParserRegistry.CORE_PROVIDERS.forEach { spec ->
                            Text(
                                text = "* ${spec.displayName} (${spec.packageName}) [Generic v${spec.parserVersion}]",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        settings.customBankPackages.forEach { (pkg, label) ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "* $label ($pkg)",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                IconButton(onClick = { onToggleBankApp(pkg, label, false) }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Remove bank app", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                        OutlinedButton(
                            onClick = { showBankPicker = true },
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(bi(language, "Pick Bank App From Phone", "Phone Se Bank App Chunein"))
                        }
                    }
                }

                // 3. Official SMS Sender Allowlist (3737, 8558 + editable custom)
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(14.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = bi(language, "Allowlisted SMS Sender IDs", "Official SMS Sender IDs"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            TextButton(onClick = onResetSmsSenders) {
                                Text(bi(language, "Reset", "Reset"))
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            settings.allowlistedSmsSenders.forEach { sender ->
                                FilterChip(
                                    selected = true,
                                    onClick = { onRemoveSmsSender(sender) },
                                    label = { Text(sender) },
                                    trailingIcon = {
                                        Icon(Icons.Filled.Close, contentDescription = "Remove $sender", modifier = Modifier.size(14.dp))
                                    }
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = newSenderText,
                                onValueChange = { newSenderText = it.take(24) },
                                label = { Text(bi(language, "Add bank sender ID (e.g. MEEZAN)", "Bank SMS naam (maslan MEEZAN)")) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = {
                                    if (onAddSmsSender(newSenderText)) newSenderText = ""
                                },
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.heightIn(min = 52.dp)
                            ) {
                                Text(bi(language, "Add", "Add"))
                            }
                        }
                    }
                }

                // 4. Order Expiry & Grace Window Config
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = bi(language, "Order Expiry & Late Grace Window", "Order Waqt Aur Grace Period"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = bi(language, "Order expiry duration:", "Order khatam hone ka waqt:"),
                            style = MaterialTheme.typography.labelMedium
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(12, 24, 48, 72).forEach { hrs ->
                                FilterChip(
                                    selected = settings.orderExpiryHours == hrs,
                                    onClick = { onSetOrderExpiryHours(hrs) },
                                    label = { Text("${hrs}h") }
                                )
                            }
                        }
                        Text(
                            text = bi(language, "Late payment grace period:", "Late payment grace waqt:"),
                            style = MaterialTheme.typography.labelMedium
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(30 to "30m", 60 to "1h", 120 to "2h", 240 to "4h").forEach { (mins, lbl) ->
                                FilterChip(
                                    selected = settings.gracePeriodMinutes == mins,
                                    onClick = { onSetGraceMinutes(mins) },
                                    label = { Text(lbl) }
                                )
                            }
                        }
                    }
                }

                // 5. Optional AI Fallback for Unknown Formats (OFF by default, redacted before send)
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = bi(language, "Optional AI fallback for unknown formats", "Unknown formats ke liye optional AI madad"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = bi(
                                    language,
                                    "Off by default. If on, only redacted text (no names/phones/TIDs) is checked when local rules fail, and it never auto-matches.",
                                    "Default mein band hai. Sirf naam aur number chupa kar unknown format parha jata hai, aur khud match kabhi nahi hota."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.aiFallbackEnabled,
                            onCheckedChange = onToggleAiFallback,
                            modifier = Modifier.testTag("ai_fallback_switch")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    if (showBankPicker) {
        BankAppPickerDialog(
            installedApps = remember { PaymentWatcherPrefs.getInstalledLaunchableApps(context) },
            selectedPackages = settings.customBankPackages.keys,
            language = language,
            onToggleApp = onToggleBankApp,
            onDismiss = { showBankPicker = false }
        )
    }
}

@Composable
private fun BankAppPickerDialog(
    installedApps: List<InstalledAppOption>,
    selectedPackages: Set<String>,
    language: AppLanguage,
    onToggleApp: (pkg: String, label: String, enabled: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(bi(language, "Pick Bank Apps to Watch", "Apni Bank App Chunein")) },
        text = {
            if (installedApps.isEmpty()) {
                Text(bi(language, "No additional launchable apps found.", "Koi aur app nahi mili."))
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.heightIn(max = 360.dp)
                ) {
                    items(installedApps, key = { it.packageName }) { app ->
                        val checked = app.packageName in selectedPackages
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleApp(app.packageName, app.label, !checked) }
                                .padding(vertical = 6.dp)
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked -> onToggleApp(app.packageName, app.label, isChecked) }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = app.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = app.packageName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(bi(language, "Done", "Mukammal"))
            }
        }
    )
}
