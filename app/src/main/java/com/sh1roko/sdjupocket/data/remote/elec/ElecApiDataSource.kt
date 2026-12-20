package com.sh1roko.sdjupocket.data.remote.elec

import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import com.sh1roko.sdjupocket.data.model.Account
import com.sh1roko.sdjupocket.data.model.DataSourceUnavailableException
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.ElectricityHistory
import com.sh1roko.sdjupocket.data.model.ElectricityPayload
import com.sh1roko.sdjupocket.data.remote.energy.ElectricityDataSource
import java.time.YearMonth
import kotlinx.coroutines.CancellationException

/**
 * 电机一卡通 真实电费数据源（M9b）：queryroominfo 拿剩余电量 + elecflow/list 拿每日用电。
 *
 * 令牌由 LSPosed 模块经广播提供（[ElecCredentialReceiver]），有效期约 2 小时；
 * 令牌缺失/过期时抛 [DataSourceUnavailableException]，由仓库回落到 epay 数据源或展示模块提示。
 *
 * 首屏和后台补录共用同一次查询核验过的房间与凭据。
 */
class ElecApiDataSource(
    private val client: ElecWxClient,
    private val tokenStore: ElecTokenStore,
    private val roomNoProvider: () -> String,
) : ElectricityDataSource {

    internal class Query(
        val payload: ElectricityPayload,
        val fetchMonth: (YearMonth) -> List<ElecReading>,
    )

    override suspend fun fetch(account: Account): ElectricityPayload? = query(account)?.payload

    internal fun query(account: Account): Query? {
        val roomNo = roomNoProvider().trim()
        if (roomNo.isEmpty()) return null
        when (tokenStore.tokenStatus()) {
            ElecTokenStore.TokenStatus.MISSING ->
                throw DataSourceUnavailableException("尚未获取电费令牌（需要 LSPosed 模块）")

            ElecTokenStore.TokenStatus.EXPIRED ->
                throw DataSourceUnavailableException("电费令牌已过期")

            ElecTokenStore.TokenStatus.VALID -> Unit
        }
        val credentialGeneration = tokenStore.generation()
        val token = tokenStore.token
        val owner = client.accountStudentNo(token)
        if (owner.isBlank() || owner != account.studentNo) {
            throw DataSourceUnavailableException("电费账号与当前校园账号不匹配，请重新授权")
        }
        val room = client.queryRoom(roomNo, token)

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
        val trusted = meterBalancesTrusted(recent, room.restElecDegree)
        val readings = buildElecReadings(roomNo, today, room.restElecDegree, recent, trusted)

        val payload = ElectricityPayload(
            roomId = roomNo,
            readings = readings,
            balance = room.restElecDegree,
            snapshotDate = today.toString(),
        )
        return Query(payload) { month ->
            if (tokenStore.generation() != credentialGeneration || tokenStore.token != token) {
                throw CancellationException("用电凭据已更换")
            }
            client.elecFlow(room.ssdm, month, token).map { point ->
                ElecReading(roomNo, point.date, point.yesterdayUsage, if (trusted) meterBalance(point) else null)
            }
        }
    }

    private companion object {
        const val RECENT_MONTHS = 3L
    }
}
