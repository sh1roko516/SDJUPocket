package com.sh1roko.sdjupocket.ui.viewmodel

import com.sh1roko.sdjupocket.contracts.card.CardData
import com.sh1roko.sdjupocket.contracts.card.CardRange
import com.sh1roko.sdjupocket.contracts.card.MerchantSpend
import com.sh1roko.sdjupocket.contracts.card.TransactionPage
import com.sh1roko.sdjupocket.contracts.card.cardToday
import com.sh1roko.sdjupocket.contracts.card.totals
import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.CardTx
import com.sh1roko.sdjupocket.data.model.ElectricityHistory
import com.sh1roko.sdjupocket.data.repository.ElectricityRepository
import com.sh1roko.sdjupocket.data.repository.estimateElectricityDays
import java.time.LocalDate
import java.util.Random

/** Synthetic previews live only in the requesting composition. Never seed the user's database. */
internal object SamplePreview {
    fun electricity(today: LocalDate = ElectricityHistory.today()): ElectricityUiState {
        val random = Random(20261021L)
        val usage = (45 downTo 1).associate { days ->
            today.minusDays(days.toLong()).toString() to (1.0 + random.nextInt(30) / 10.0)
        }
        val yesterday = usage.getValue(today.minusDays(1).toString())
        var balance = 20.0
        val snapshots = (0..45).map { days ->
            val date = today.minusDays(days.toLong()).toString()
            balance += usage[date] ?: 0.0
            BalanceSnapshot(date, balance)
        }.reversed()
        val data = ElectricityRepository.ElectricityData(
            available = true, roomId = "示例", remainingKwh = snapshots.last().balance,
            estimatedDays = estimateElectricityDays(snapshots.last().balance, usage, today),
            yesterdayUsage = yesterday, yesterdayCost = yesterday * ElectricityRepository.DEFAULT_PRICE_PER_KWH,
            usageByDate = usage, earliestDate = usage.keys.first(), balanceSeries = snapshots,
            updatedAt = today.toString(),
        )
        return ElectricityUiState(roomNo = data.roomId, data = data).withCharts(today)
    }

    fun card(range: CardRange, today: LocalDate = cardToday()): CardUiState {
        val random = Random(20261021L)
        val merchants = listOf("一食堂", "二食堂", "教育超市", "咖啡屋", "打印店", "水果店")
        val rows = (0 until 40).map { index ->
            CardTx(
                txId = "sample-" + index, time = today.minusDays(index * 2L).toString() + " 08:30",
                merchant = merchants[index % merchants.size], amount = 5.0 + random.nextInt(2500) / 100.0,
                type = "消费",
            )
        }
        fun spendSince(start: LocalDate) = rows.filter { it.time >= start.toString() }.totals().spend
        val dates = range.resolve(today)
        val selected = if (dates == null) rows else rows.filter { it.time in dates.fromTime..dates.toTime }
        val card = CardData(
            available = true, balance = 20.0, updatedAt = today.toString(),
            weekSpend = spendSince(today.with(java.time.DayOfWeek.MONDAY)), todaySpend = spendSince(today),
            monthSpend = spendSince(today.withDayOfMonth(1)), yearSpend = spendSince(today.withDayOfYear(1)),
            totalSpend = rows.totals().spend, transactionCount = rows.size, earliestTransaction = rows.last().time,
            topMerchants = rows.groupBy { it.merchant }.map { (name, items) ->
                MerchantSpend(name, items.totals().spend)
            }.sortedByDescending { it.amount },
        )
        return CardUiState(
            data = card, range = range, historyComplete = true,
            transactions = TransactionPage(
                range, dates?.title.orEmpty(), selected, selected.size, selected.totals(),
            ),
        )
    }
}
