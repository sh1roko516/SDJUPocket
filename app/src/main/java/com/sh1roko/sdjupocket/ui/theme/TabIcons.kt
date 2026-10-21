package com.sh1roko.sdjupocket.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 底部导航图标。
 * Miuix 自带的 icon 只有少量基础图形（Search/Close/Check/Sidebar 等），
 * 因此这里用 ImageVector DSL 手绘 4 个 24dp 图标，避免额外引入 material-icons 依赖。
 * 颜色由 NavigationBarItem 的 ColorFilter.tint 统一着色，这里用黑色即可。
 */

private const val KAPPA = 0.5522848f

private fun PathBuilder.rect(x: Float, y: Float, w: Float, h: Float) {
    moveTo(x, y)
    lineTo(x + w, y)
    lineTo(x + w, y + h)
    lineTo(x, y + h)
    close()
}

private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
    val k = r * KAPPA
    moveTo(cx, cy - r)
    curveTo(cx + k, cy - r, cx + r, cy - k, cx + r, cy)
    curveTo(cx + r, cy + k, cx + k, cy + r, cx, cy + r)
    curveTo(cx - k, cy + r, cx - r, cy + k, cx - r, cy)
    curveTo(cx - r, cy - k, cx - k, cy - r, cx, cy - r)
    close()
}

private fun builder(name: String): ImageVector.Builder = ImageVector.Builder(
    name = name,
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
)

/** 概览：2x2 方格 */
val TabOverviewIcon: ImageVector by lazy {
    builder("TabOverview").path(fill = SolidColor(Color.Black)) {
        rect(3.5f, 3.5f, 7f, 7f)
        rect(13.5f, 3.5f, 7f, 7f)
        rect(3.5f, 13.5f, 7f, 7f)
        rect(13.5f, 13.5f, 7f, 7f)
    }.build()
}

/** 达达码：条码 */
val TabDadaCodeIcon: ImageVector by lazy {
    builder("TabDadaCode")
        .path(fill = SolidColor(Color.Black)) {
            rect(3.5f, 5f, 2f, 14f)
            rect(7f, 5f, 1.2f, 14f)
            rect(9.8f, 5f, 2.4f, 14f)
            rect(13.8f, 5f, 1.2f, 14f)
            rect(16.6f, 5f, 2f, 14f)
        }
        .build()
}

/** 课表：日历 */
val TabScheduleIcon: ImageVector by lazy {
    builder("TabSchedule")
        // 外框
        .path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
        ) {
            moveTo(4f, 6f)
            lineTo(20f, 6f)
            lineTo(20f, 20f)
            lineTo(4f, 20f)
            close()
        }
        // 表头分隔线
        .path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
        ) {
            moveTo(4f, 10f)
            lineTo(20f, 10f)
        }
        // 挂环
        .path(fill = SolidColor(Color.Black)) {
            rect(7.5f, 3f, 1.8f, 4.5f)
            rect(14.7f, 3f, 1.8f, 4.5f)
        }
        .build()
}

/** 更多：三个圆点 */
val TabMoreIcon: ImageVector by lazy {
    builder("TabMore").path(fill = SolidColor(Color.Black)) {
        circle(5.5f, 12f, 1.9f)
        circle(12f, 12f, 1.9f)
        circle(18.5f, 12f, 1.9f)
    }.build()
}
