package com.sh1roko.sdjupocket.data.model

/** 账号（本地库按账号隔离数据） */
data class Account(
    val id: Long = 0L,
    val studentNo: String,
    val name: String,
)

/** 校园卡余额快照（一天一条） */
data class BalanceSnapshot(
    val date: String,
    val balance: Double,
)

/** 数据源不可用（未接入/TODO） */
class DataSourceUnavailableException(message: String) : Exception(message)
