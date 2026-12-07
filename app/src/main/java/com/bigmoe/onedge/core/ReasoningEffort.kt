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

    /** "Max" is the only level without a cap: what a model does when nobody limits its thinking. */
    const val MAX = "max"

    /**
     * Thinking level for models whose template cannot take an effort (Qwen3.x and most others): the same five names, kept in
     * their own setting (default [MAX], no cap, so nothing changes until someone chooses a lower level). A level is a cap on
     * the reasoning the model may write before it has to answer: see [thinkingBudgetTokens].
     */
    fun normalizeThinkingLevel(level: String?): String {
        val v = level?.trim()?.lowercase().orEmpty()
        return if (v in LEVELS) v else MAX
    }

    /**
     * Reasoning tokens a level allows, 0 = no limit. About what the device can think through: at 3 to 5 tokens a second
     * Low is a minute or two, Medium four to five, High ten, Extra high half an hour. Measured against the app's own
     * conservative text estimate (bytes / 3), so real tokens run roughly a quarter further.
     */
    fun thinkingBudgetTokens(level: String?): Int = when (normalizeThinkingLevel(level)) {
        "low" -> 256
        "medium" -> 768
        "high" -> 2048
        "xhigh" -> 6144
        else -> 0
    }

    /** Characters of reasoning that make up [thinkingBudgetTokens] by the estimate (3 characters per token). */
    fun thinkingBudgetChars(level: String?): Int = thinkingBudgetTokens(level) * 3

    /** Most of the cut reasoning that is handed back to the model: its end, where the conclusions are (about 400 tokens). */
    const val CUT_NOTE_CHARS = 1600

    /**
     * What is appended to the prompt when the thinking cap stopped the reasoning: the end of that reasoning and the order to
     * answer now. The cap is enforced by the app, not the engine: the cut generation is rolled back and the answer is a second
     * generation with thinking off, so this text is how the work already done is not thrown away.
     */
    fun cutNote(reasoning: String): String {
        var tail = reasoning.trim().takeLast(CUT_NOTE_CHARS)
        if (tail.isNotEmpty() && Character.isLowSurrogate(tail.first())) tail = tail.drop(1)
        return "\n\n[Your reasoning hit its length limit and was cut here. Do not think any further: give your final answer now, " +
            "using this end of your reasoning:]\n" + tail
    }

    /** [level] trimmed and lower-cased when it is one of [LEVELS], otherwise [DEFAULT]. An unknown name is never passed on: the template raises on it. */
    fun normalize(level: String?): String {
        val v = level?.trim()?.lowercase().orEmpty()
        return if (v in LEVELS) v else DEFAULT
    }
}
