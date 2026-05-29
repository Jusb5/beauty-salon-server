package com.example.sk.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AuthTest {
    @Test
    fun hashPassword_isDeterministic() {
        assertEquals(hashPassword("1234"), hashPassword("1234"))
    }

    @Test
    fun hashPassword_differsForDifferentPasswords() {
        assertNotEquals(hashPassword("1234"), hashPassword("5678"))
    }
}
