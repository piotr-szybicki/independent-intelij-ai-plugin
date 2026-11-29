package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentTool
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.intellij.openapi.project.Project

class AskTool(
    @Suppress("UNUSED_PARAMETER") project: Project,
) : AICodingAgentTool {
    override val name = "ask"
    override val description = "Ask the user a question and wait for a suggested or custom answer."
    override val inputSchema =
        JsonObject().apply {
            addProperty("type", "object")
            add(
                "properties",
                JsonObject().apply {
                    add("question", JsonObject().apply { addProperty("type", "string") })
                    add(
                        "answers",
                        JsonObject().apply {
                            addProperty("type", "array")
                            addProperty("minItems", 1)
                            add("items", JsonObject().apply { addProperty("type", "string") })
                        },
                    )
                },
            )
            add(
                "required",
                JsonArray().apply {
                    add("question")
                    add("answers")
                },
            )
        }

    @Volatile
    private var presenter: ((String, List<String>) -> String?)? = null

    fun bind(presenter: (String, List<String>) -> String?) {
        this.presenter = presenter
    }

    override fun execute(input: JsonObject): String {
        val showQuestion = presenter ?: return "Error: no conversation is available to ask the user."
        return ask(input, showQuestion)
    }
}

internal fun ask(
    input: JsonObject,
    choose: (String, List<String>) -> String?,
): String {
    val question = input.get("question")
    if (question == null || !question.isJsonPrimitive || !question.asJsonPrimitive.isString) {
        return "Error: 'question' must be a non-empty string"
    }
    if (question.asString.isBlank()) {
        return "Error: 'question' must be a non-empty string"
    }
    val answers = input.get("answers")
    if (answers == null || !answers.isJsonArray || answers.asJsonArray.size() == 0) {
        return "Error: 'answers' must be a non-empty array of non-empty strings"
    }
    if (answers.asJsonArray.any { !it.isJsonPrimitive || !it.asJsonPrimitive.isString || it.asString.isBlank() }) {
        return "Error: 'answers' must be a non-empty array of non-empty strings"
    }
    return choose(question.asString, answers.asJsonArray.map { it.asString }) ?: "The user cancelled without answering."
}
