package com.bigmoe.onedge.tools

import org.json.JSONObject

/** Name of the hidden tool that returns the exact fields of one Native UI variant. */
const val UI_HELP_NAME = "ui_help"

/**
 * One Native UI variant: its name (the `type` of the block), a few words on when to use it, and its OWN prompt, the exact
 * fields and one tiny example. Only [indexNote] (a few words, or just the name) goes into the system prompt, in the index below; [prompt] reaches the model when it
 * asks for it with ui_help, so a chat that never draws a card pays for the index only.
 */
class NativeUiVariant(
    val id: String, val summary: String, val fields: String, val example: String, val limits: String = "",
    /** Two or three words after the name in the system-prompt index; empty when the name says it all. */
    val indexNote: String = ""
) {
    /** The variant's own prompt, as the result of ui_help. */
    val prompt: String
        get() = "bmoe-ui variant \"$id\" - $summary.\nFields: $fields\n" +
            (if (limits.isNotBlank()) "Limits: $limits\n" else "") +
            "Example:\n```bmoe-ui\n$example\n```"
}

object NativeUiVariants {
    // Fields common to every variant: title (required), description, badges, actions. They are in the index line, not repeated here.
    val ALL: List<NativeUiVariant> = listOf(
        NativeUiVariant(
            "dashboard", "key numbers and bars at a glance",
            "\"metrics\":[{\"label\",\"value\",\"detail\"}], \"bars\":[{\"label\",\"value\":0-100,\"valueLabel\"}], \"badges\":[{\"label\",\"tone\":success|warning|danger|info|neutral}]",
            "{\"type\":\"dashboard\",\"title\":\"Server health\",\"metrics\":[{\"label\":\"Uptime\",\"value\":\"99.9%\",\"detail\":\"30 days\"}],\"bars\":[{\"label\":\"CPU\",\"value\":42,\"valueLabel\":\"42%\"}]}",
            "8 metrics, 10 bars, 12 badges",
            indexNote = "key numbers"
        ),
        NativeUiVariant(
            "comparison", "X versus Y, row by row",
            "\"comparison\":{\"leftTitle\",\"rightTitle\",\"rows\":[{\"label\",\"left\",\"right\",\"highlight\":false}]}",
            "{\"type\":\"comparison\",\"title\":\"Cats vs Dogs\",\"comparison\":{\"leftTitle\":\"Cats\",\"rightTitle\":\"Dogs\",\"rows\":[{\"label\":\"Care\",\"left\":\"Low\",\"right\":\"High\"}]}}",
            "12 rows",
            indexNote = "X vs Y"
        ),
        NativeUiVariant(
            "table", "rows and columns of data",
            "\"table\":{\"columns\":[\"..\"],\"rows\":[[\"..\"]]} (each row has one cell per column)",
            "{\"type\":\"table\",\"title\":\"Planets\",\"table\":{\"columns\":[\"Planet\",\"Moons\"],\"rows\":[[\"Earth\",\"1\"],[\"Mars\",\"2\"]]}}",
            "6 columns, 20 rows"
        ),
        NativeUiVariant(
            "chart", "bars with a 0-100 value each",
            "\"bars\":[{\"label\",\"value\":0-100,\"valueLabel\"}]",
            "{\"type\":\"chart\",\"title\":\"Votes\",\"bars\":[{\"label\":\"Yes\",\"value\":64,\"valueLabel\":\"64%\"},{\"label\":\"No\",\"value\":36,\"valueLabel\":\"36%\"}]}",
            "10 bars; say when values are estimates",
            indexNote = "bars 0-100"
        ),
        NativeUiVariant(
            "steps", "numbered how-to steps",
            "\"steps\":[{\"title\",\"detail\",\"done\":false}]",
            "{\"type\":\"steps\",\"title\":\"Make tea\",\"steps\":[{\"title\":\"Boil water\",\"detail\":\"About 95 C\"},{\"title\":\"Steep\",\"detail\":\"3 minutes\"}]}",
            "12 steps"
        ),
        NativeUiVariant(
            "checklist", "items the user can tick off",
            "\"checklist\":[{\"text\",\"done\":false}]",
            "{\"type\":\"checklist\",\"title\":\"Packing\",\"checklist\":[{\"text\":\"Passport\"},{\"text\":\"Charger\",\"done\":true}]}",
            "16 items",
            indexNote = "tickable items"
        ),
        NativeUiVariant(
            "quiz", "one question; tapping an option shows if it is right",
            "\"quiz\":{\"question\",\"options\":[\"..\"],\"answer\":index of the right option from 0,\"explanation\"}",
            "{\"type\":\"quiz\",\"title\":\"Quick quiz\",\"quiz\":{\"question\":\"Capital of France?\",\"options\":[\"Lyon\",\"Paris\",\"Nice\"],\"answer\":1,\"explanation\":\"Paris is the capital.\"}}",
            "6 options",
            indexNote = "one question"
        ),
        NativeUiVariant(
            "proscons", "advantages against drawbacks",
            "\"proscons\":{\"pros\":[\"..\"],\"cons\":[\"..\"]}",
            "{\"type\":\"proscons\",\"title\":\"Electric car\",\"proscons\":{\"pros\":[\"Quiet\",\"Cheap to run\"],\"cons\":[\"Charging time\"]}}",
            "8 per side",
            indexNote = "pros vs cons"
        ),
        NativeUiVariant(
            "faq", "questions with answers that expand",
            "\"faq\":[{\"q\",\"a\"}]",
            "{\"type\":\"faq\",\"title\":\"Returns\",\"faq\":[{\"q\":\"How long do I have?\",\"a\":\"30 days.\"}]}",
            "10 entries"
        ),
        NativeUiVariant(
            "facts", "label and value pairs about one thing",
            "\"facts\":[{\"label\",\"value\"}]",
            "{\"type\":\"facts\",\"title\":\"Mount Everest\",\"facts\":[{\"label\":\"Height\",\"value\":\"8,849 m\"},{\"label\":\"First climbed\",\"value\":\"1953\"}]}",
            "16 facts",
            indexNote = "label: value"
        ),
        NativeUiVariant(
            "callouts", "notes, tips and warnings",
            "\"callouts\":[{\"tone\":info|success|warning|danger,\"title\",\"text\"}]",
            "{\"type\":\"callouts\",\"title\":\"Before you start\",\"callouts\":[{\"tone\":\"warning\",\"title\":\"Back up\",\"text\":\"This erases the disk.\"}]}",
            "8 callouts",
            indexNote = "notes, warnings"
        ),
        NativeUiVariant(
            "ratings", "items scored from 0 to 5 stars",
            "\"ratings\":[{\"label\",\"score\":0-5,\"note\"}]",
            "{\"type\":\"ratings\",\"title\":\"Laptops\",\"ratings\":[{\"label\":\"Battery\",\"score\":4.5,\"note\":\"All day\"}]}",
            "10 ratings"
        ),
        NativeUiVariant(
            "board", "columns of cards, like a kanban board",
            "\"board\":[{\"title\":\"column\",\"items\":[\"card text\"]}]",
            "{\"type\":\"board\",\"title\":\"Sprint\",\"board\":[{\"title\":\"To do\",\"items\":[\"Login page\"]},{\"title\":\"Done\",\"items\":[\"Setup\"]}]}",
            "5 columns, 8 cards each",
            indexNote = "kanban columns"
        ),
        NativeUiVariant(
            "timeline", "events in order, with a status",
            "\"timeline\":[{\"time\",\"title\",\"detail\",\"status\":done|current|upcoming}]",
            "{\"type\":\"timeline\",\"title\":\"Launch\",\"timeline\":[{\"time\":\"May\",\"title\":\"Beta\",\"status\":\"done\"},{\"time\":\"Jun\",\"title\":\"Release\",\"status\":\"upcoming\"}]}",
            "12 events"
        ),
        NativeUiVariant(
            "slides", "pages the user flips through",
            "\"slides\":[{\"title\",\"subtitle\",\"body\",\"metricLabel\",\"metricValue\"}]",
            "{\"type\":\"slides\",\"title\":\"Plan\",\"slides\":[{\"title\":\"Goal\",\"body\":\"Ship in June.\"}]}",
            "8 slides"
        ),
        NativeUiVariant(
            "cards", "options the user picks between",
            "\"cards\":[{\"title\",\"subtitle\",\"body\"}]",
            "{\"type\":\"cards\",\"title\":\"Pick a plan\",\"cards\":[{\"title\":\"Basic\",\"subtitle\":\"Free\",\"body\":\"For one user.\"}]}",
            "8 cards",
            indexNote = "pick one"
        ),
        NativeUiVariant(
            "list", "a bulleted or numbered list with details",
            "\"lists\":[{\"title\",\"style\":bullet|ordered,\"items\":[{\"title\",\"detail\"}]}]",
            "{\"type\":\"list\",\"title\":\"Ideas\",\"lists\":[{\"title\":\"Weekend\",\"style\":\"bullet\",\"items\":[{\"title\":\"Hike\",\"detail\":\"Easy trail\"}]}]}",
            "5 lists, 12 items each",
            indexNote = "bullets with details"
        ),
        NativeUiVariant(
            "choices", "buttons that send a prompt back when tapped",
            "\"actions\":[{\"label\",\"prompt\"}] (the prompt is sent as the user's next message)",
            "{\"type\":\"choices\",\"title\":\"What next?\",\"actions\":[{\"label\":\"Show an example\",\"prompt\":\"Show me an example\"}]}",
            "6 actions",
            indexNote = "tap-to-send buttons"
        ),
        NativeUiVariant(
            "rich", "a mix of the above in one card",
            "any of the fields of the other variants, together: metrics, bars, badges, comparison, table, steps, checklist, proscons, faq, facts, callouts, ratings, board, timeline, slides, cards, lists, sections, actions",
            "{\"type\":\"rich\",\"title\":\"Overview\",\"metrics\":[{\"label\":\"Users\",\"value\":\"1.2k\"}],\"steps\":[{\"title\":\"Sign up\"}]}",
            "the limits of each field",
            indexNote = "a mix"
        ),
    )

