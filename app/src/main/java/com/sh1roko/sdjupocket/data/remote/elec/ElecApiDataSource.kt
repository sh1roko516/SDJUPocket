package com.sh1roko.sdjupocket.data.remote.elec

import com.sh1roko.sdjupocket.adapters.sdju.electricity.SdjuMeter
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

    internal fun query(
        account: Account,
        roomNo: String = roomNoProvider().trim(),
        checkCurrent: () -> Unit = {},
    ): Query? {
        if (roomNo.isEmpty()) return null
        checkCurrent()
        when (tokenStore.tokenStatus()) {
            ElecTokenStore.TokenStatus.MISSING ->
                throw DataSourceUnavailableException("尚未获取电费令牌（需要 LSPosed 模块）")

            ElecTokenStore.TokenStatus.EXPIRED ->
                throw DataSourceUnavailableException("电费令牌已过期")

            ElecTokenStore.TokenStatus.VALID -> Unit
        }
        val credentialGeneration = tokenStore.generation()
        val token = tokenStore.token
        fun checkRead() {
            checkCurrent()
            if (roomNoProvider().trim() != roomNo || tokenStore.generation() != credentialGeneration) {
                throw CancellationException("房间或用电凭据已更换")
            }
        }
        checkRead()
        val owner = client.accountStudentNo(token)
        checkRead()
        if (owner.isBlank() || owner != account.studentNo) {
            throw DataSourceUnavailableException("电费账号与当前校园账号不匹配，请重新授权")
        }

        val room = client.queryRoom(roomNo, token)
        checkRead()
        val meter = SdjuMeter(roomNo)
        val result = meter.read(ElectricityHistory.today(), room.restElecDegree) { month ->
            checkRead()
            client.elecFlow(room.ssdm, month, token).also { checkRead() }
        }
        checkRead()
        return Query(result.payload) { month ->
            if (tokenStore.generation() != credentialGeneration || tokenStore.token != token) {
                throw CancellationException("用电凭据已更换")
            }
            val rows = client.elecFlow(room.ssdm, month, token)
            if (tokenStore.generation() != credentialGeneration) throw CancellationException("用电凭据已更换")
            meter.history(month, rows, result.trusted)
        }
    }
}
