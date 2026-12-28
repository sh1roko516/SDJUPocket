package com.sh1roko.sdjupocket.data.session

import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException

/** A single identity captured before either the local cache or the lazy online session opens. */
internal class AcademicAccount(private val session: SessionStore, modules: ModuleStore) {
    private val operation = AccountOperation(session.accounts, modules, Builtin.Academic)
    private val identity = session.accounts.commit(operation.generation) { session.loginName to session.userName }
    val owner get() = identity.first
    val name get() = identity.second

    fun check(context: CoroutineContext) {
        operation.check(context)
        checkOwner()
    }

    private fun checkOwner() {
        if (owner.isBlank() || owner != session.loginName || operation.generation != session.generation) {
            throw CancellationException("校园账号已切换")
        }
    }

    fun commit(context: CoroutineContext, write: () -> Unit) = operation.commit(context) {
        checkOwner()
        write()
    }
}
