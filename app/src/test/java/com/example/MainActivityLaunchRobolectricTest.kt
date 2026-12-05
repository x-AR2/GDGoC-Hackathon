package com.example

import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.firebase.ensureFirebaseInitialized
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MainActivityLaunchRobolectricTest {

    private val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain
        .outerRule(object : ExternalResource() {
            override fun before() {
                val context = ApplicationProvider.getApplicationContext<Context>()
                if (!ensureFirebaseInitialized(context) && FirebaseApp.getApps(context).isEmpty()) {
                    FirebaseApp.initializeApp(
                        context,
                        FirebaseOptions.Builder()
                            .setApplicationId("1:000000000000:android:0000000000000000")
                            .setApiKey("test-api-key")
                            .setProjectId("sakhisafe-robolectric-test")
                            .build()
                    )
                }
            }
        })
        .around(composeRule)

    @Test
    fun `main activity launches cleanly without crashing`() {
        composeRule.waitForIdle()
    }
}
