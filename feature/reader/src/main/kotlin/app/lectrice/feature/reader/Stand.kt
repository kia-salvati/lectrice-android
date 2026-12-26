package app.lectrice.feature.reader

import app.lectrice.core.model.PlaybackState

/** Where the reading is in this book; null if another one is heard. */
internal fun PlaybackState.placeIn(documentId: String): Int? = currentSentenceId?.takeIf { this.documentId == documentId }
