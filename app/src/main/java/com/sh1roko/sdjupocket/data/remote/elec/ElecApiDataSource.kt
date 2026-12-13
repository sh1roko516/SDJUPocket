package com.sh1roko.sdjupocket.data.remote.elec

import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import com.sh1roko.sdjupocket.data.model.Account
import com.sh1roko.sdjupocket.data.model.DataSourceUnavailableException
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.ElectricityHistory
import com.sh1roko.sdjupocket.data.model.ElectricityPayload
import com.sh1roko.sdjupocket.data.remote.energy.ElectricityDataSource
import java.time.YearMonth

/**
 * 电机一卡通 真实电费数据源（M9b）：queryroominfo 拿剩余电量 + elecflow/list 拿每日用电。
 *
 * 令牌由 LSPosed 模块经广播提供（[ElecCredentialReceiver]），有效期约 2 小时；
 * 令牌缺失/过期时抛 [DataSourceUnavailableException]，由仓库回落到 epay 数据源或展示模块提示。
 *
 * 每次拉取只取最近 [RECENT_MONTHS] 个月；更早的月份由仓库用 [fetchHistoryMonth] 在后台逐月补全。
 */
class ElecApiDataSource(
    private val client: ElecWxClient,
    private val tokenStore: ElecTokenStore,
    private val roomNoProvider: () -> String,
) : ElectricityDataSource {

    /** 最近一次成功查询的 ssdm（楼栋#房间），补全历史时沿用 */
    var lastSsdm: String = ""
        private set

    /** 最近一次的抄表读数是否和接口剩余电量对得上；对不上时历史记录不写余额 */
    var trustMeterBalances: Boolean = false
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

        val today = ElectricityHistory.today()
        val points = LinkedHashMap<String, ElecFlowPoint>()
        // 拉当前月和前两个月，够首屏的日/周/月柱状图与热力图使用
        for (offset in 0L until RECENT_MONTHS) {
            val month = YearMonth.from(today).minusMonths(offset)
            if (month < ElectricityHistory.firstMonth) break
            runCatching { client.elecFlow(room.ssdm, month, token) }
                .onSuccess { list -> list.forEach { points[it.date] = it } }
        }
        val recent = points.values.filter { it.date >= ElectricityHistory.firstDateKey }
        trustMeterBalances = meterBalancesTrusted(recent, room.restElecDegree)
        val readings = buildElecReadings(roomNo, today, room.restElecDegree, recent)

        return ElectricityPayload(
            roomId = roomNo,
            readings = readings,
            balance = room.restElecDegree,
            snapshotDate = today.toString(),
        )
    }

    /** 取某一个月的抄表记录（补全历史用）。还没查询过房间或令牌不在时抛 [DataSourceUnavailableException]。 */
    suspend fun fetchHistoryMonth(month: YearMonth): List<ElecFlowPoint> {
        if (month < ElectricityHistory.firstMonth) return emptyList()
        val ssdm = lastSsdm
        val token = tokenStore.token
        if (ssdm.isBlank() || token.isBlank()) {
            throw DataSourceUnavailableException("尚未查询到房间信息，无法补全历史")
        }
        return client.elecFlow(ssdm, month, token)
    }

    /** 把补全得到的抄表记录变成每日读数；抄表读数可信时带上当天的剩余电量 */
    fun historyReadings(roomNo: String, points: List<ElecFlowPoint>): List<ElecReading> = points.map { point ->
        ElecReading(
            roomId = roomNo,
            date = point.date,
            usage = point.usage,
            balance = if (trustMeterBalances) meterBalance(point) else null,
        )
    }

    private companion object {
        const val RECENT_MONTHS = 3L
    }
}
