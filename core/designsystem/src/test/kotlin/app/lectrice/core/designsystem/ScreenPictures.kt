package app.lectrice.core.designsystem

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import java.io.File

/** Pictures of the drawings, to be looked at after a test run: `build/screens/`. */
internal fun SemanticsNodeInteraction.picture(name: String) = captureToImage().asAndroidBitmap().let { bitmap ->
    File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
