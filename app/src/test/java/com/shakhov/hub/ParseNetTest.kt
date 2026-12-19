package com.shakhov.hub

import org.junit.Assert.assertEquals
import org.junit.Test

class ParseNetTest {
    @Test fun formats() {
        assertEquals(11142.0 to 192, parseNet("Нетто за декабрь: 11 142 ₪ · 192 ч"))
        assertEquals(11142.0 to 192, parseNet("Нетто за декабрь: 11\u202f142 ₪ · 192 ч"))
        assertEquals(11142.0 to 192, parseNet("Нетто за декабрь: 11\u00a0142 ₪ · 192 ч"))
        assertEquals(11142.0 to 192, parseNet("Нетто за декабрь: 11,142 ₪ · 192 ч"))
        assertEquals(980.0 to 8, parseNet("Нетто за январь: 980 ₪ · 8 ч"))
        assertEquals(null to null, parseNet(""))
    }
}
