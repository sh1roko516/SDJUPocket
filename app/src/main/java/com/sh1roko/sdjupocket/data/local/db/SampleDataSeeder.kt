package com.sh1roko.sdjupocket.data.local.db

import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.CardTx
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.ElectricityHistory
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Random

/**
 * 调试用示例数据（仅 BuildConfig.DEBUG 下由页面按钮触发）。
 * 作用：数据源未接入时，用假数据验证图表 / 聚合逻辑 / 布局不崩溃。
 * 生产接入后整个对象可删除。
 */
object SampleDataSeeder {

    fun seed(db: AppDatabase, accountId: Long, roomId: String = "D302"): Int {
        if (accountId < 0L) return 0
        val random = Random(20261021L)
        val today = ElectricityHistory.today()

        // 45 天用电：1.0~3.9 kWh，余额递减
        val readings = (44 downTo 0).map { back ->
            val date = today.minusDays(back.toLong())
            ElecReading(
                roomId = roomId,
                date = date.toString(),
                yesterdayUsage = 1.0 + random.nextInt(30) / 10.0,
                balance = 20.0 + back * 0.8,
            )
        }
        val writtenReadings = db.upsertElecReadings(accountId, readings)

        // 90 天余额快照
        val snapshots = (89 downTo 0).map { back ->
            BalanceSnapshot(
                date = today.minusDays(back.toLong()).toString(),
                balance = 20.0 + back * 0.8 + random.nextInt(40) / 10.0,
            )
        }
        db.upsertBalanceSnapshots(accountId, snapshots)

        // 40 条消费流水
        val merchants = listOf("一食堂", "二食堂", "教育超市", "咖啡屋", "打印店", "水果店")
        val txs = (0 until 40).map { index ->
            val moment = LocalDateTime.now().minusDays((index * 2).toLong()).minusMinutes((index * 37).toLong())
            CardTx(
                txId = "sample-" + index,
                time = moment.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")),
                merchant = merchants[index % merchants.size],
                amount = 5.0 + random.nextInt(2500) / 100.0,
                type = "消费",
            )
        }
        db.insertCardTx(accountId, txs)
        return writtenReadings + snapshots.size + txs.size
    }
}
