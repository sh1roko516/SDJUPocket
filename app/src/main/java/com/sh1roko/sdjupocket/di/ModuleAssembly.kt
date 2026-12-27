package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.platform.api.PocketModule
import com.sh1roko.sdjupocket.platform.runtime.ModuleRuntime

/** Host composition root. The caller owns the runtime and closes it with its application scope. */
internal fun assembleModules(builtIns: List<PocketModule> = emptyList()): ModuleRuntime =
    ModuleRuntime(builtIns)
