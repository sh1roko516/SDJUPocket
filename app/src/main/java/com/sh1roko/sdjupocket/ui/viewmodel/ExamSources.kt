package com.sh1roko.sdjupocket.ui.viewmodel

import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import com.sh1roko.sdjupocket.data.local.db.ExamTableStore
import com.sh1roko.sdjupocket.data.local.db.ExamTables
import com.sh1roko.sdjupocket.data.mapping.projectExams
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

internal class ExamFiles(val revision: Long, val tables: ExamTables?, val corrupted: Boolean = false)

internal fun AcademicState<List<ExamGroup>>.withFiles(files: ExamFiles?, now: LocalDateTime): AcademicState<List<ExamGroup>> {
    if (files == null) return this
    val projection = files.tables?.let { projectExams(data, it, now) }
    val hint = when {
        projection == null -> "本地表格读取失败，请在考试来源中检查"
        projection.files > 0 -> "含本地表格 ${projection.files} 场"
        else -> return this
    }
    return AcademicState(projection?.groups ?: data, loading, updated, error, fetchedAt, hint)
}

/** Read on first use. Keep the file revision stable while a document picker pauses the activity. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ExamSources(
    private val scope: CoroutineScope,
    private val store: ExamTableStore,
    private val zone: ZoneId,
) {
    private val retry = MutableStateFlow(0L)
    private val sharing = SharingStarted.WhileSubscribed(replayExpirationMillis = 0)
    val state = retry.flatMapLatest {
        flow {
            if (store.current()) store.revisions.collect { emit(it) }
        }.mapLatest { revision ->
            if (!store.current()) return@mapLatest null
            val files = try {
                ExamFiles(revision, store.read())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IllegalArgumentException) {
                ExamFiles(revision, null, corrupted = true)
            } catch (_: Exception) {
                ExamFiles(revision, null)
            }
            files.takeIf { store.current() }
        }
    }.flowOn(Dispatchers.IO).stateIn(scope, SharingStarted.Lazily, null)

    fun reload() = retry.update { it + 1 }
    fun now(): LocalDateTime = LocalDateTime.now(zone)

    fun project(official: StateFlow<AcademicState<List<ExamGroup>>>) =
        combine(official, state) { raw, files -> raw to files }
            .flatMapLatest { (raw, files) ->
                flow {
                    // No timer for an empty or paused source. Reclassify local exams when they end.
                    while (store.current()) {
                        val now = now()
                        emit(raw.withFiles(files, now))
                        val next = files?.tables?.batches.orEmpty().asSequence().filter { it.enabled }
                            .flatMap { it.entries.asSequence() }
                            .map { it.date.atTime(it.end) }.filter { it > now }.minOrNull() ?: break
                        delay(Duration.between(now.atZone(zone), next.atZone(zone)).toMillis().coerceIn(1_000L, 900_000L))
                    }
                }
            }.flowOn(Dispatchers.Default)
            .stateIn(scope, sharing, official.value)

    suspend fun update(before: ExamFiles, next: ExamTables) = withContext(Dispatchers.IO) {
        store.save(before.revision, next)
    }
}
