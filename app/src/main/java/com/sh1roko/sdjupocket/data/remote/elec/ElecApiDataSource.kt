package com.sh1roko.sdjupocket.data.remote.elec

import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import com.sh1roko.sdjupocket.data.model.Account
import com.sh1roko.sdjupocket.data.model.DataSourceUnavailableException
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.ElectricityPayload
import com.sh1roko.sdjupocket.data.remote.energy.ElectricityDataSource
import java.time.LocalDate
import java.time.YearMonth

/**
 * 电机一卡通 真实电费数据源（M9b）：queryroominfo 拿剩余电量 + elecflow/list 拿每日用电。
 *
 * 令牌由 LSPosed 模块经广播提供（[ElecCredentialReceiver]），有效期约 2 小时；
 * 令牌缺失/过期时抛 [DataSourceUnavailableException]，由仓库回落到 epay 数据源或展示模块提示。
 */
class ElecApiDataSource(
    private val client: ElecWxClient,
    private val tokenStore: ElecTokenStore,
    private val roomNoProvider: () -> String,
) : ElectricityDataSource {

    /** 最近一次成功查询的 ssdm（楼栋#房间），用于 UI/日志 */
    var lastSsdm: String = ""
        private set

    override suspend fun fetch(account: Account): ElectricityPayload? {
        val roomNo = roomNoProvider().trim()
        if (roomNo.isEmpty()) return null
        when (tokenStore.tokenStatus()) {
            ElecTokenStore.TokenStatus.MISSING ->
                throw DataSourceUnavailableException("尚未获取电费令牌（需要 LSPosed 模块）")

            ElecTokenStore.TokenStatus.EXPIRED ->
                throw DataSourceUnavailableException("电费令牌已过期")

            ElecTokenStore.TokenStatus.VALID -> Unit
        }
        val token = tokenStore.token
        val owner = client.accountStudentNo(token)
        if (owner.isBlank() || owner != account.studentNo) {
            throw DataSourceUnavailableException("电费账号与当前校园账号不匹配，请重新授权")
        }
        val room = client.queryRoom(roomNo, token)
        lastSsdm = room.ssdm
        tokenStore.lastSsdm = room.ssdm

        val today = LocalDate.now()
        val usages = LinkedHashMap<String, Double>()
        // 拉当前月和前两个月，够日/周/月柱状图与热力图使用
        for (offset in 0L..2L) {
            val month = YearMonth.from(today).minusMonths(offset)
            runCatching { client.elecFlow(room.ssdm, month, token) }
                .onSuccess { points -> points.forEach { usages[it.date] = it.usage } }
        }

        val todayKey = today.toString()
        val balances = mutableMapOf(todayKey to room.restElecDegree)
        // 仅在连续用电数据存在时推算前一天余额。
        var balance = room.restElecDegree
        var date = today
        while (true) {
            val dateKey = date.toString()
            val usage = usages[dateKey] ?: break
            balance += usage
            date = date.minusDays(1)
            if (!usages.containsKey(date.toString())) break
            balances[date.toString()] = balance
        }
        val readings = (usages.keys + todayKey).distinct().sorted().map { dateKey ->
            ElecReading(
                roomId = roomNo,
                date = dateKey,
                usage = usages[dateKey] ?: -1.0,
                balance = balances[dateKey],
            )
        }

        return ElectricityPayload(
            roomId = roomNo,
            readings = readings,
            balance = room.restElecDegree,
            snapshotDate = todayKey,
        )
    }
}
