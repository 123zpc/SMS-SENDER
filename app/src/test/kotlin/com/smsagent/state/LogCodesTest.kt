package com.smsagent.state

import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogCodesTest {

    @Test
    fun allLogCodesMatchPatternAndAreUnique() {
        val pattern = Regex("^[A-Z]\\d{3}$")
        val values = LogCodes::class.java.declaredFields
            .filter { field ->
                Modifier.isPublic(field.modifiers) &&
                    Modifier.isStatic(field.modifiers) &&
                    field.type == String::class.java
            }
            .map { field -> field.name to (field.get(null) as String) }

        assertTrue("Expected LogCodes to define constants", values.isNotEmpty())
        values.forEach { (name, code) ->
            assertTrue("LogCodes.$name='$code' does not match ^[A-Z]\\d{3}$", pattern.matches(code))
        }
        val uniqueCodes = values.map { it.second }.toSet()
        assertEquals("Duplicate log code detected in LogCodes", values.size, uniqueCodes.size)
    }
}