    val IDS: Set<String> = ALL.map { it.id }.toSet()

    fun find(name: String): NativeUiVariant? {
        val n = name.trim().lowercase()
        // Old and loose names models use.
        val alias = when (n) {
            "compare", "versus", "vs" -> "comparison"
            "pros_cons", "pros-cons", "pros and cons" -> "proscons"
            "kanban" -> "board"
            "stats", "metrics" -> "dashboard"
            "todo", "tasks" -> "checklist"
            "notes", "alerts" -> "callouts"
            "stars" -> "ratings"
            else -> n
        }
        return ALL.firstOrNull { it.id == alias }
    }

    /**
     * The Native UI part of the system prompt: just the variant names with a few words each. It is part of the cached prefix,
     * so it never changes per message and stays small; the shape of a variant arrives with ui_help.
     */
    val INDEX: String = buildString {
        append("Native UI cards are ON. When the answer is naturally visual, write one short sentence and then ONE fenced ```bmoe-ui block: ")
        append("compact JSON whose \"type\" is the variant, with a required \"title\". ")
        append("For normal chat, explanations, code and maths answer in plain text with no block.\n")
        append("Variants: ")
        append(ALL.joinToString("; ") { if (it.indexNote.isBlank()) it.id else "${it.id} (${it.indexNote})" })
        append(".\nBefore you write a variant you have not used in this chat, call $UI_HELP_NAME with its name: the result gives its exact fields. ")
        append("Never use HTML or JavaScript, never invent measurements (label estimates), and never say you cannot make visuals.")
    }
}

