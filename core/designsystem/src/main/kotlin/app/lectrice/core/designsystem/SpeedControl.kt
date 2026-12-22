package app.lectrice.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectrice.core.model.PlaybackSpeed
import kotlin.math.roundToInt

/**
 * Every place that sets a speed: − and + go one step, and the known speeds under them are one tap away (none is marked
 * while the speed lies between two). A small sheet closes on [onShortcut] and puts its close button in [trailing].
 */
@Composable
fun SpeedControl(
    label: String,
    speed: PlaybackSpeed,
    onChange: (PlaybackSpeed) -> Unit,
    modifier: Modifier = Modifier,
    onShortcut: (PlaybackSpeed) -> Unit = onChange,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // The value names itself for TalkBack.
            Text(label, Modifier.weight(1f).clearAndSetSemantics { }, style = LectriceTheme.type.sectionHeader, maxLines = 1, overflow = TextOverflow.Ellipsis)
            StepButton(LectriceIcons.Minus, stringResource(R.string.speed_slower), enabled = speed > PlaybackSpeed.MIN) { onChange(speed.slower()) }
            SpeedValue(label, speed, onChange)
            StepButton(LectriceIcons.Plus, stringResource(R.string.speed_faster), enabled = speed < PlaybackSpeed.MAX) { onChange(speed.faster()) }
            trailing?.invoke(this)
        }
        SegmentedControl(
            options = PlaybackSpeed.SHORTCUTS.map { it.label },
            selectedIndex = PlaybackSpeed.SHORTCUTS.indexOf(speed),
            onSelect = { onShortcut(PlaybackSpeed.SHORTCUTS[it]) },
            contentDescription = label,
        )
    }
}

/** For TalkBack a slider ("Speed, 1.1 times") that moves one step at a time and says each new value, also after − and +. */
@Composable
private fun SpeedValue(label: String, speed: PlaybackSpeed, onChange: (PlaybackSpeed) -> Unit) {
    val spoken = stringResource(R.string.speed_state, speed.number)
    Text(
        speed.label,
        Modifier.widthIn(min = 64.dp).clearAndSetSemantics {
            contentDescription = label
            stateDescription = spoken
            liveRegion = LiveRegionMode.Polite
            progressBarRangeInfo = ProgressBarRangeInfo(
                current = speed.percent.toFloat(),
                range = PlaybackSpeed.MIN.percent.toFloat()..PlaybackSpeed.MAX.percent.toFloat(),
                steps = PlaybackSpeed.ALL.size - 2,
            )
            setProgress { percent ->
                val target = PlaybackSpeed.fromPercent(percent.roundToInt())
                if (target != speed) onChange(target)
                target != speed
            }
        },
        style = LectriceTheme.type.titleM,
        maxLines = 1,
        textAlign = TextAlign.Center,
    )
}

/** A 36 dp ring in a 48 dp touch area. */
@Composable
private fun StepButton(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    val c = LectriceTheme.colors
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(interactionSource = null, indication = ripple(bounded = false, radius = 20.dp), enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(c.bg).border(1.dp, c.line, CircleShape), contentAlignment = Alignment.Center) {
            LectriceIcon(icon, null, tint = if (enabled) c.fg else c.fg2, size = 20.dp)
        }
    }
}
