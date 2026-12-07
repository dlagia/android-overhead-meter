package io.github.dlagia.aom

import io.github.dlagia.aom.collector.BenchmarkRunner
import io.github.dlagia.aom.collector.SafeSuExecutor
import io.github.dlagia.aom.model.RunMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test
    fun coldStartValidationRejectsSelfPackageAndInvalidTargets() {
        assertNull(
            BenchmarkRunner.validateColdStartTarget(
                "com.android.settings/.Settings",
                "io.github.dlagia.aom"
            )
        )
        assertNull(
            BenchmarkRunner.validateColdStartTarget(
                "com.android.settings/.SubSettings\$Inner",
                "io.github.dlagia.aom"
            )
        )
        assertFalse(SafeSuExecutor.isValidComponent("com.android.settings/'bad'"))
        assertNotNull(
            BenchmarkRunner.validateColdStartTarget(
                "io.github.dlagia.aom/.ui.MainActivity",
                "io.github.dlagia.aom"
            )
        )
        assertNotNull(
            BenchmarkRunner.validateColdStartTarget(
                "bad;cmd/.Act",
                "io.github.dlagia.aom"
            )
        )
        for (mode in RunMode.entries) {
            assertTrue(mode.summary.isNotBlank())
        }
    }
}
