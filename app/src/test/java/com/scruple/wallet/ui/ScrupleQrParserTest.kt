package com.scruple.wallet.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.scruple.wallet.ui.components.ParsedScrupleQr
import com.scruple.wallet.ui.components.QrScannerDialog
import com.scruple.wallet.ui.components.ScrupleQrParser
import com.scruple.wallet.ui.components.extractTightLumaPlane
import com.scruple.wallet.ui.theme.ScrupleTheme
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScrupleQrParserTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun parsesRawBech32mAddressesAcrossAllNetworks() {
        val main = "xsl1p9v8k2f4m7q3r5t6w8x0y2z4a6c8e0g2j4n6p8r0t2v4x6z8a0c2e4g6j8"
        val test = "txsl1p9v8k2f4m7q3r5t6w8x0y2z4a6c8e0g2j4n6p8r0t2v4x6z8a0c2e4g6j8"
        val dev = "dxsl1z9v8k2f4m7q3r5t6w8x0y2z4a6c8e0g2j4n6p8r0t2v4x6z8a0c2e4g6j8"

        assertEquals(ParsedScrupleQr(main, null), ScrupleQrParser.parse("  $main \n"))
        assertEquals(ParsedScrupleQr(test, null), ScrupleQrParser.parse(test))
        assertEquals(ParsedScrupleQr(dev, null), ScrupleQrParser.parse("\t$dev\r\n"))
    }

    @Test
    fun preservesLegacyXsl1AndXsl2PrefixesWithoutStrippingAsUriScheme() {
        val legacyV1 = "xsl1:${"ab".repeat(32)}"
        val legacyV2 = "xsl2:${"cd".repeat(32)}"

        assertEquals(ParsedScrupleQr(legacyV1, null), ScrupleQrParser.parse(legacyV1))
        assertEquals(ParsedScrupleQr(legacyV2, null), ScrupleQrParser.parse("  $legacyV2\n"))
    }

    @Test
    fun parsesScrupleAndXslPaymentUrisWithAmountAndQueryParams() {
        val testAddr = "txsl1p9v8k2f4m7q3r5t6w8x0y2z4a6c8e0g2j4n6p8r0t2v4x6z8a0c2e4g6j8"
        val legacyV1 = "xsl1:${"11".repeat(32)}"

        assertEquals(
            ParsedScrupleQr(testAddr, "2.5"),
            ScrupleQrParser.parse("scruple:$testAddr?amount=2.5"),
        )
        assertEquals(
            ParsedScrupleQr(testAddr, "1.25"),
            ScrupleQrParser.parse("  SCRUPLE://$testAddr?label=coffee&amount=1.25  \n"),
        )
        assertEquals(
            ParsedScrupleQr(legacyV1, "0.75"),
            ScrupleQrParser.parse("scruple:$legacyV1?amount=0.75"),
        )
        assertEquals(
            ParsedScrupleQr(testAddr, "0.005"),
            ScrupleQrParser.parse("xsl:$testAddr?amount=0.005"),
        )
        assertEquals(
            ParsedScrupleQr("", null),
            ScrupleQrParser.parse("   \n\t "),
        )
    }

    @Test
    fun extractTightLumaPlaneHandlesPaddedRowStride() {
        // 3x2 image with rowStride = 5 (2 padding bytes per row)
        val padded = byteArrayOf(
            10, 20, 30, 99, 99,
            40, 50, 60, 88, 88,
        )
        val tight = extractTightLumaPlane(
            buffer = ByteBuffer.wrap(padded),
            width = 3,
            height = 2,
            rowStride = 5,
            pixelStride = 1,
        )
        assertArrayEquals(byteArrayOf(10, 20, 30, 40, 50, 60), tight)
    }

    @Test
    fun qrScannerDialogRendersPermissionFallbackCleanlyWhenDenied() {
        var dismissed = false
        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                QrScannerDialog(
                    onScanned = {},
                    onDismiss = { dismissed = true },
                    autoRequestPermission = false,
                )
            }
        }

        composeRule.onNodeWithText("Camera Permission Required").assertIsDisplayed()
        composeRule.onNodeWithText("Grant Camera Permission").assertIsDisplayed()
        composeRule.onNodeWithText("Close").assertIsDisplayed().performClick()
        assertTrue("Close button should invoke onDismiss", dismissed)
    }
}
