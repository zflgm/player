package com.zflgm.player.feature.network.screens.addconnection

internal fun canSaveConnection(
    name: String,
    host: String,
    isTesting: Boolean,
): Boolean = name.isNotBlank() && host.isNotBlank() && !isTesting
