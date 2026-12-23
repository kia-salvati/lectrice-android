package app.lectrice.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.lectrice.core.model.DownloadNetwork
import app.lectrice.core.model.Sizes

/** Before a voice download uses mobile data. [bytes]: what is still to come. */
@Composable
fun MobileDataDialog(modelTitle: String, bytes: Long, onAnswer: (DownloadNetwork) -> Unit, onDismiss: () -> Unit) {
    LectriceDialog(
        title = stringResource(R.string.metered_title),
        body = stringResource(R.string.metered_body, modelTitle, Sizes.format(bytes)),
        onDismiss = onDismiss,
    ) {
        LectriceTextButton(stringResource(R.string.metered_wait), { onAnswer(DownloadNetwork.WifiOnly) })
        LectriceTextButton(stringResource(R.string.metered_now), { onAnswer(DownloadNetwork.Any) })
    }
}
