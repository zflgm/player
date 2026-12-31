package com.zflgm.player.core.model

/** A NAS folder shortcut shown on the home screen. */
data class PinnedNetworkFolder(
    val connectionId: Long,
    val connectionName: String,
    val path: String,
    val name: String,
)
