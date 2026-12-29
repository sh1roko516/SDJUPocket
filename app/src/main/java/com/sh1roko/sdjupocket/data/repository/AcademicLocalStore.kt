package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.contracts.academic.AcademicCache
import com.sh1roko.sdjupocket.contracts.academic.AcademicStorage
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.local.db.SchoolAccountId
import com.sh1roko.sdjupocket.data.local.db.academicRows
import com.sh1roko.sdjupocket.data.local.db.saveAcademic
import com.sh1roko.sdjupocket.data.mapping.AcademicSection
import com.sh1roko.sdjupocket.data.session.AcademicAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The local format belongs to the host and survives a change of online provider. */
internal class AcademicLocalStore(
    private val account: AcademicAccount,
    private val db: AppDatabase,
) {
    val storage = AcademicStorage(cache(AcademicSection.Exams), cache(AcademicSection.Grades), cache(AcademicSection.Plan))

    private fun <T : Any> cache(section: AcademicSection<T>) = object : AcademicCache<T> {
        override val revision get() = db.academicRestores.version(account.school, account.owner, section.key)
        override suspend fun read() = cached(section)
        override suspend fun save(data: T, fetchedAt: Long, expectedRevision: Long, committed: () -> Unit) {
            save(section, data, fetchedAt, expectedRevision, committed)
        }
    }

    private suspend fun <T : Any> cached(section: AcademicSection<T>) = withContext(Dispatchers.IO) {
        account.check(coroutineContext)
        val id = db.findAccount(account.owner)?.id
        val snapshot = id?.let {
            val source = SchoolAccountId(account.school, it)
            val rows = synchronized(db) { section.records { keys -> db.academicRows(source, keys) } }
            section.restore(rows)
        }
        account.check(coroutineContext)
        snapshot
    }

    private suspend fun <T : Any> save(
        section: AcademicSection<T>, value: T, time: Long, expectedRevision: Long, committed: () -> Unit,
    ) = withContext(Dispatchers.IO) {
        account.check(coroutineContext)
        val rows = section.encode(value, time)
        account.commit(coroutineContext) {
            val saved = db.saveAcademic(account.school, account.owner, account.name, rows, expectedRevision) {
                account.check(coroutineContext)
            }
            if (saved) committed()
        }
    }
}
