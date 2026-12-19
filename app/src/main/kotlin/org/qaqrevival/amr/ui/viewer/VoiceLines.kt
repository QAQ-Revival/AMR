package org.qaqrevival.amr.ui.viewer

import androidx.annotation.StringRes
import org.qaqrevival.amr.R

/**
 * The title the game gives a voice line, from the number in its clip name (`CN_001`, `JP_042`):
 * every operator uses the same numbers for the same occasions. Null for numbers without one.
 */
@StringRes
fun voiceLineTitle(clip: String): Int? {
    val number = Regex("""(?:^|_)(\d{3})$""").find(clip)?.groupValues?.get(1)?.toIntOrNull() ?: return null
    return when (number) {
        1 -> R.string.voice_line_001
        2 -> R.string.voice_line_002
        3 -> R.string.voice_line_003
        4 -> R.string.voice_line_004
        5 -> R.string.voice_line_005
        6 -> R.string.voice_line_006
        7 -> R.string.voice_line_007
        8 -> R.string.voice_line_008
        9 -> R.string.voice_line_009
        10 -> R.string.voice_line_010
        11 -> R.string.voice_line_011
        12 -> R.string.voice_line_012
        13 -> R.string.voice_line_013
        14 -> R.string.voice_line_014
        17 -> R.string.voice_line_017
        18 -> R.string.voice_line_018
        19 -> R.string.voice_line_019
        20 -> R.string.voice_line_020
        21 -> R.string.voice_line_021
        22 -> R.string.voice_line_022
        23 -> R.string.voice_line_023
        24 -> R.string.voice_line_024
        25 -> R.string.voice_line_025
        26 -> R.string.voice_line_026
        27 -> R.string.voice_line_027
        28 -> R.string.voice_line_028
        29 -> R.string.voice_line_029
        30 -> R.string.voice_line_030
        31 -> R.string.voice_line_031
        32 -> R.string.voice_line_032
        33 -> R.string.voice_line_033
        34 -> R.string.voice_line_034
        36 -> R.string.voice_line_036
        37 -> R.string.voice_line_037
        38 -> R.string.voice_line_038
        42 -> R.string.voice_line_042
        43 -> R.string.voice_line_043
        44 -> R.string.voice_line_044
        else -> null
    }
}
