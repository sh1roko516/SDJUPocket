package com.sh1roko.sdjupocket.data.remote

import com.sh1roko.sdjupocket.school.SchoolSources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asContextElement

/** Propagate a session's school through synchronous OkHttp calls and their redirects. */
internal object SchoolCookieScope {
    private val request = ThreadLocal<SchoolSources.Visit<*>>()

    fun context(visit: SchoolSources.Visit<*>) = request.asContextElement(visit)
    fun current() = request.get()?.current() != false

    /** Like a retired cookie generation, silently discard a late Set-Cookie. */
    fun save(write: () -> Unit) {
        val visit = request.get() ?: return write()
        try {
            visit.commit(write)
        } catch (e: CancellationException) {
            if (visit.current()) throw e
        }
    }
}
