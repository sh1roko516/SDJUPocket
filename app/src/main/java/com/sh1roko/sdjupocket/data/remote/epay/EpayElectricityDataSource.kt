package com.sh1roko.sdjupocket.data.remote.epay

import com.sh1roko.sdjupocket.data.model.Account
import com.sh1roko.sdjupocket.data.model.DataSourceUnavailableException
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.ElectricityHistory
import com.sh1roko.sdjupocket.data.model.ElectricityPayload
import com.sh1roko.sdjupocket.data.remote.elec.ElecPayloadParser
import com.sh1roko.sdjupocket.data.remote.energy.ElectricityDataSource

/**
 * 真实数据源：epay 电费查询。
 *
 * epay 只给「当前剩余电量」，没有历史每日用量，所以这里写一条当日读数：
 * - balance = restElecDegree（剩余电量）
 * - yesterdayUsage = -1（未知，由 ElectricityRepository 用相邻两天的余额差反推）
 * 房间号为空时返回 null（页面提示去填写）。
 */
class EpayElectricityDataSource(
    private val epayClient: EpayClient,
    private val session: EpaySession,
) : ElectricityDataSource {

    override suspend fun fetch(account: Account): ElectricityPayload? {
        if (!session.isReady()) {
            android.util.Log.w("EpayElec", "session not ready")
            throw DataSourceUnavailableException("电费会话未建立")
        }
        val roomNo = session.roomNo
        if (roomNo.isBlank()) return null
        val bill = epayClient.queryElectric(roomNo)
        if (!ElecPayloadParser.matchesRoom(roomNo, bill.roomName)) {
            throw DataSourceUnavailableException("电费查询返回的房间不匹配，请核对房间号")
        }
        val degree = bill.restDegree
            ?: throw DataSourceUnavailableException(
                "未查询到该房间的用电数据（接口已连接，该房间可能未接入电控系统）",
            )
        val today = ElectricityHistory.today().toString()
        return ElectricityPayload(
            roomId = roomNo,
            readings = listOf(
                ElecReading(
                    roomId = roomNo,
                    date = today,
                    yesterdayUsage = -1.0,
                    balance = degree,
                ),
            ),
            balance = degree,
            snapshotDate = today,
        )
    }
}
