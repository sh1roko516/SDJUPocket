package com.sh1roko.sdjupocket.dev

import okhttp3.Cookie
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/** Entirely fictional fixtures. No external site, browser or campus account is used. */
internal object DemoSchoolTransport : SchoolTransport by SchoolHttpTransport(
    routes = mapOf(
        "demo.schedule.read" to SchoolRoute(
            "https://registrar.example.invalid/api/schedule",
            mapOf("week" to (1..18).map { it.toString() }.toSet()),
        ),
        "demo.enrolments.read" to SchoolRoute(
            "https://registrar.example.invalid/api/enrolments",
            mapOf("term" to setOf("fall", "spring")),
        ),
    ),
    session = { account, endpoint ->
        val fixture = when (account) {
            "a" -> "fixture-first"
            "b" -> "fixture-second"
            else -> null
        }
        fixture?.let {
            Cookie.Builder().name("demo").value(it).hostOnlyDomain(endpoint.host)
                .path(endpoint.encodedPath).secure().httpOnly().build()
        }
    },
    offline = Interceptor { chain ->
        val request = chain.request()
        val json = if (request.url.encodedPath == "/api/schedule") {
            scheduleFixture(request.header("Cookie"), requireNotNull(request.url.queryParameter("week")).toInt())
        } else {
            val term = request.url.queryParameter("term")
            val courses = when (request.header("Cookie")) {
                "demo=fixture-first" -> if (term == "fall") {
                    """[{"name":"高等数学","credits":4},{"name":"大学英语","credits":3},{"name":"程序设计","credits":2}]"""
                } else {
                    """[{"name":"线性代数","credits":3},{"name":"大学物理","credits":4}]"""
                }
                "demo=fixture-second" -> if (term == "fall") {
                    """[{"name":"工程制图","credits":3},{"name":"机械原理","credits":2}]"""
                } else "[]"
                else -> throw SchoolFailure(SchoolError.EXPIRED)
            }
            """{"term":"$term","courses":$courses}"""
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .header("Content-Type", "application/json; charset=utf-8")
            .body(json.toResponseBody("application/json; charset=utf-8".toMediaType()))
            .build()
    },
)

// Fictional registrar response. All parsing, normalization and composition belong to the plugins.
private fun scheduleFixture(cookie: String?, week: Int): String {
    val courses = when (cookie) {
        "demo=fixture-first" -> when {
            week == 18 -> "[]"
            week % 2 == 0 -> """[{"jxb":"P103","kcmc":"大学物理","xm":"何老师","cdmc":"C301","xqj":4,"jc":"5-5"}]"""
            else -> """[{"jxb":"M101","kcmc":"高等数学","xm":"林老师","cdmc":"A201","xqj":1,"jc":"1-2"},{"jxb":"E102","kcmc":"大学英语","xm":"陈老师","cdmc":"B202","xqj":2,"jc":"3-4"}]"""
        }
        "demo=fixture-second" -> if (week == 18) "[]" else
            """[{"jxb":"D201","kcmc":"工程制图","xm":"周老师","cdmc":"实训楼 103","xqj":5,"jc":"3-4"}]"""
        else -> throw SchoolFailure(SchoolError.EXPIRED)
    }
    return """{"xq":"模拟春季学期","kxrq":"2027-02-22","zcs":18,"zc":$week,"kb":$courses}"""
}
