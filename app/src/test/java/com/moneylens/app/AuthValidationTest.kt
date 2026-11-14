package com.moneylens.app

import com.moneylens.app.data.auth.AuthValidation
import org.junit.Assert.*
import org.junit.Test

class AuthValidationTest {
    @Test fun loginRejectsInvalidEmailAndBlankPassword() {
        assertNotNull(AuthValidation.login("not-email", "secret"))
        assertNotNull(AuthValidation.login("a@example.com", " "))
        assertNotNull(AuthValidation.login("a b@example.com", "secret"))
        assertNull(AuthValidation.login(" a@example.com ", "secret"))
    }
    @Test fun registrationRequiresNameAndMatchingLongEnoughPassword() {
        assertNotNull(AuthValidation.register(" ", "a@example.com", "12345678", "12345678"))
        assertNotNull(AuthValidation.register("An", "a@example.com", "1234567", "1234567"))
        assertNotNull(AuthValidation.register("An", "a@example.com", "12345678", "different"))
        assertNull(AuthValidation.register("An", "a@example.com", "12345678", "12345678"))
    }
    @Test fun resetValidatesEmailBeforeSending() {
        assertNotNull(AuthValidation.email(""))
        assertNotNull(AuthValidation.email("a@"))
        assertNull(AuthValidation.email("a+b@example.com"))
    }
}
