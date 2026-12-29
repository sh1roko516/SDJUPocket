package com.sh1roko.sdjupocket.features.card

import com.sh1roko.sdjupocket.contracts.card.*
import com.sh1roko.sdjupocket.platform.api.*
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object CardCapabilities {
    const val MODULE_ID = "official.card"
    private val version = Version(1, 0, 0)
    val ledger = Offer(Key("campus.card.ledger", CardLedger::class), version)
    val reader = Offer(Key("campus.card.read", CardService::class), version)
    val ledgerNeed = Need(ledger.key, VersionRange(version, Version(2, 0, 0)))
}

class CardModule : PocketModule {
    override val descriptor = with(CardCapabilities) {
        Descriptor(
            id = MODULE_ID,
            version = reader.version,
            scope = Scope.ACCOUNT,
            provides = listOf(reader),
            requires = listOf(ledgerNeed),
        )
    }

    override fun create(inputs: Inputs): ModuleSession {
        val service = CardQueries(inputs.required(CardCapabilities.ledgerNeed))
        return object : ModuleSession {
            override suspend fun start(outputs: Outputs) = outputs.bind(CardCapabilities.reader, service)
            override suspend fun stop() = Unit
        }
    }
}

internal class CardQueries(
    private val ledger: CardLedger,
    private val today: () -> LocalDate = ::cardToday,
) : CardService {
    override val historyState = ledger.historyState
    override val historyUpdates = ledger.historyUpdates

    private val refresh = Mutex()
    @Volatile private var lastAttempt: CardRefresh? = null

    override suspend fun load(forceRefresh: Boolean, overview: Boolean): CardData {
        // Overlapping overview/detail requests share an actual fetch, not a local-only hit.
        // Neither timing nor transaction rows are cached in the service.
        val before = lastAttempt
        val attempt = refresh.withLock {
            val latest = lastAttempt
            if (before !== latest) latest
            else ledger.synchronize(forceRefresh)?.also { lastAttempt = it }
        }
        val local = ledger.local(overview)
        val error = attempt?.error ?: return local
        return when {
            local.recentPending -> local.copy(message = "余额和近期流水未能更新，请稍后刷新")
            overview && local.available -> local.copy(message = "校园卡未能刷新，显示本地数据")
            else -> local.copy(message = error)
        }
    }

    override suspend fun localData(overview: Boolean) = ledger.local(overview)

    override suspend fun transactions(range: CardRange, limit: Int, previous: TransactionPage?): TransactionPage {
        val dates = range.resolve(today())
        val cursor = previous?.takeIf { it.range == range }?.cursor
        val page = ledger.page(dates, limit, cursor)
        val prefix = if (page.append) requireNotNull(previous) else null
        // Group only the new rows. Full-history pagination can join thousands of existing rows.
        return withContext(Dispatchers.Default) {
            TransactionPage(
                range = range,
                rangeTitle = dates?.title.orEmpty(),
                rows = prefix?.rows?.plus(page.rows) ?: page.rows,
                total = page.totals.count,
                cursor = page.next,
                days = prefix?.days?.appendTransactions(page.rows) ?: page.rows.groupByDay(),
                totals = page.totals,
            )
        }
    }
}
