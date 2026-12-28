package app.lectrice.feature.settings

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import java.io.File

/** Left in `build/screens/`, to be looked at after a run. */
internal fun ComposeTestRule.picture(name: String) = onRoot().captureToImage().asAndroidBitmap().let { bitmap ->
    File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
