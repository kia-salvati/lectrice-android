package app.lectrice.feature.reader

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import java.io.File

/** Pictures of the screens, to be looked at after a test run: `build/screens/`. */
internal fun SemanticsNodeInteraction.picture(name: String): Bitmap = captureToImage().asAndroidBitmap().also { bitmap ->
    File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
