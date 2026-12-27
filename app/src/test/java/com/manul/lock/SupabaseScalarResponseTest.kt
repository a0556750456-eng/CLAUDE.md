package com.manul.lock

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SupabaseScalarResponseTest {
    @Test
    fun numericDeviceCodeRpcReturnsBareDigits() {
        val result = parseSupabaseResponseBody("\"12345678901234567890\"")
        assertEquals("12345678901234567890", result)
        assertTrue((result as String).length == 20 && result.all(Char::isDigit))
    }

    @Test
    fun resolvedDeviceIdRpcReturnsBareId() {
        assertEquals("device-abc", parseSupabaseResponseBody("\"device-abc\""))
    }

    @Test
    fun deleteStatusRpcReturnsBareStatus() {
        assertEquals("DELETED", parseSupabaseResponseBody("\"DELETED\""))
        assertEquals("OTHER_ACCOUNT", parseSupabaseResponseBody(" \"OTHER_ACCOUNT\" "))
    }

    @Test
    fun booleanAndJsonBodiesStillParse() {
        assertEquals("true", parseSupabaseResponseBody("true"))
        assertTrue(parseSupabaseResponseBody("[{\"a\":1}]") is JSONArray)
        assertTrue(parseSupabaseResponseBody("{\"a\":1}") is JSONObject)
        assertTrue(parseSupabaseResponseBody("") is JSONObject)
    }
}
