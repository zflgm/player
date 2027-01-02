package com.zflgm.player.core.database.dao

/**
 * Applies a requested order to the full stored item list.
 *
 * The list screen hides local rows whose media-store entry disappeared while their database row
 * still exists, so sorting or shuffling passes only the visible URIs. Unknown or repeated entries
 * are ignored defensively, and hidden rows are kept (never dropped), appended after the ordered
 * rows in their previous relative order.
 */
internal fun mergePlaylistOrder(
    currentUris: List<String>,
    orderedUris: List<String>,
): List<String> {
    val currentSet = currentUris.toSet()
    val requested = orderedUris.filter { it in currentSet }.distinct()
    val requestedSet = requested.toSet()
    return requested + currentUris.filter { it !in requestedSet }
}
