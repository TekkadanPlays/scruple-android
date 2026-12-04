package com.scruple.wallet.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import java.io.File
import java.io.FileOutputStream

/**
 * Headless Compose UI screenshot capture helper powered by Robolectric Native Graphics.
 * Renders the Activity's content view into an ARGB_8888 Bitmap and saves a PNG to
 * `app/build/outputs/screenshots/` (or the path configured via `-Dscruple.screenshots.dir`).
 */
object ComposeScreenshotCapture {

    fun outputDir(): File {
        val path = System.getProperty("scruple.screenshots.dir") ?: "build/outputs/screenshots"
        return File(path).apply { mkdirs() }
    }

    fun <A : ComponentActivity> capture(
        rule: AndroidComposeTestRule<ActivityScenarioRule<A>, A>,
        fileName: String,
    ): File {
        rule.waitForIdle()
        val rootView: View = rule.activity.findViewById(android.R.id.content)
            ?: rule.activity.window.decorView
        val width = rootView.width
        val height = rootView.height
        require(width > 0 && height > 0) {
            "Root view has invalid bounds: ${width}x${height}"
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        rootView.draw(canvas)

        val outFile = File(outputDir(), fileName)
        FileOutputStream(outFile).use { stream ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                "Failed to compress screenshot PNG to ${outFile.absolutePath}"
            }
        }
        return outFile
    }
}
