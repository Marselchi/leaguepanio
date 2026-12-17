package com.lolremote.ui.runes

/**
 * Pure helper enforcing League's secondary rune tree selection rule:
 * - Maximum 2 runes selected from the 3 minor rows (indices 0, 1, 2 -> LCU slots 1, 2, 3)
 * - No two runes from the same row
 * - Selecting a 3rd rune from a new row rotates out the oldest selection
 */
data class SecondaryRunePick(
    val rowIndex: Int,
    val perkId: Int
)

fun updateSecondarySelection(
    current: List<SecondaryRunePick>,
    rowIndex: Int,
    perkId: Int
): List<SecondaryRunePick> {
    val existingSameRow = current.indexOfFirst { it.rowIndex == rowIndex }
    if (existingSameRow >= 0) {
        // Replace the pick in the same row, moving it to most-recent
        val without = current.filterNot { it.rowIndex == rowIndex }
        return without + SecondaryRunePick(rowIndex, perkId)
    }

    val appended = current + SecondaryRunePick(rowIndex, perkId)
    return if (appended.size <= 2) appended else appended.takeLast(2)
}
