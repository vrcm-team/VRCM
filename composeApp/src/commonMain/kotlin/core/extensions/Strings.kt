package io.github.vrcmteam.vrcm.core.extensions

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime

fun String.capitalizeFirst() = this.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }


fun CharSequence.isDigitsOnly(): Boolean = this.all{ char -> char.isDigit() }

fun String.omission(maxLength: Int)= this.takeIf { it.length < maxLength }
    ?: "${this.substring(0,maxLength)}..."

@OptIn(ExperimentalTime::class)
fun String.toLocalDateTime() =
    runCatching {  Instant.parse(this).toLocalDateTime(TimeZone.currentSystemDefault())}
        .getOrNull()
@OptIn(ExperimentalTime::class)
fun String.toLocalDate() =
    runCatching {  Instant.parse(this).toLocalDateTime(TimeZone.currentSystemDefault()).date }
        .getOrNull()

/** 给 JSON 文本加换行和缩进；字符串值里的括号、逗号和空格原样保留。 */
fun String.pretty() = this.let { string ->
    var indentLevel = 0
    val indentWidth = 4
    fun padding() = "".padStart(indentLevel * indentWidth)
    buildString {
        var ignoreSpace = false
        var inString = false
        var escaped = false
        string.forEach { char ->
            if (inString) {
                append(char)
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
                return@forEach
            }
            when (char) {
                '"' -> {
                    inString = true
                    ignoreSpace = false
                    append(char)
                }

                '(', '[', '{' -> {
                    indentLevel++
                    appendLine(char)
                    append(padding())
                }

                ')', ']', '}' -> {
                    // 响应正文不一定是完整的 JSON，多出来的右括号不能让缩进变成负数
                    indentLevel = (indentLevel - 1).coerceAtLeast(0)
                    appendLine()
                    append(padding())
                    append(char)
                }

                ',' -> {
                    appendLine(char)
                    append(padding())
                    ignoreSpace = true
                }
                ' ' -> {
                    if (!ignoreSpace) append(char)
                    ignoreSpace = false
                }

                else -> append(char)
            }
        }
    }
}