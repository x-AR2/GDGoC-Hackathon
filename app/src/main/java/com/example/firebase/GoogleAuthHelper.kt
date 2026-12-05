package com.example.firebase

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialInterruptedException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.example.data.AppLanguage
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.auth.api.signin.GoogleSignInStatusCodes
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

private const val AUTH_TAG = "SakhiAuth"
internal const val DEFAULT_CLOCK_SKEW_THRESHOLD_MS = 5 * 60 * 1000L

sealed interface PlayServicesStatus {
    data object Available : PlayServicesStatus
    data class Resolvable(
        val statusCode: Int,
        val isUserResolvable: Boolean,
        val playStoreIntent: Intent?
    ) : PlayServicesStatus
    data class Unavailable(val statusCode: Int) : PlayServicesStatus
}

data class ClockSkewCheckResult(
    val skewed: Boolean,
    val deltaMs: Long,
    val serverEpochMs: Long?
)

fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { auth ->
        trySend(auth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}

fun checkPlayServicesAvailability(context: Context): PlayServicesStatus {
    val availability = GoogleApiAvailability.getInstance()
    val code = availability.isGooglePlayServicesAvailable(context)
    if (code == ConnectionResult.SUCCESS) {
        return PlayServicesStatus.Available
    }
    Log.w(AUTH_TAG, "Google Play Services unavailable or outdated: statusCode=$code")
    val resolvable = availability.isUserResolvableError(code)
    return if (resolvable) {
        val storeIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.gms")
        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        PlayServicesStatus.Resolvable(
            statusCode = code,
            isUserResolvable = true,
            playStoreIntent = storeIntent
        )
    } else {
        PlayServicesStatus.Unavailable(statusCode = code)
    }
}

internal fun evaluateClockSkew(
    deviceMs: Long,
    serverMs: Long,
    thresholdMs: Long = DEFAULT_CLOCK_SKEW_THRESHOLD_MS
): ClockSkewCheckResult {
    val delta = abs(deviceMs - serverMs)
    return ClockSkewCheckResult(
        skewed = delta > thresholdMs,
        deltaMs = delta,
        serverEpochMs = serverMs
    )
}

internal suspend fun checkNetworkClockSkew(): ClockSkewCheckResult = withContext(Dispatchers.IO) {
    val fallback = ClockSkewCheckResult(skewed = false, deltaMs = 0L, serverEpochMs = null)
    runCatching {
        val conn = (URL("https://www.googleapis.com/generate_204").openConnection() as HttpURLConnection).apply {
            requestMethod = "HEAD"
            connectTimeout = 3000
            readTimeout = 3000
            instanceFollowRedirects = false
        }
        try {
            conn.connect()
            val dateHeader = conn.getHeaderField("Date") ?: return@runCatching fallback
            val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("GMT")
            }
            val serverEpoch = fmt.parse(dateHeader)?.time ?: return@runCatching fallback
            val res = evaluateClockSkew(System.currentTimeMillis(), serverEpoch)
            if (res.skewed) {
                Log.w(AUTH_TAG, "Device clock skew detected: deltaMs=${res.deltaMs}, serverEpoch=$serverEpoch")
            }
            res
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(fallback)
}

internal fun isSamsungPassActive(context: Context): Boolean {
    return runCatching {
        val cr = context.contentResolver
        val credSvc = Settings.Secure.getString(cr, "credential_service").orEmpty().lowercase()
        val autofillSvc = Settings.Secure.getString(cr, "autofill_service").orEmpty().lowercase()
        credSvc.contains("samsung") || autofillSvc.contains("samsung") ||
            credSvc.contains("spass") || autofillSvc.contains("spass")
    }.getOrDefault(false)
}

internal fun shouldFallbackToLegacyGoogleSignIn(
    error: Throwable,
    samsungPassActive: Boolean = false
): Boolean {
    if (samsungPassActive && error is GetCredentialException) return true
    return error is NoCredentialException ||
        error is GetCredentialCancellationException ||
        error is GetCredentialProviderConfigurationException ||
        error is GetCredentialUnsupportedException
}

fun buildLegacyGoogleSignInIntent(context: Context): Intent? {
    val clientId = getDefaultWebClientId(context) ?: return null
    val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
        .requestIdToken(clientId)
        .requestEmail()
        .build()
    return GoogleSignIn.getClient(context, gso).signInIntent
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope
): Job? {
    if (!ensureFirebaseInitialized(context) || FirebaseApp.getApps(context).isEmpty()) {
        onUnauthenticated()
        return null
    }
    if (Firebase.auth.currentUser != null) {
        onAuthSuccess()
        return null
    }
    val activity = context.findActivity()
    if (activity == null) {
        onUnauthenticated()
        return null
    }
    val clientId = getDefaultWebClientId(context) ?: run {
        onUnauthenticated()
        return null
    }

    return scope.launch {
        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(true)
            .setServerClientId(clientId)
            .setAutoSelectEnabled(true)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        try {
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(
                    GoogleAuthProvider.getCredential(token, null)
                ).await()
                onAuthSuccess()
            } else {
                onUnauthenticated()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(AUTH_TAG, "Silent auto sign-in skipped (${e::class.java.simpleName}: ${e.message})")
            onUnauthenticated()
        }
    }
}

fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    language: AppLanguage = AppLanguage.ENGLISH,
    onAuthCancelled: () -> Unit = {},
    onLaunchLegacySignIn: ((Intent) -> Unit)? = null,
    onPlayServicesIssue: ((PlayServicesStatus) -> Unit)? = null,
    previousAutoSignInJob: Job? = null
): Job? {
    if (!ensureFirebaseInitialized(context) || FirebaseApp.getApps(context).isEmpty()) {
        Log.e(AUTH_TAG, "FirebaseApp not initialized on Google Sign-In tap.")
        onAuthError(
            biMsg(
                language,
                "App Firebase configuration is missing in this build.",
                "Is app build mein Firebase configuration mojood nahi hai."
            )
        )
        return null
    }

    val playStatus = checkPlayServicesAvailability(context)
    if (playStatus !is PlayServicesStatus.Available) {
        onPlayServicesIssue?.invoke(playStatus)
        val msg = when (playStatus) {
            is PlayServicesStatus.Resolvable -> biMsg(
                language,
                "Google Play Services needs to be updated or enabled on this phone before signing in.",
                "Sign in karne ke liye is phone par Google Play Services update ya enable karein."
            )
            is PlayServicesStatus.Unavailable -> biMsg(
                language,
                "Google Play Services is not supported or is disabled on this phone.",
                "Is phone par Google Play Services mojood ya chaloo nahi hai."
            )
            PlayServicesStatus.Available -> ""
        }
        onAuthError(msg)
        return null
    }

    val clientId = getDefaultWebClientId(context) ?: run {
        Log.e(AUTH_TAG, "default_web_client_id missing or blank.")
        onAuthError(
            biMsg(
                language,
                "Google Sign-In is not configured for this build yet.",
                "Is build ke liye Google Sign-In abhi configure nahi hai."
            )
        )
        return null
    }

    val activity = context.findActivity()
    if (activity == null) {
        onAuthError(
            biMsg(
                language,
                "Unable to open Google Sign-In right now.",
                "Abhi Google Sign-In kholna mumkin nahi hai."
            )
        )
        return null
    }

    val samsungPassActive = isSamsungPassActive(context)
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val primaryRequest = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()

    return scope.launch {
        try {
            previousAutoSignInJob?.let { prev ->
                prev.cancelAndJoin()
                if (Firebase.auth.currentUser != null) {
                    onAuthSuccess()
                    return@launch
                }
            }

            if (samsungPassActive && onLaunchLegacySignIn != null) {
                Log.i(AUTH_TAG, "Samsung Pass / OEM credential provider detected; starting classic Google Sign-In flow directly.")
                val legacyIntent = buildLegacyGoogleSignInIntent(activity)
                if (legacyIntent != null) {
                    onLaunchLegacySignIn(legacyIntent)
                    return@launch
                }
            }

            val cred = try {
                executeWithTransientRetry {
                    try {
                        credentialManager.getCredential(activity, primaryRequest).credential
                    } catch (primaryError: GetCredentialException) {
                        Log.w(
                            AUTH_TAG,
                            "Primary Credential Manager failed (${primaryError::class.java.simpleName}: ${primaryError.message}). Trying all-accounts Google ID option.",
                            primaryError
                        )
                        if (primaryError is GetCredentialCancellationException && !isConfigCancellationError(primaryError.message)) {
                            throw primaryError
                        }
                        requestAllAccountsGoogleIdCredential(activity, credentialManager, clientId, primaryError)
                    }
                }
            } catch (credError: GetCredentialException) {
                if (shouldFallbackToLegacyGoogleSignIn(credError, samsungPassActive) && onLaunchLegacySignIn != null) {
                    val legacyIntent = buildLegacyGoogleSignInIntent(activity)
                    if (legacyIntent != null) {
                        Log.w(
                            AUTH_TAG,
                            "Credential Manager fallback triggered (${credError::class.java.simpleName}: ${credError.message}); launching classic Google Sign-In intent."
                        )
                        onLaunchLegacySignIn(legacyIntent)
                        return@launch
                    }
                }
                throw credError
            }

            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                signInFirebaseWithGoogleIdToken(token, language)
                onAuthSuccess()
            } else {
                Log.e(AUTH_TAG, "Unexpected credential type returned: ${cred.type}")
                onAuthError(
                    biMsg(
                        language,
                        "Unexpected credential type returned by Google Sign-In.",
                        "Google Sign-In se ghalat qisam ka jawab mila. Dobara koshish karein."
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            if (isConfigCancellationError(e.message)) {
                Log.e(AUTH_TAG, "Google Sign-In config cancellation [${e::class.java.simpleName}]: ${e.message}", e)
                onAuthError(formatGoogleSignInError(e, language))
            } else {
                Log.w(AUTH_TAG, "Google Sign-In cancelled by user (${e.message})", e)
                onAuthCancelled()
            }
        } catch (e: GoogleIdTokenParsingException) {
            Log.e(AUTH_TAG, "Invalid Google ID token parsed [${e::class.java.simpleName}]: ${e.message}", e)
            onAuthError(formatGoogleSignInError(e, language))
        } catch (e: Exception) {
            val statusSuffix = if (e is ApiException) " statusCode=${e.statusCode}" else ""
            Log.e(AUTH_TAG, "Google Sign-In failed [${e::class.java.simpleName}$statusSuffix]: ${e.message}", e)
            val skew = checkNetworkClockSkew()
            if (skew.skewed) {
                val clockMsg = biMsg(
                    language,
                    "Your phone date/time is out of sync. Turn on automatic date and time in Settings, then try again.",
                    "Aap ke phone ka waqt ya tareekh ghalat hai. Settings mein Automatic date & time ON karke dobara try karein."
                )
                onAuthError("$clockMsg\n${formatRealExceptionDetail(e)}")
            } else {
                onAuthError(formatGoogleSignInError(e, language))
            }
        }
    }
}

fun handleLegacyGoogleSignInResult(
    data: Intent?,
    language: AppLanguage,
    scope: CoroutineScope,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    onAuthCancelled: () -> Unit
): Job {
    return scope.launch {
        try {
            val account = GoogleSignIn.getSignedInAccountFromIntent(data).await()
            val token = account?.idToken
            if (token.isNullOrBlank()) {
                Log.e(AUTH_TAG, "Classic Google Sign-In succeeded without idToken.")
                onAuthError(
                    biMsg(
                        language,
                        "Google Sign-In could not get a sign-in token for this build.",
                        "Google Sign-In se token haasil nahi ho saka."
                    )
                )
                return@launch
            }
            signInFirebaseWithGoogleIdToken(token, language)
            onAuthSuccess()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            Log.e(AUTH_TAG, "Classic Google Sign-In ApiException statusCode=${e.statusCode}: ${e.message}", e)
            if (e.statusCode == GoogleSignInStatusCodes.SIGN_IN_CANCELLED || e.statusCode == CommonStatusCodes.CANCELED) {
                onAuthCancelled()
            } else {
                val skew = checkNetworkClockSkew()
                if (skew.skewed) {
                    val clockMsg = biMsg(
                        language,
                        "Your phone date/time is out of sync. Enable Automatic date & time in Settings and retry.",
                        "Phone ka waqt ghalat hai. Settings mein Automatic date & time ON karke dobara koshish karein."
                    )
                    onAuthError("$clockMsg\n${formatRealExceptionDetail(e)}")
                } else {
                    onAuthError(formatGoogleSignInError(e, language))
                }
            }
        } catch (e: Exception) {
            Log.e(AUTH_TAG, "Classic Google Sign-In Firebase exchange failed [${e::class.java.simpleName}]: ${e.message}", e)
            onAuthError(formatGoogleSignInError(e, language))
        }
    }
}

private suspend fun signInFirebaseWithGoogleIdToken(idToken: String, language: AppLanguage) {
    val cred = GoogleAuthProvider.getCredential(idToken, null)
    var lastErr: Exception? = null
    val backoffs = listOf(0L, 400L, 900L)
    for (waitMs in backoffs) {
        if (waitMs > 0L) delay(waitMs)
        try {
            Firebase.auth.signInWithCredential(cred).await()
            return
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseNetworkException) {
            Log.w(AUTH_TAG, "Firebase auth network error, retrying: ${e.message}")
            lastErr = e
        } catch (e: FirebaseAuthException) {
            Log.e(AUTH_TAG, "FirebaseAuthException code=${e.errorCode}: ${e.message}", e)
            throw e
        } catch (e: Exception) {
            Log.e(AUTH_TAG, "Firebase signInWithCredential failed (${e::class.java.simpleName}): ${e.message}", e)
            throw e
        }
    }
    throw lastErr ?: IllegalStateException(
        biMsg(language, "Network error while signing in.", "Sign in ke dauran internet ka masla aaya.")
    )
}

private suspend fun <T> executeWithTransientRetry(block: suspend () -> T): T {
    return try {
        block()
    } catch (interrupted: GetCredentialInterruptedException) {
        Log.w(AUTH_TAG, "Transient GetCredentialInterruptedException (${interrupted.message}); retrying once.", interrupted)
        delay(350L)
        block()
    }
}

private suspend fun requestAllAccountsGoogleIdCredential(
    activity: Activity,
    credentialManager: CredentialManager,
    clientId: String,
    primaryError: GetCredentialException
): androidx.credentials.Credential {
    val fallbackOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(false)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(false)
        .build()
    val fallbackRequest = GetCredentialRequest.Builder()
        .addCredentialOption(fallbackOption)
        .build()
    return try {
        credentialManager.getCredential(activity, fallbackRequest).credential
    } catch (fallbackCancel: GetCredentialCancellationException) {
        if (!isConfigCancellationError(fallbackCancel.message) && isConfigCancellationError(primaryError.message)) {
            throw primaryError
        }
        throw fallbackCancel
    } catch (fallbackError: GetCredentialException) {
        Log.w(
            AUTH_TAG,
            "All-accounts Google ID fallback failed (${fallbackError::class.java.simpleName}: ${fallbackError.message}).",
            fallbackError
        )
        if (fallbackError is NoCredentialException && primaryError !is NoCredentialException) {
            throw primaryError
        }
        throw fallbackError
    }
}

fun signOut(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    context: Context? = null,
    onSignOutComplete: () -> Unit = {}
) {
    scope.launch {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w(AUTH_TAG, "Failed to clear credential state: ${e.message}")
            }
            if (context != null) {
                runCatching {
                    val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN).build()
                    GoogleSignIn.getClient(context, gso).signOut().await()
                }.onFailure { err ->
                    Log.w(AUTH_TAG, "Legacy GoogleSignIn signOut warning: ${err.message}")
                }
            }
            Firebase.auth.signOut()
            onSignOutComplete()
        }
    }
}