/** The hidden ui_help tool: returns the prompt of the Native UI variants asked for. */
class UiHelpTool : Tool {
    override val name = UI_HELP_NAME
    override val description = "Get the exact fields of a Native UI variant before you write it."
    override val parametersSchema: JSONObject = toolSchema(
        listOf(Triple("variant", "string", "Variant name, or several separated by commas")),
        listOf("variant")
    )
    override val category = ToolCategory.ROUTING

    override fun describe(arguments: JSONObject): String = "Reading the card guide: " + arguments.optString("variant").trim().take(40)

    override suspend fun execute(arguments: JSONObject): String {
        val names = arguments.optString("variant").split(',', ' ', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (names.isEmpty()) return "Error: say which variant. Variants: ${NativeUiVariants.IDS.joinToString(", ")}."
        val found = LinkedHashMap<String, NativeUiVariant>()
        val unknown = ArrayList<String>()
        for (n in names) NativeUiVariants.find(n)?.let { found[it.id] = it } ?: unknown.add(n)
        if (found.isEmpty()) return "Error: no variant named ${unknown.joinToString(", ")}. Variants: ${NativeUiVariants.IDS.joinToString(", ")}."
        val b = StringBuilder()
        found.values.take(3).forEach { b.append(it.prompt).append("\n\n") }
        b.append("Write the block now: one short sentence, then the fenced bmoe-ui block.")
        if (unknown.isNotEmpty()) b.append("\nNo variant named ${unknown.joinToString(", ")}.")
        return b.toString()
    }
}
