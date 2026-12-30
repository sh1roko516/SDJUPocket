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
        val json = """{"term":"$term","courses":$courses}"""
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .header("Content-Type", "application/json; charset=utf-8")
            .body(json.toResponseBody("application/json; charset=utf-8".toMediaType()))
            .build()
    },
)
