package com.sh1roko.sdjupocket.data.session

import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.school.SchoolSources
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

/** The ID owns durable rows. The visit owns only this session, even after returning to the same ID. */
internal class AcademicAccount(
    private val accounts: AccountLifetime,
    modules: ModuleStore,
    private val visit: SchoolSources.Visit<*>,
    private val login: () -> String,
    displayName: () -> String,
) {
    private val operation = AccountOperation(accounts, modules, Builtin.Academic)
    private val identity = accounts.commit(operation.generation) { login() to displayName() }
    val school get() = visit.source.id
    val owner get() = identity.first
    val name get() = identity.second

    fun check(context: CoroutineContext = EmptyCoroutineContext) {
        operation.check(context)
        visit.check()
        checkOwner()
    }

    private fun checkOwner() {
        if (owner.isBlank() || owner != login()) throw CancellationException("校园账号已切换")
        accounts.check(operation.generation)
    }

    fun commit(context: CoroutineContext, write: () -> Unit) = operation.commit(context) {
        visit.commit {
            context.ensureActive()
            checkOwner()
            write()
        }
    }
}
