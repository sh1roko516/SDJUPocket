package com.sh1roko.sdjupocket.ui.screen.station

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.sh1roko.sdjupocket.adapters.taobao.taobaoPendingSummary
import com.sh1roko.sdjupocket.contracts.station.StationSummary
import com.sh1roko.sdjupocket.data.remote.station.StationPage
import org.json.JSONObject

internal data class Parcel(val station: String, val title: String, val detail: String)
internal sealed interface PickupResult {
    data class Identity(val bitmap: Bitmap) : PickupResult
    data class Packages(val rows: List<Parcel>, val limited: Boolean) : PickupResult
    data class Search(val parcel: Parcel) : PickupResult
    data class Error(val message: String) : PickupResult
    data object Unconfirmed : PickupResult
    data object LoginRequired : PickupResult
}

internal fun PickupResult.toStationSummary(): StationSummary = when (this) {
    is PickupResult.Packages -> taobaoPendingSummary(rows.size, limited) ?: StationSummary.Unavailable
    PickupResult.LoginRequired -> StationSummary.LoginRequired
    else -> StationSummary.Unavailable
}

private fun JSONObject.parcel(): Parcel {
    fun field(name: String) = if (has(name)) (get(name) as String).trim().take(160) else ""
    val parcel = Parcel(field("station"), field("title"), field("detail"))
    require(parcel.title.isNotEmpty() || parcel.detail.isNotEmpty())
    return parcel
}

private fun decodeBarcode(image: String): Bitmap? {
    if (image.length !in 1..350000) return null
    val data = Base64.decode(image, Base64.DEFAULT)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
    if (bounds.outMimeType != "image/png" || bounds.outWidth !in 80..4096 || bounds.outHeight !in 30..1024) return null
    return BitmapFactory.decodeByteArray(data, 0, data.size)
}

internal val loadError = PickupResult.Error("淘宝服务加载失败，请检查网络后重试")
internal val parseError = PickupResult.Error("未能识别淘宝返回的内容，请稍后重试")

/** Once the page acknowledged the click, a login prompt or unreadable reply cannot prove that it failed. */
internal fun PickupResult.afterSubmission(submitted: Boolean): PickupResult =
    if (submitted && (this == PickupResult.LoginRequired || this == parseError)) PickupResult.Unconfirmed else this

internal fun decodePickup(page: StationPage, fields: JSONObject): PickupResult = runCatching {
    when (fields.opt("kind") as? String ?: return@runCatching parseError) {
        "login" -> PickupResult.LoginRequired
        "barcode" -> {
            require(page == StationPage.Identity)
            decodeBarcode(fields.get("image") as String)?.let { PickupResult.Identity(it) } ?: parseError
        }
        "parcels" -> {
            require(page == StationPage.Pending)
            val rows = fields.getJSONArray("rows")
            // station.js omits this flag for an exact count. Never coerce strings, null or numbers.
            val limited = if (fields.has("limited")) fields.get("limited") as Boolean else false
            val summary = requireNotNull(taobaoPendingSummary(rows.length(), limited))
            PickupResult.Packages(List(summary.count) { rows.getJSONObject(it).parcel() }, summary.limited)
        }
        "result" -> if (page == StationPage.Add) PickupResult.Search(fields.parcel()) else parseError
        "notFound" -> if (page == StationPage.Add) PickupResult.Error("没有查到待取包裹，请核对运单号和到站状态") else parseError
        else -> parseError
    }
}.getOrDefault(parseError)
