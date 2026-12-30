package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.contracts.academic.AcademicReader
import com.sh1roko.sdjupocket.contracts.academic.AcademicService
import com.sh1roko.sdjupocket.data.local.db.ExamTableStore
import com.sh1roko.sdjupocket.data.session.launchFor
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.school.SchoolSources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

internal class AcademicViewModel(
    val visit: SchoolSources.Visit<*>,
    generation: Long,
    activation: Any,
) : ViewModel() {
    private val modules = ServiceLocator.modules
    private val binding = ServiceLocator.academic
    private val admitted = binding.boundTo(visit, generation, activation)
    private val updates = binding.updates
    private val files = ExamTableStore(visit, ServiceLocator.sessionStore, modules, { ServiceLocator.appDatabase }) {
        admitted && binding.current()
    }
    val sources = ExamSources(viewModelScope, files, ServiceLocator.schoolCalendar.zone)
    val exams = column({ updates.exams }, sources::project) { exams }
    val grades = column({ updates.grades }) { grades }
    val plan = column({ updates.plan }) { plan }

    private fun <T : Any> column(
        revisions: () -> StateFlow<Long>,
        project: ((StateFlow<AcademicState<T>>) -> StateFlow<AcademicState<T>>)? = null,
        section: AcademicService.() -> AcademicReader<T>,
    ) = AcademicColumn<T>(
        current = { admitted && binding.current() },
        revisions = revisions,
        project = project,
        launch = { viewModelScope.launchFor(modules, Builtin.Academic, it) },
        read = { version, localOnly, onlineAllowed, onCached ->
            binding.read {
                if (localOnly) section().cached()
                else section().load(version, { withContext(Dispatchers.Main.immediate) { onlineAllowed() } }, onCached)
            }
        },
    )
}
