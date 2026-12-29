package com.sh1roko.sdjupocket.data.session

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException

/**
 * An account can have several consumers of one in-flight refresh. A plugin must still
 * be authorized before subsequent requests, even after waiting for another endpoint.
 * A native consumer can join the same batch without inheriting a plugin's lifetime.
 * Join on the main thread. IO children only read immutable snapshots.
 */
internal class StudyReadPermit(allowed: (() -> Boolean)?) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<StudyReadPermit>

    // null denotes an explicit native request. Account and module checks always apply.
    @Volatile private var grants = allowed?.let { listOf(it) }

    fun join(allowed: (() -> Boolean)?) {
        val previous = grants ?: return
        grants = if (allowed == null) null else if (allowed in previous) previous else previous + allowed
    }

    fun current(): Boolean = grants?.any { it() } ?: true

    fun check() {
        if (!current()) throw CancellationException("学习通查询授权已变更")
    }
}
