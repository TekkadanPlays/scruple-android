package com.scruple.wallet.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.scruple.wallet.ScrupleApp
import com.scruple.wallet.ui.theme.ScrupleTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class AppShellScreenshotTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun navigationAndScreenshotCaptureWork() {
        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                ScrupleApp()
            }
        }

        // Verify initial Wallet tab and capture screenshot
        composeRule.onNodeWithText("Scruple Wallet").assertIsDisplayed()
        composeRule.onNodeWithText("0.00000000 SCR").assertIsDisplayed()
        val walletPng = ComposeScreenshotCapture.capture(composeRule, "wallet_shell_dark.png")
        assertTrue("Screenshot should exist and be non-empty", walletPng.exists() && walletPng.length() > 1000)

        // Navigate across tabs
        composeRule.onNodeWithText("Coins").performClick()
        composeRule.onNodeWithText("Coins & Activity").assertIsDisplayed()

        composeRule.onNodeWithText("Miner").performClick()
        composeRule.onNodeWithText("0.00 H/s").assertIsDisplayed()

        composeRule.onNodeWithText("Node").performClick()
        composeRule.onNodeWithText("DISCONNECTED").assertIsDisplayed()
    }
}
