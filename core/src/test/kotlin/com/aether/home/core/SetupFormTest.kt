package com.aether.home.core

import com.aether.home.core.connectors.ConnectorAction
import com.aether.home.core.connectors.ConnectorManifest
import com.aether.home.core.connectors.ConnectorSetting
import com.aether.home.core.connectors.SetupForm
import com.aether.home.core.connectors.SettingOption
import com.aether.home.core.connectors.SettingType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupFormTest {
    private val m = ConnectorManifest(
        id = "x", name = "WebUntis", version = "1", versionCode = 1, category = "organization",
        settings = listOf(
            ConnectorSetting("username", "Benutzer"),
            ConnectorSetting("password", "Passwort", SettingType.SECRET),
            ConnectorSetting("evening", "Abend", SettingType.CHOICE, options = listOf(SettingOption("off", "Aus"), SettingOption("19:00", "19 Uhr"))),
        ),
        actions = emptyList<ConnectorAction>(),
    )

    @Test fun htmlNeverContainsSecret() {
        val html = SetupForm.html(m, { if (it == "password") "geheim" else "lisa<b>" }, "tok")
        assertFalse(html.contains("geheim"))
        assertTrue(html.contains("lisa&lt;b&gt;"))
        assertTrue(html.contains("action=\"/s/tok\""))
    }

    @Test fun parseKeepsKnownAndSkipsEmptySecret() {
        assertEquals(mapOf("username" to "lisa m", "evening" to "19:00"), SetupForm.parse("username=lisa+m&password=&evening=19%3A00&evil=1", m))
        assertEquals(mapOf("password" to "p&w=1"), SetupForm.parse("password=p%26w%3D1&evening=22", m))
    }
}
