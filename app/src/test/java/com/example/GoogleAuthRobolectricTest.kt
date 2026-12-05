package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppLanguage
import com.example.firebase.formatGoogleSignInError
import com.example.firebase.getDefaultWebClientId
import com.google.android.gms.auth.api.signin.GoogleSignInStatusCodes
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.firebase.auth.FirebaseAuthException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GoogleAuthRobolectricTest {

    @Test
    fun `formatGoogleSignInError exposes ApiException class, statusCode, and message in EN and Roman Urdu`() {
        val devApiErr = ApiException(Status(CommonStatusCodes.DEVELOPER_ERROR, "Developer error"))
        val enApi = formatGoogleSignInError(devApiErr, AppLanguage.ENGLISH)
        val urApi = formatGoogleSignInError(devApiErr, AppLanguage.ROMAN_URDU)
        assertTrue(enApi.contains("ApiException"))
        assertTrue(enApi.contains("statusCode=10"))
        assertTrue(enApi.contains("Developer error"))
        assertTrue(urApi.contains("ApiException"))
        assertTrue(urApi.contains("statusCode=10"))

        val failedApiErr = ApiException(Status(GoogleSignInStatusCodes.SIGN_IN_FAILED, "Sign-in failed"))
        val enFailed = formatGoogleSignInError(failedApiErr, AppLanguage.ENGLISH)
        assertTrue(enFailed.contains("ApiException"))
        assertTrue(enFailed.contains("statusCode=12500"))

        val cancelledApiErr = ApiException(Status(GoogleSignInStatusCodes.SIGN_IN_CANCELLED, "Sign-in cancelled"))
        val enCancelled = formatGoogleSignInError(cancelledApiErr, AppLanguage.ENGLISH)
        assertTrue(enCancelled.contains("ApiException"))
        assertTrue(enCancelled.contains("statusCode=12501"))

        val authErr = FirebaseAuthException("ERROR_OPERATION_NOT_ALLOWED", "internal detail 28444")
        val enAuth = formatGoogleSignInError(authErr, AppLanguage.ENGLISH)
        val urAuth = formatGoogleSignInError(authErr, AppLanguage.ROMAN_URDU)
        assertTrue(enAuth.contains("FirebaseAuthException"))
        assertTrue(enAuth.contains("ERROR_OPERATION_NOT_ALLOWED"))
        assertTrue(enAuth.contains("internal detail 28444"))
        assertTrue(urAuth.contains("FirebaseAuthException"))
        assertTrue(urAuth.contains("internal detail 28444"))
    }

    @Test
    fun `getDefaultWebClientId resolves client_type 3 Web Client ID from google-services`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(
            "907959724013-jd800ssk62ai90uftqgq6f7s5aqe5uvt.apps.googleusercontent.com",
            getDefaultWebClientId(context)
        )
    }
}
