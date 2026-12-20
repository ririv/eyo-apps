package com.ririv.infinity.floatingchat

private const val significand = """(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)"""
private val decimalInput = Regex("""[+-]?$significand(?:[eE][+-]?[0-9]+)?""")
private val decimalDraft = Regex("""[+-]?(?:$significand(?:[eE][+-]?[0-9]*)?|\.)?""")

// 保留可继续编辑的草稿；拒绝整次非法编辑，不把粘贴内容截成另一个数字。
internal fun FloatingField.Text.allowsEdit(value: String): Boolean =
    style !is FloatingField.Style.Numeric || decimalDraft.matches(value.trim())

internal fun FloatingField.Style.Numeric.hasInvalidValue(value: String): Boolean {
    val input = value.trim()
    if (input.isEmpty()) return false
    if (!decimalInput.matches(input)) return true
    val number = input.toDoubleOrNull() ?: return true
    return !number.isFinite() || (kind == FloatingField.Style.Numeric.Kind.INTEGER && number % 1 != 0.0)
}

internal fun FloatingField.isComplete(text: String?, choices: Set<String>?) = when (this) {
    is FloatingField.Text -> accepts(text ?: initial)
    is FloatingField.Choice -> !required || !choices.isNullOrEmpty()
    is FloatingField.Multiple -> !required || !choices.isNullOrEmpty()
    is FloatingField.Toggle -> true
}

private fun FloatingField.Text.accepts(value: String): Boolean {
    if (required == FloatingField.Required.NONEMPTY && value.isEmpty()) return false
    if (required == FloatingField.Required.NONBLANK && value.isBlank()) return false
    return style !is FloatingField.Style.Numeric || !style.hasInvalidValue(value)
}
