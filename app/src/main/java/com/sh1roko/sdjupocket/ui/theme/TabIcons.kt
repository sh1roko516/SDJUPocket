package com.sh1roko.sdjupocket.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** 项目自定义的导航和用电图标，颜色由使用方设置。 */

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

/** 学习：翻开的书。 */
val TabStudyIcon: ImageVector by lazy {
    builder("TabStudy").path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f) {
        moveTo(12f, 6.7f)
        curveTo(9.75f, 4.9f, 6.8f, 4.35f, 3f, 5.2f)
        lineTo(3f, 18.6f)
        curveTo(6.4f, 17.75f, 9.5f, 18.35f, 12f, 20f)
        curveTo(14.5f, 18.35f, 17.6f, 17.75f, 21f, 18.6f)
        lineTo(21f, 5.2f)
        curveTo(17.2f, 4.35f, 14.25f, 4.9f, 12f, 6.7f)
        lineTo(12f, 20f)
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

internal val ElectricityIcon: ImageVector by lazy {
    builder("Electricity").path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f) {
        moveTo(13.5f, 2.7f)
        lineTo(5.5f, 13.1f)
        lineTo(11.2f, 13.1f)
        lineTo(10.5f, 21.3f)
        lineTo(18.5f, 10.9f)
        lineTo(12.8f, 10.9f)
        close()
    }.build()
}

/** 更多：三个圆点 */
val TabMoreIcon: ImageVector by lazy {
    builder("TabMore").path(fill = SolidColor(Color.Black)) {
        circle(5.5f, 12f, 1.9f)
        circle(12f, 12f, 1.9f)
        circle(18.5f, 12f, 1.9f)
    }.build()
}

/** A tab folder, with an inset lip so it also reads well at 20dp. */
internal val TabFolderIcon: ImageVector by lazy {
    builder("TabFolder").path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f) {
        moveTo(2.7f, 6.2f)
        curveTo(2.7f, 5.1f, 3.5f, 4.3f, 4.6f, 4.3f)
        lineTo(9.4f, 4.3f)
        lineTo(12f, 6.8f)
        lineTo(19.4f, 6.8f)
        curveTo(20.5f, 6.8f, 21.3f, 7.6f, 21.3f, 8.7f)
        lineTo(21.3f, 17.8f)
        curveTo(21.3f, 18.9f, 20.5f, 19.7f, 19.4f, 19.7f)
        lineTo(4.6f, 19.7f)
        curveTo(3.5f, 19.7f, 2.7f, 18.9f, 2.7f, 17.8f)
        close()
        moveTo(2.7f, 10.3f)
        lineTo(21.3f, 10.3f)
    }.build()
}
