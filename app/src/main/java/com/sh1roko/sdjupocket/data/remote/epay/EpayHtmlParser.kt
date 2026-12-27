package com.sh1roko.sdjupocket.data.remote.epay

import com.sh1roko.sdjupocket.data.model.EpayBalance
import com.sh1roko.sdjupocket.data.model.EpayException
import com.sh1roko.sdjupocket.data.model.EpayTransaction
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import org.json.JSONObject

/**
 * epay 是 JSP 服务端渲染，没有 JSON 流水接口，只能解析 HTML。
 * 正则与 tools/recon/atrust/card_epay.py 的 _RE_* 保持一致（已在真实页面验证）。
 */
object EpayHtmlParser {

    private val BALANCE_REGEX = Regex("""余额[：:]\s*([\d.]+)\s*元""")
    private val ACCOUNT_REGEX = Regex("""账号[：:]\s*(\d+)""")
    private val DATE_REGEX = Regex("""<div>\s*(\d{4}\.\d{2}\.\d{2})\s*</div>""")
    private val TIME_REGEX = Regex("""<div class="span_2">\s*(\d{4,6})\s*</div>""")
    private val LINK_REGEX = Regex("""<a href="/epay/consume/tradedetail\?billno=(\d+)"[^>]*class="span_1">([^<]*)</a>""")
    private val VALUE_CELL = Regex("""<td>\s*&nbsp;([^<]*)</td>""")
    private val AMOUNT_REGEX = Regex("""\d+\.\d+""")
    private val PAY_REGEX = Regex("""<td width="8%">&nbsp;\s*([^<]*)</td>""")
    private val STATUS_REGEX = Regex("""<span class="label [^"]*">\s*([^<]*?)\s*</span>""")
    private val LOGIN_PAGE_MARKERS = listOf("统一身份认证", "lyuapServer", "请输入用户名", "name=\"username\"")
    private val HIDDEN_STYLE = Regex("""(?i)(display\s*:\s*none|visibility\s*:\s*hidden)""")
    private val MAINTENANCE = Regex("维护中|暂停服务|服务暂不可用|系统异常|查询失败")
    private val EMPTY_STATE = Regex(
        """(?:(?:暂无|没有|无|未查询到|没有查询到)(?:任何|相关)?(?:交易记录|消费记录|交易流水|消费流水|流水|记录|交易|数据)|共\s*0\s*条(?:记录)?)[！!。]?""",
    )

    /** 解析 persontop.jsp 的余额（元） */
    fun parseBalance(html: String): EpayBalance {
        if (looksLikeLoginPage(html)) {
            throw EpayException("校园卡会话已过期")
        }
        val match = BALANCE_REGEX.find(html)
            ?: run {
                android.util.Log.w(
                    "EpayParse",
                    "balance not found len=" + html.length,
                )
                throw EpayException("未找到校园卡余额字段（页面结构可能变化）")
            }
        val account = ACCOUNT_REGEX.find(html)?.groupValues?.get(1).orEmpty()
        return EpayBalance(
            account = account,
            balance = match.groupValues[1].toDoubleOrNull()?.takeIf { it.isFinite() }
                ?: throw EpayException("校园卡余额格式无效"),
            raw = match.groupValues[1],
        )
    }

