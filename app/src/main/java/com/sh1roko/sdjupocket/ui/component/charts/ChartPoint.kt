package com.sh1roko.sdjupocket.ui.component.charts

/** 图表通用数据点（label 用于 x 轴/分类，value 用于高度/长度） */
data class ChartPoint(
    val label: String,
    val value: Float,
    /** 这个柱子的数据不完整（时段里有缺数据的日子），画得淡一些 */
    val partial: Boolean = false,
    /** 点按时展示的时段说明；为空时用 [label] */
    val detail: String? = null,
)
