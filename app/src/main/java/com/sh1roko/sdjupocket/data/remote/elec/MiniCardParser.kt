package com.sh1roko.sdjupocket.data.remote.elec

import org.json.JSONObject

internal sealed interface CodeNotice {
    data object Waiting : CodeNotice
    data object Processing : CodeNotice
    data class Result(val success: Boolean, val amount: Double?) : CodeNotice
}

internal object MiniCardParser {
    private fun data(root: JSONObject): JSONObject {
        if (root.optString("retcode") != "0") throw ElecException("一卡通请求未成功")
        return root.optJSONObject("data") ?: throw ElecException("一卡通未返回数据")
    }

    /** accountinfo.balance is in fen. Never infer a zero from a missing field. */
    fun balance(root: JSONObject, owner: String): Double {
        val account = data(root)
        if (owner.isBlank() || account.optString("stuempno").trim() != owner) {
            throw ElecException("一卡通账号不匹配")
        }
        val cents = account.optString("balance").trim().toBigDecimalOrNull()
            ?: throw ElecException("一卡通余额格式无效")
        return cents.longValueExact() / 100.0
    }

    fun code(root: JSONObject): String {
        val text = data(root).opt("qrcode") as? String
        return text?.takeIf { it.isNotBlank() && it != "null" && it.length <= 2048 }
            ?: throw ElecException("一卡通未返回付款码")
    }

    // The notification is double-wrapped. An empty inner value means the code is still unused.
    fun notice(root: JSONObject): CodeNotice {
        val value = data(root).opt("data")
        if (value == null || value == JSONObject.NULL || value == "" || value == "{}") return CodeNotice.Waiting
        if (value !is JSONObject) throw ElecException("付款通知格式无效")
        if (value.length() == 0) return CodeNotice.Waiting
        return when (value.optString("notifyStatus")) {
            "wip" -> CodeNotice.Processing
            "success" -> CodeNotice.Result(true, amount(value.opt("notifyContent") as? String))
            "failed" -> CodeNotice.Result(false, null)
            else -> throw ElecException("未知付款通知")
        }
    }

    // No documented numeric amount field. Accept only an explicitly labelled payment in yuan.
    private val charge = Regex("""(?:消费|支付|付款|扣款|实付)(?:成功|金额)?[\s:：,，]*[¥￥]?\s*(\d{1,8}(?:\.\d{1,2})?)\s*元""")
    private fun amount(content: String?): Double? {
        if (content == null || content.length > 512) return null
        return charge.findAll(content).singleOrNull()?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it > 0 }
    }
}
