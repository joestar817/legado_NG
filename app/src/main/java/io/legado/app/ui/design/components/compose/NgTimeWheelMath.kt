package io.legado.app.ui.design.components.compose

/** 单独保留虚拟索引计算，便于测试时间边界与循环。 */
internal object NgTimeWheelMath {
    const val VISIBLE_ROWS = 5
    const val HALF_ROWS = VISIBLE_ROWS / 2
    private const val CYCLES = 101
    fun itemCount(count: Int) = count * CYCLES
    fun value(index: Int, count: Int) = ((index % count) + count) % count
    fun firstVisible(count: Int, value: Int) = count * (CYCLES / 2) + value.coerceIn(0, count - 1) - HALF_ROWS
    fun needsRecenter(index: Int, count: Int) = index < count || index >= itemCount(count) - count
}
