package com.moneylens.app

import com.moneylens.app.data.auth.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class UnconfiguredAuthRepositoryTest {
    private val repository = UnconfiguredAuthRepository()

    @Test fun unavailableBackendNeverCreatesSessionOrReportsEmailSent() = runBlocking {
        assertTrue(repository.login("a@example.com", "12345678", true) is AuthResult.Failure)
        assertTrue(repository.register("An", "a@example.com", "12345678") is AuthResult.Failure)
        assertTrue(repository.requestPasswordReset("a@example.com") is PasswordResetRequestResult.Failure)
    }
}
