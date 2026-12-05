package com.example

import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialInterruptedException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.NoCredentialException
import com.example.data.AppLanguage
import com.example.firebase.DEFAULT_CLOCK_SKEW_THRESHOLD_MS
import com.example.firebase.evaluateClockSkew
import com.example.firebase.formatGoogleSignInError
import com.example.firebase.isConfigCancellationError
import com.example.firebase.shouldFallbackToLegacyGoogleSignIn
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleAuthHelperTest {

    @Test
    fun `isConfigCancellationError distinguishes real user cancel from developer config mismatch`() {
        assertFalse(isConfigCancellationError(null))
        assertFalse(isConfigCancellationError("activity is cancelled by the user."))
        assertFalse(isConfigCancellationError("16: Activity is cancelled by the user."))
        assertFalse(isConfigCancellationError("User cancelled sign-in error dialog"))
        assertTrue(isConfigCancellationError("16: Caller has been temporarily blocked"))
        assertTrue(isConfigCancellationError("[28444] Developer console is not set up correctly."))
        assertTrue(isConfigCancellationError("SHA-1 fingerprint mismatch"))
        assertTrue(isConfigCancellationError("10: Developer error"))
    }

    @Test
    fun `formatGoogleSignInError provides actionable messages with real exception details and no App Check mapping`() {
        val noCred = formatGoogleSignInError(NoCredentialException("none"))
        assertTrue(noCred.contains("NoCredentialException"))
        assertTrue(noCred.contains("none"))
        assertTrue(noCred.contains("SHA-1/SHA-256"))

        val cfgErr = formatGoogleSignInError(GetCredentialProviderConfigurationException("missing provider"))
        assertTrue(cfgErr.contains("GetCredentialProviderConfigurationException"))
        assertTrue(cfgErr.contains("missing provider"))

        val netErr = formatGoogleSignInError(RuntimeException("A network error has occurred"))
        assertTrue(netErr.contains("RuntimeException"))
        assertTrue(netErr.contains("A network error has occurred"))

        val interrupted = formatGoogleSignInError(GetCredentialInterruptedException("interrupted"))
        assertTrue(interrupted.contains("GetCredentialInterruptedException"))
        assertTrue(interrupted.contains("interrupted"))

        val appCheckLike = formatGoogleSignInError(RuntimeException("App Check attestation failed"))
        assertFalse(appCheckLike.contains("debug token is not registered", ignoreCase = true))
        assertTrue(appCheckLike.contains("RuntimeException: App Check attestation failed"))
    }

    @Test
    fun `shouldFallbackToLegacyGoogleSignIn triggers on Samsung Pass and Credential Manager failures`() {
        assertTrue(shouldFallbackToLegacyGoogleSignIn(NoCredentialException("none"), samsungPassActive = false))
        assertTrue(shouldFallbackToLegacyGoogleSignIn(GetCredentialCancellationException("cancel"), samsungPassActive = false))
        assertTrue(shouldFallbackToLegacyGoogleSignIn(GetCredentialProviderConfigurationException("cfg"), samsungPassActive = false))
        assertTrue(shouldFallbackToLegacyGoogleSignIn(GetCredentialInterruptedException("int"), samsungPassActive = true))
        assertFalse(shouldFallbackToLegacyGoogleSignIn(GetCredentialInterruptedException("int"), samsungPassActive = false))
        assertFalse(shouldFallbackToLegacyGoogleSignIn(RuntimeException("network"), samsungPassActive = true))
    }

    @Test
    fun `evaluateClockSkew flags delta greater than 5 minutes`() {
        val base = 1_700_000_000_000L
        assertFalse(evaluateClockSkew(base, base + 60_000L).skewed)
        assertFalse(evaluateClockSkew(base, base + DEFAULT_CLOCK_SKEW_THRESHOLD_MS).skewed)
        assertTrue(evaluateClockSkew(base, base + DEFAULT_CLOCK_SKEW_THRESHOLD_MS + 1_000L).skewed)
        assertTrue(evaluateClockSkew(base, base - DEFAULT_CLOCK_SKEW_THRESHOLD_MS - 1_000L).skewed)
    }

    @Test
    fun `formatGoogleSignInError provides Roman Urdu messages with real exception class and message`() {
        val enErr = formatGoogleSignInError(RuntimeException("28444 fingerprint mismatch"), AppLanguage.ENGLISH)
        val urErr = formatGoogleSignInError(RuntimeException("28444 fingerprint mismatch"), AppLanguage.ROMAN_URDU)
        assertTrue(enErr.contains("SHA-1"))
        assertTrue(urErr.contains("SHA-1"))
        assertTrue(enErr.contains("RuntimeException: 28444 fingerprint mismatch"))
        assertTrue(urErr.contains("RuntimeException: 28444 fingerprint mismatch"))
    }
}
