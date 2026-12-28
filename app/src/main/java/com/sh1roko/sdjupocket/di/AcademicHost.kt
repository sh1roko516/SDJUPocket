package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.contracts.academic.AcademicSource
import com.sh1roko.sdjupocket.contracts.academic.AcademicStorage
import com.sh1roko.sdjupocket.features.academic.AcademicCapabilities
import com.sh1roko.sdjupocket.features.academic.AcademicModule

internal fun academicRuntime(storage: AcademicStorage, source: AcademicSource? = null) =
    assembleModules(buildList {
        add(AcademicModule())
        add(provider(AcademicCapabilities.storage) { storage })
        if (source != null) add(provider(AcademicCapabilities.source) { source })
    })
