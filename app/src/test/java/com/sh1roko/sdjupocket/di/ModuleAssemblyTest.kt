package com.sh1roko.sdjupocket.di

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleAssemblyTest {
    @Test fun emptyHostNeedsNoAndroidContextOrBusinessServices() = runBlocking {
        val runtime = assembleModules()
        assertTrue(runtime.order.isEmpty())
        assertTrue(runtime.diagnostics.isEmpty())
        runtime.app.close()
    }
}
