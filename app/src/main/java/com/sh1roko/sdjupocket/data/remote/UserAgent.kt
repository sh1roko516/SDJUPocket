package com.sh1roko.sdjupocket.data.remote

/**
 * 统一 UA：**必须是桌面 Chrome UA**。
 * aTrust 对非浏览器 / 移动 UA 会返回 200 + JS 挑战页（不是 302）；
 * Python 参考实现用这个 UA 全链路可用（CAS / aTrust / epay / card 域）。
 */
const val USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
