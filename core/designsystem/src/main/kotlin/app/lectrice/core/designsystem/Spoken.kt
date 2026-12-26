package app.lectrice.core.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Always there and seen by nobody: TalkBack says every change of [text] once. */
@Composable
internal fun Spoken(text: String) = Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = text })

/** For a title among other words: one in another writing direction doesn't turn them around, and keeps its dots at its own end. */
internal fun isolated(title: String): String = "\u2068$title\u2069"
