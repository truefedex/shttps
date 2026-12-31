package com.phlox.simpleserver

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Guards the difference between the flag of the login item and a config path. Taking the first for
 * the second made every start with the system open an empty config, so the server never came up.
 */
class LaunchArgumentsTest {

    @Test
    fun `a launch by hand has neither`() {
        assertEquals(LaunchArguments(null, false), LaunchArguments.parse(emptyArray()))
    }

    @Test
    fun `the autostart flag is not a config path`() {
        assertEquals(LaunchArguments(null, true), LaunchArguments.parse(arrayOf("--autostart=true")))
    }

    @Test
    fun `a config path is not an autostart`() {
        assertEquals(LaunchArguments("a.json", false), LaunchArguments.parse(arrayOf("a.json")))
    }

    @Test
    fun `both are recognized in either order`() {
        val expected = LaunchArguments("a.json", true)
        assertEquals(expected, LaunchArguments.parse(arrayOf("a.json", "--autostart=true")))
        assertEquals(expected, LaunchArguments.parse(arrayOf("--autostart=true", "a.json")))
    }
}
