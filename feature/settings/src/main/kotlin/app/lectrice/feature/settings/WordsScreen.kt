package app.lectrice.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import app.lectrice.core.designsystem.Banner
import app.lectrice.core.designsystem.BannerAction
import app.lectrice.core.designsystem.BannerKind
import app.lectrice.core.designsystem.Divider
import app.lectrice.core.designsystem.LectriceIcons
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.ListRow
import app.lectrice.core.designsystem.PageEnd
import app.lectrice.core.designsystem.SectionHeader
import app.lectrice.core.designsystem.StatusBarScrim
import app.lectrice.core.designsystem.SwitchMark
import app.lectrice.core.designsystem.Text
import app.lectrice.core.designsystem.TopBar
import app.lectrice.core.designsystem.switchable
import app.lectrice.core.model.Correction
import app.lectrice.core.model.CorrectionExample
import app.lectrice.core.model.CorrectionKind
import app.lectrice.core.model.ErrorName

/** What is written in a book, and how it is read. */
@Composable
fun WordsScreen(state: LectriceWordsState, actions: LectriceWordsActions, onBack: () -> Unit) {
    Box(Modifier.fillMaxSize().background(LectriceTheme.colors.bg)) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            TopBar(stringResource(R.string.words_title), onBack, stringResource(R.string.common_back))
            WordsFromLectrice(state, actions)
            PageEnd()
        }
        StatusBarScrim(Modifier.align(Alignment.TopCenter))
    }
}

/** The list that comes with the app. The user's own words will be a section of their own above it, never in it. */
@Composable
private fun WordsFromLectrice(state: LectriceWordsState, actions: LectriceWordsActions) {
    val space = LectriceTheme.space
    val margins = Modifier.padding(start = space.l, end = space.l, bottom = space.s)
    SectionHeader(stringResource(R.string.words_lectrice))
    Text(stringResource(R.string.words_lectrice_intro), margins, style = LectriceTheme.type.bodyS, color = LectriceTheme.colors.fg2)
    val entries = state.entries
    when {
        entries != null -> entries.forEachIndexed { index, entry ->
            if (index > 0) Divider()
            Entry(entry, state.refusal?.takeIf { it.id == entry.id }?.name, onSwitch = { actions.switch(entry.id, it) })
        }
        state.hasFailed -> Banner(BannerKind.Err, LectriceIcons.Error, stringResource(R.string.words_failed), margins) {
            BannerAction(stringResource(R.string.common_try_again), BannerKind.Err, actions::load)
        }
        else -> Text(stringResource(R.string.common_loading), margins)
    }
}

@Composable
private fun Entry(entry: Correction, refusal: ErrorName?, onSwitch: (Boolean) -> Unit) {
    ListRow(
        entry.name,
        Modifier.switchable(entry.isOn, onSwitch),
        subtitle = entry.explanation,
        extra = {
            Column(Modifier.padding(top = LectriceTheme.space.xs)) {
                // A rule does more than its examples show; words are just these.
                if (entry.kind != CorrectionKind.Word) Text(stringResource(R.string.words_for_example), style = LectriceTheme.type.rowMeta, color = LectriceTheme.colors.fg2)
                entry.examples.forEach { Case(it) }
            }
        },
        trailing = { SwitchMark(entry.isOn) },
    )
    // Outside the row: TalkBack says only this when it comes.
    refusal?.let {
        Text(
            stringResource(it.wordsMessage()),
            Modifier.padding(start = LectriceTheme.space.l, end = LectriceTheme.space.l, bottom = LectriceTheme.space.s).semantics { liveRegion = LiveRegionMode.Assertive },
            style = LectriceTheme.type.bodyS,
            color = LectriceTheme.colors.errFg,
        )
    }
}

@Composable
private fun Case(example: CorrectionExample) {
    val spoken = stringResource(R.string.words_case_spoken, example.written, example.spoken)
    Text(stringResource(R.string.words_case, example.written, example.spoken), Modifier.clearAndSetSemantics { text = AnnotatedString(spoken) }, style = LectriceTheme.type.rowMeta)
}
