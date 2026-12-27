package com.sh1roko.sdjupocket.ui.screen.station

import com.sh1roko.sdjupocket.data.remote.station.StationPage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class PickupResultTest {
    @Test fun onlyExplicitOutcomesAreFinalAfterTheSubmitClick() {
        val unknown = PickupResult.Unconfirmed
        assertEquals(unknown, PickupResult.LoginRequired.afterSubmission(true))
        assertEquals(unknown, parseError.afterSubmission(true))
        assertEquals(PickupResult.LoginRequired, PickupResult.LoginRequired.afterSubmission(false))
        val missing = decodePickup(StationPage.Add, JSONObject("""{"kind":"notFound"}"""))
        assertEquals(missing, missing.afterSubmission(true))
        val success = decodePickup(StationPage.Add, JSONObject("""{"kind":"result","title":"已添加"}"""))
        assertEquals(PickupResult.Search(Parcel("", "已添加", "")), success.afterSubmission(true))
    }

    @Test fun mismatchedDocumentAndBlankRowsDoNotBecomePackageCounts() {
        val fields = JSONObject("""{"kind":"parcels","rows":[]}""")
        assertEquals(parseError, decodePickup(StationPage.Identity, fields))
        assertEquals(parseError, decodePickup(StationPage.Add, fields))
        assertEquals(PickupResult.Packages(emptyList(), false), decodePickup(StationPage.Pending, fields))
        fields.getJSONArray("rows").put(JSONObject("""{"title":null,"detail":" "}"""))
        assertEquals(parseError, decodePickup(StationPage.Pending, fields))
    }

    @Test fun truncatedResultsRequireTheFullDisplayLimit() {
        val rows = JSONArray()
        val fields = JSONObject().put("kind", "parcels").put("rows", rows).put("limited", true)
        assertEquals(parseError, decodePickup(StationPage.Pending, fields))
        repeat(100) { rows.put(JSONObject().put("detail", "示例快递")) }
        val result = decodePickup(StationPage.Pending, fields) as PickupResult.Packages
        assertEquals(100, result.rows.size)
        assertEquals(true, result.limited)
        rows.put(JSONObject().put("title", "超出展示上限"))
        assertEquals(parseError, decodePickup(StationPage.Pending, fields))
    }
}
