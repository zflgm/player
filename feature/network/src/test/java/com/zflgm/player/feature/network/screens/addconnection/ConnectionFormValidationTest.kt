package com.zflgm.player.feature.network.screens.addconnection

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionFormValidationTest {
    @Test
    fun `SMB requires only name and host`() {
        assertFalse(canSaveConnection("", "host", isTesting = false))
        assertFalse(canSaveConnection("Name", "", isTesting = false))
        assertTrue(canSaveConnection("Name", "host", isTesting = false))
    }

    @Test
    fun `testing always disables save`() {
        assertFalse(canSaveConnection("Name", "host", isTesting = true))
    }
}
