package com.sh1roko.sdjupocket.data.remote.study

import android.webkit.CookieManager
import com.sh1roko.sdjupocket.adapters.chaoxing.StudyEndpoint

/** Shell binding for the shared StudyForm. Snapshot each path independently, including missing cookies. */
internal object StudyWebClient {
    val slots = listOf(
        StudyEndpoint.HOMEWORK, StudyEndpoint.COURSES, StudyEndpoint.EXAMS, StudyEndpoint.MOBILE_EXAMS,
    )

    fun capture(manager: CookieManager): List<String> = snapshot(manager::getCookie)

    fun snapshot(read: (String) -> String?): List<String> = slots.map { read(it.address).orEmpty() }
}
