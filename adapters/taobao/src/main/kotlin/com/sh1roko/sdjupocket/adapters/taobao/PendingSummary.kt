package com.sh1roko.sdjupocket.adapters.taobao

import com.sh1roko.sdjupocket.contracts.station.StationSummary

/** Only the row count and truncation flag cross the boundary. Invalid results never mean zero. */
fun taobaoPendingSummary(count: Int, limited: Boolean): StationSummary.Ready? =
    if (StationSummary.Ready.isValid(count, limited)) StationSummary.Ready(count, limited) else null
