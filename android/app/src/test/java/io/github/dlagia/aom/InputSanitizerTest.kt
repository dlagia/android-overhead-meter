package io.github.dlagia.aom

import io.github.dlagia.aom.collector.SafeSuExecutor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputSanitizerTest {

    @Test
    fun acceptsValidAndroidComponentsAndRejectsShellInjection() {
        assertTrue(SafeSuExecutor.isValidComponent("com.android.settings/.Settings"))
        assertTrue(SafeSuExecutor.isValidComponent("io.github.dlagia.aom/io.github.dlagia.aom.ui.MainActivity"))
        assertTrue(SafeSuExecutor.isValidPackage("com.android.settings"))

        assertFalse(SafeSuExecutor.isValidComponent("com.android.settings/.Settings; rm -rf /"))
        assertFalse(SafeSuExecutor.isValidComponent("com.android.settings/.Settings && id"))
        assertFalse(SafeSuExecutor.isValidComponent("com.android.settings/\$(whoami)"))
        assertFalse(SafeSuExecutor.isValidComponent("no_slash_component"))
        assertFalse(SafeSuExecutor.isValidPackage("pkg;id"))
    }
}
