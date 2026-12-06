package com.tolstiy.tikailo

object PhoneActions {
    private val actionRegex = Regex("""\[\[action:([a-z_]+)(?::(.*?))?\]\]""", RegexOption.IGNORE_CASE)

    fun extract(text: String): List<Pair<String, String>> {
        return actionRegex.findAll(text).map { m ->
            val type = m.groupValues[1].lowercase().trim()
            val value = m.groupValues.getOrNull(2)?.trim().orEmpty()
            type to value
        }.toList()
    }

    fun stripActions(text: String): String {
        return text.replace(actionRegex, "").trim()
    }

    fun execute(type: String, value: String): String {
        return when (type) {
            "tap_text" -> PhoneControlService.tapText(value)
            "tap" -> {
                val parts = value.split(",", " ").filter { it.isNotBlank() }
                val x = parts.getOrNull(0)?.toFloatOrNull()
                val y = parts.getOrNull(1)?.toFloatOrNull()
                if (x == null || y == null) "Неверные координаты: $value"
                else if (PhoneControlService.tapPoint(x, y)) "Нажал по ($x,$y)" else "Не удалось нажать по ($x,$y)"
            }
            "scroll_down" -> PhoneControlService.scrollDown()
            "scroll_up" -> PhoneControlService.scrollUp()
            "back" -> PhoneControlService.back()
            "home" -> PhoneControlService.home()
            "recents" -> PhoneControlService.recents()
            "notifications" -> PhoneControlService.notifications()
            "input" -> PhoneControlService.inputText(value)
            "read_screen" -> PhoneControlService.getScreenText()
            else -> "Неизвестное действие: $type"
        }
    }

    fun instructions(): String = """
Ты можешь управлять телефоном пользователя, если включён сервис специальных возможностей.
Когда нужно выполнить действие на телефоне, добавь в ответ команды в формате:
[[action:tap_text:Текст кнопки]]
[[action:tap:500,800]]
[[action:scroll_down]]
[[action:scroll_up]]
[[action:back]]
[[action:home]]
[[action:recents]]
[[action:notifications]]
[[action:input:текст для ввода]]
[[action:read_screen]]

Правила:
- Используй действия только когда пользователь просит что-то сделать на телефоне.
- Можно использовать несколько действий подряд.
- Для нажатия по тексту предпочитай tap_text.
- Перед действиями можно кратко объяснить, что делаешь.
- Если нужно понять что на экране, попроси пользователя дать команду "прочитай экран" или используй [[action:read_screen]].
""".trim()
}
