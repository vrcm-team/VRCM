package io.github.vrcmteam.vrcm.core.extensions

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StringPrettyTest {
    @Test
    fun bracketsInsideStringValuesDoNotAffectIndentation() {
        val source = """{"bio":":) ]} a, b \") }","tags":["x","y"]}"""

        val pretty = source.pretty()

        assertEquals(Json.parseToJsonElement(source), Json.parseToJsonElement(pretty))
        assertTrue(pretty.endsWith("\n}"), pretty)
    }

    @Test
    fun unmatchedClosingBracketDoesNotThrow() {
        assertEquals("\n}\n}", "}}".pretty())
    }
}
