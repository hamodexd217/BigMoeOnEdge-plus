package com.bigmoe.onedge.core

/**
 * Reasoning effort for models whose chat template reads one (Inkling's `reasoning_effort`): five levels, Low to Max.
 * [DEFAULT] is High, which is also what the template uses when nothing is asked for (0.9). The engine passes the level
 * to the template only while thinking is on; thinking off asks for the template's lowest value instead (see
 * ThinkControl::Effort in the native engine), which is not a level the user picks.
 */
object ReasoningEffort {
    /** Lowest first, spelled as the template spells them. */
    val LEVELS: List<String> = listOf("low", "medium", "high", "xhigh", "max")

    const val DEFAULT = "high"

    /** [level] trimmed and lower-cased when it is one of [LEVELS], otherwise [DEFAULT]. An unknown name is never passed on: the template raises on it. */
    fun normalize(level: String?): String {
        val v = level?.trim()?.lowercase().orEmpty()
        return if (v in LEVELS) v else DEFAULT
    }
}
