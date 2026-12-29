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
 * 先核对校园账号，再用小程序会话查询房间与流水。会话不可用时仓库可回落到 epay。
 * 首屏和后台补录共用同一次查询核验过的房间与凭据。
 */
class ElecApiDataSource(
    private val client: ElecWxClient,
    private val tokenStore: ElecTokenStore,
    private val roomNoProvider: () -> String,
) : ElectricityDataSource {

    internal class Query(
        val payload: ElectricityPayload,
        val fetchMonth: (YearMonth, () -> Unit) -> List<ElecReading>,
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
                throw DataSourceUnavailableException("请在「登录信息 → 微信小程序账号」登录")

            ElecTokenStore.TokenStatus.EXPIRED ->
                throw DataSourceUnavailableException("电费令牌已过期")

            ElecTokenStore.TokenStatus.VALID -> Unit
        }
        val credentialGeneration = tokenStore.generation()
        val token = tokenStore.token
        fun checkRoom() {
            if (roomNoProvider().trim() != roomNo || tokenStore.generation() != credentialGeneration) {
                throw CancellationException("房间或用电凭据已更换")
            }
        }
        fun checkRead() {
            checkCurrent()
            checkRoom()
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
            client.elecFlow(room.ssdm, month, token, ::checkRead)
        }
        checkRead()
        return Query(result.payload) { month, checkActive ->
            // 补录独立于首屏请求，使用后台任务自己的取消检查。
            fun checkHistory() {
                checkActive()
                checkRoom()
                if (tokenStore.token != token) throw CancellationException("用电凭据已更换")
            }
            val rows = client.elecFlow(room.ssdm, month, token, ::checkHistory)
            checkHistory()
            meter.history(month, rows, result.trusted)
        }
    }
}