    /** 解析 /epay/consume/query 的流水表格（单页最多 20 条） */
    fun parseTransactions(html: String): List<EpayTransaction> {
        if (looksLikeLoginPage(html)) {
            throw EpayException("校园卡会话已过期")
        }
        val result = ArrayList<EpayTransaction>()
        val blocks = html.split("<tr", ignoreCase = true)
        // A short page ends backfill permanently. An unparseable transaction must keep this page retryable.
        fun invalidPage(): Nothing = throw EpayException("无法识别校园卡流水，请稍后刷新")
        for (index in 1 until blocks.size) {
            val block = blocks[index].substringBefore("</tr>").substringBefore("</TR>")
            if (!block.contains("/epay/consume/tradedetail")) {
                if (DATE_REGEX.containsMatchIn(block) || TIME_REGEX.containsMatchIn(block) ||
                    VALUE_CELL.findAll(block).take(2).count() == 2) invalidPage()
                continue
            }
            val link = LINK_REGEX.find(block) ?: invalidPage()
            val billNo = link.groupValues[1]
            val typeName = link.groupValues[2].trim()
            val date = DATE_REGEX.find(block)?.groupValues?.get(1) ?: invalidPage()
            // The merchant and amount occupy separate cells. Merchant names can themselves start with a price.
            val cells = VALUE_CELL.findAll(block, link.range.last + 1).iterator()
            fun nextValue(): String = if (cells.hasNext()) cells.next().groupValues[1].trim() else invalidPage()
            val peer = nextValue()
            val value = nextValue().removeSuffix("&nbsp;").trimEnd().removeSuffix("元").trimEnd()
            if (!AMOUNT_REGEX.matches(value)) invalidPage()
            val amount = value.toDoubleOrNull()?.takeIf { it.isFinite() } ?: invalidPage()
            val digits = TIME_REGEX.find(block)?.groupValues?.get(1) ?: invalidPage()
            val time = if (digits.length == 5) digits.padStart(6, '0') else digits
            try {
                LocalDate.parse(date.replace('.', '-'))
                LocalTime.of(time.take(2).toInt(), time.substring(2, 4).toInt(), time.drop(4).toIntOrNull() ?: 0)
            } catch (_: DateTimeException) {
                invalidPage()
            }
            val payWay = PAY_REGEX.find(block)?.groupValues?.get(1)?.trim().orEmpty()
            val status = STATUS_REGEX.find(block)?.groupValues?.get(1)?.trim().orEmpty()
            result.add(
                EpayTransaction(
                    billNo = billNo,
                    date = date,
                    time = time,
                    type = typeName,
                    peer = peer,
                    amount = amount,
                    payWay = payWay,
                    status = status,
                ),
            )
            if (result.size >= 100) break
        }
        // An interrupted response may contain both real rows and a maintenance notice.
        // Keep the normal path cheap and ignore notices in hidden templates.
        if (result.isEmpty() || MAINTENANCE.containsMatchIn(html)) {
            val body = org.jsoup.Jsoup.parse(html).body()
            body.select("script, style, template, noscript, [hidden], [aria-hidden=true]").remove()
            body.select("[style]").filter { HIDDEN_STYLE.containsMatchIn(it.attr("style")) }.forEach { it.remove() }
            if (MAINTENANCE.containsMatchIn(body.text())) invalidPage()
            if (result.isEmpty()) {
                val empty = body.getAllElements().any { EMPTY_STATE.matches(it.ownText().trim()) }
                if (!empty || html.contains("/epay/consume/tradedetail?billno=")) invalidPage()
            }
        }
        return result
    }

    /** 解析 queryelectricbill 的 JSON（retcode=0 成功） */
    fun parseElectric(json: String): com.sh1roko.sdjupocket.data.model.ElectricBill {
        val root = runCatching { JSONObject(json) }.getOrElse {
            throw EpayException("无法识别电费查询结果，请稍后重试")
        }
        val retCode = root.optInt("retcode", -1)
        if (retCode != 0) {
            val message = root.optString("retmsg")
            if ("会话" in message || "过期" in message || "重新登录" in message) {
                throw EpayException("电费会话已过期")
            }
            throw EpayException("电费查询失败（错误码 $retCode），请核对房间号后重试")
        }
        // retcode=0：房间号格式通过。但接口可能不返回 elecRoomData/restElecDegree
        // （实测 122214 / 236428 就是 retcode=0 + retmsg=成功，但没有电量字段），
        // 这种情况返回 restDegree=null，由数据源转成「查不到数据」的友好提示。
        val room = root.optJSONArray("elecRoomData")
        val first = if (room != null && room.length() > 0) room.optJSONObject(0) else null
        val degreeText = first?.optString("restElecDegree").orEmpty()
        val degree = degreeText.toDoubleOrNull()?.takeIf { it.isFinite() }
        return com.sh1roko.sdjupocket.data.model.ElectricBill(
            roomName = first?.optString("name").orEmpty(),
            meterCode = first?.optString("elecode").orEmpty(),
            restDegree = degree,
            rawJson = json,
        )
    }

    internal fun isSessionChallenge(html: String): Boolean =
        html.contains("sdp", true) && html.contains("verify", true) &&
            html.contains("session", true) && html.contains("<script", true) &&
            org.jsoup.Jsoup.parse(html).body().text().isBlank()

    private fun looksLikeLoginPage(html: String): Boolean {
        if (html.isBlank()) return true
        // A stale gateway cookie can produce HTTP 200 with only a script, no login form.
        if (isSessionChallenge(html)) return true
        // 正常页面里含「余额」，登录页没有
        if (BALANCE_REGEX.containsMatchIn(html)) return false
        return LOGIN_PAGE_MARKERS.any { html.contains(it) }
    }
}
