package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.EpayTransaction
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/** One foreground session. A card posting is not proof of which payment instrument was used. */
internal class CardReceiptMonitor(private val startedAt: Long) {
    private val seen = mutableSetOf<String>()

    fun accept(rows: List<EpayTransaction>, now: Long): List<EpayTransaction> = rows.asReversed().filter { row ->
        if (row.billNo.isBlank() || row.billNo in seen || !row.amount.isFinite() || row.amount <= 0 ||
            row.status !in successes || charges.none { it in row.type } || exclusions.any { it in row.type }
        ) return@filter false
        val time = runCatching {
            LocalDateTime.parse(row.date + row.time, format).atZone(zone).toInstant().toEpochMilli()
        }.getOrNull() ?: return@filter false
        time > startedAt && time <= now && seen.add(row.billNo)
    }

    private companion object {
        val zone = ZoneId.of("Asia/Shanghai")
        val format = DateTimeFormatter.ofPattern("uuuu.MM.ddHHmmss").withResolverStyle(ResolverStyle.STRICT)
        val successes = setOf("交易成功", "消费成功", "支付成功", "成功", "付款成功")
        val charges = listOf("消费", "支付", "付款")
        val exclusions = listOf("退", "撤", "冲", "充值", "转账", "补贴", "收款", "返还")
    }
}
