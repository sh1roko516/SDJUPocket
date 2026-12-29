package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.contracts.academic.AcademicReader
import com.sh1roko.sdjupocket.contracts.academic.AcademicService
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
    val exams = column({ updates.exams }) { exams }
    val grades = column({ updates.grades }) { grades }
    val plan = column({ updates.plan }) { plan }

    private fun <T : Any> column(
        revisions: () -> StateFlow<Long>,
        section: AcademicService.() -> AcademicReader<T>,
    ) = AcademicColumn<T>(
        current = { admitted && binding.current() },
        revisions = revisions,
        launch = { viewModelScope.launchFor(modules, Builtin.Academic, it) },
        read = { version, localOnly, onlineAllowed, onCached ->
            binding.read {
                if (localOnly) section().cached()
                else section().load(version, { withContext(Dispatchers.Main.immediate) { onlineAllowed() } }, onCached)
            }
        },
    )
}