internal fun isConfigCancellationError(message: String?): Boolean {
    val lower = message.orEmpty().lowercase()
    if (
        lower.contains("cancelled by the user") ||
        lower.contains("canceled by the user") ||
        lower.contains("user cancelled") ||
        lower.contains("user canceled")
    ) {
        return false
    }
    return lower.contains("28444") ||
        lower.contains("developer console") ||
        lower.contains("developer_error") ||
        lower.contains("fingerprint") ||
        lower.contains("sha-1") ||
        lower.contains("sha1") ||
        lower.contains("not configured") ||
        lower.contains("caller has been temporarily blocked") ||
        lower.contains("cannot find a matching credential") ||
        lower.contains("reauth") ||
        lower.contains("10:")
}

internal fun formatRealExceptionDetail(error: Throwable): String {
    val className = error::class.java.simpleName.ifBlank { "Exception" }
    val rawMessage = error.message?.trim().orEmpty().ifBlank {
        error.cause?.message?.trim().orEmpty().ifBlank { "No message" }
    }
    return when (error) {
        is ApiException -> "$className (statusCode=${error.statusCode}): $rawMessage"
        is FirebaseAuthException -> "$className (errorCode=${error.errorCode}): $rawMessage"
        else -> "$className: $rawMessage"
    }
}

