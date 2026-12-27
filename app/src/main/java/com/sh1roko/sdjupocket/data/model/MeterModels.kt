package com.sh1roko.sdjupocket.data.model

/** 账号（本地库按账号隔离数据） */
data class Account(
    val id: Long = 0L,
    val studentNo: String,
    val name: String,
)

/** 原始抄表快照。数据库和备份均以抄表日为键，只有用量属于前一天。 */
data class ElecReading(
    val roomId: String,
    val date: String,        // yyyy-MM-dd
    val yesterdayUsage: Double,       // 抄表日前一天的用电量 kWh，负值表示未知
    val balance: Double?,    // 当日剩余电量 kWh，未知时为空
)

/** 校园卡流水（唯一键 accountId+txId） */
data class CardTx(
    val txId: String,
    val time: String,        // yyyy-MM-dd HH:mm
    val merchant: String,
    val amount: Double,      // 消费为正，充值为负
    val type: String,        // 消费 / 充值
)

/** 校园卡余额快照（一天一条） */
data class BalanceSnapshot(
    val date: String,
    val balance: Double,
)

/** 宿舍用电数据源返回的一批数据 */
data class ElectricityPayload(
    val roomId: String,
    val readings: List<ElecReading>,
    val balance: Double,
    val snapshotDate: String,
)

/** 校园卡数据源返回的一批数据 */
data class CardPayload(
    val balance: Double,
    val updatedAt: String,
    val transactions: List<CardTx>,
    val transactionsUpdated: Boolean = true,
)

/** 数据源不可用（未接入/TODO） */
class DataSourceUnavailableException(message: String) : Exception(message)
