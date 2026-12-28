package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.contracts.academic.AcademicReader
import com.sh1roko.sdjupocket.contracts.academic.AcademicService
import com.sh1roko.sdjupocket.data.session.launchFor
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.Builtin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

internal class AcademicViewModel : ViewModel() {
    private val modules = ServiceLocator.modules
    private val service = ServiceLocator.academic
    private val updates = ServiceLocator.academicUpdates
    val exams = column({ updates.exams }) { exams }
    val grades = column({ updates.grades }) { grades }
    val plan = column({ updates.plan }) { plan }

    private fun <T : Any> column(
        revisions: () -> StateFlow<Long>,
        section: AcademicService.() -> AcademicReader<T>,
    ) = AcademicColumn<T>(
        current = service::current,
        revisions = revisions,
        launch = { viewModelScope.launchFor(modules, Builtin.Academic, it) },
        read = { version, localOnly, onlineAllowed, onCached ->
            service.read {
                if (localOnly) section().cached()
                else section().load(version, { withContext(Dispatchers.Main.immediate) { onlineAllowed() } }, onCached)
            }
        },
    )
}