internal fun formatGoogleSignInError(
    error: Throwable,
    language: AppLanguage = AppLanguage.ENGLISH
): String {
    val msg = error.message.orEmpty().trim()
    val lower = msg.lowercase()
    val detail = formatRealExceptionDetail(error)

    val summary = when {
        error is ApiException -> when (error.statusCode) {
            CommonStatusCodes.NETWORK_ERROR, CommonStatusCodes.TIMEOUT -> biMsg(
                language,
                "Network error while signing in with Google. Check your internet connection and try again.",
                "Google se sign in karte waqt internet ka masla aaya. Internet check karke dobara koshish karein."
            )
            CommonStatusCodes.DEVELOPER_ERROR -> biMsg(
                language,
                "Google Sign-In configuration mismatch. Add this build's SHA-1 and SHA-256 fingerprints in Firebase Console.",
                "Google Sign-In setting match nahi ho rahi. Is build ki SHA-1 aur SHA-256 Firebase Console mein add karein."
            )
            ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED,
            ConnectionResult.SERVICE_DISABLED,
            ConnectionResult.SERVICE_INVALID -> biMsg(
                language,
                "Google Play Services needs an update on this device before signing in.",
                "Sign in se pehle is phone par Google Play Services update karein."
            )
            GoogleSignInStatusCodes.SIGN_IN_CURRENTLY_IN_PROGRESS -> biMsg(
                language,
                "Sign-in is already in progress. Wait a moment and try again.",
                "Sign in pehle se chal raha hai. Thori der baad dobara dabayein."
            )
            else -> biMsg(
                language,
                "Google Sign-In could not finish on this phone. Check your Google account and internet, then retry.",
                "Is phone par Google Sign-In mukammal nahi ho saka. Apna Google account aur internet check karke dobara koshish karein."
            )
        }

        error is FirebaseAuthException -> when (error.errorCode) {
            "ERROR_NETWORK_REQUEST_FAILED" -> biMsg(
                language,
                "Network error while signing in with Google. Check your internet connection and try again.",
                "Sign in karte waqt internet ka masla aaya. Internet check karke dobara try karein."
            )
            "ERROR_OPERATION_NOT_ALLOWED" -> biMsg(
                language,
                "Google Sign-In is disabled in Firebase Authentication. Enable Google as a sign-in provider in Firebase Console.",
                "Firebase mein Google Sign-In band hai. Firebase Console mein Google provider ON karein."
            )
            "ERROR_USER_DISABLED" -> biMsg(
                language,
                "This Google account has been disabled for Seller Shield.",
                "Yeh Google account Seller Shield ke liye band kar diya gaya hai."
            )
            "ERROR_TOO_MANY_REQUESTS" -> biMsg(
                language,
                "Too many sign-in attempts. Wait a minute and try again.",
                "Bohat zyada koshishein ho gayi hain. Ek minute baad dobara try karein."
            )
            "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL" -> biMsg(
                language,
                "An account already exists with this email using a different sign-in method.",
                "Is email par pehle se ek aur tareeqe se account mojood hai."
            )
            "ERROR_INVALID_CREDENTIAL", "ERROR_APP_NOT_AUTHORIZED" -> biMsg(
                language,
                "Google Sign-In credentials were rejected. Check Firebase SHA-1 and SHA-256 fingerprints and device time.",
                "Sign in tasdeeq nahi ho saki. Phone ka waqt aur Firebase SHA-1 / SHA-256 settings check karein."
            )
            else -> biMsg(
                language,
                "Sign in could not be completed right now. Please try again.",
                "Abhi sign in mukammal nahi ho saka. Dobara koshish karein."
            )
        }

        error is GoogleIdTokenParsingException -> biMsg(
            language,
            "Google returned an invalid sign-in token. Please try again.",
            "Google se token sahi nahi mila. Dobara koshish karein."
        )

        error is FirebaseNetworkException || lower.contains("network") -> biMsg(
            language,
            "Network error while signing in with Google. Check your internet connection and try again.",
            "Google se sign in karte waqt internet ka masla aaya. Internet check karke dobara koshish karein."
        )

        error is GetCredentialInterruptedException -> biMsg(
            language,
            "Google Sign-In was interrupted before completing. Please tap Continue with Google again.",
            "Google Sign-In beech mein ruk gaya. Dobara Continue with Google dabayein."
        )

        error is GetCredentialProviderConfigurationException ||
            error is GetCredentialUnsupportedException -> biMsg(
            language,
            "Google Play Services Credential Manager is unavailable or needs an update on this device.",
            "Is phone par Google Credential Manager mojood nahi ya update chahiye."
        )

        lower.contains("28444") ||
            lower.contains("developer console") ||
            lower.contains("developer_error") ||
            lower.contains("10:") ||
            lower.contains("fingerprint") ||
            lower.contains("signature") ||
            lower.contains("unregistered") -> biMsg(
            language,
            "Google Sign-In configuration mismatch. Add this build's SHA-1 and SHA-256 fingerprints in Firebase Console under Project Settings.",
            "Google Sign-In configuration match nahi ho rahi. Firebase Console mein is build ki SHA-1 aur SHA-256 add karein."
        )

        error is NoCredentialException -> biMsg(
            language,
            "No Google account is available on this device, or this build's SHA-1/SHA-256 fingerprint is missing in Firebase Console.",
            "Is phone par Google account nahi mila ya Firebase Console mein SHA-1/SHA-256 missing hai."
        )

        error is FirebaseAuthUserCollisionException -> biMsg(
            language,
            "An account already exists with this email using a different sign-in method.",
            "Is email par pehle se ek aur tareeqe se account mojood hai."
        )

        else -> biMsg(
            language,
            "Sign in failed. Please check your internet and Google account, then try again.",
            "Sign in nahi ho saka. Internet aur Google account check karke dobara try karein."
        )
    }
    return "$summary\n$detail"
}

private fun biMsg(language: AppLanguage, en: String, urdu: String): String =
    if (language == AppLanguage.ROMAN_URDU) urdu else en

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

internal fun getDefaultWebClientId(context: Context): String? =
    runCatching { context.getString(R.string.default_web_client_id).trim() }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?: runCatching {
            val resId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
            if (resId != 0) context.getString(resId).trim() else ""
        }.getOrNull()?.takeIf { it.isNotBlank() }
