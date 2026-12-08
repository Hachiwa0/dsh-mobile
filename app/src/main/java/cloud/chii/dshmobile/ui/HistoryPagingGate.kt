package cloud.chii.dshmobile.ui

import cloud.chii.dshmobile.domain.OlderState

/** A settled top observation may request one page per visible history generation. */
internal fun shouldRequestOlder(
    available: Boolean,
    state: OlderState,
    anchored: Boolean,
    atTop: Boolean,
    pendingAnchor: Boolean,
    cursor: Long,
    lastRequestedCursor: Long,
): Boolean = available && (state == OlderState.Idle || state == OlderState.Done) &&
    anchored && atTop && !pendingAnchor && cursor > 0 && cursor != lastRequestedCursor
