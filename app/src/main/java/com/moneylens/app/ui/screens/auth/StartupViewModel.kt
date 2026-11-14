package com.moneylens.app.ui.screens.auth

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.moneylens.app.data.OnboardingPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class StartupViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = OnboardingPreferences(application)
    var nextRoute by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var saving by mutableStateOf(false)
        private set
    init {
        viewModelScope.launch {
            delay(900)
            nextRoute = if (preferences.isCompleted()) "home" else "onboarding/0"
        }
    }
    fun complete(onSaved: () -> Unit) {
        if (saving) return
        saving = true
        viewModelScope.launch {
            try {
                preferences.complete()
                onSaved()
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: Exception) {
                message = "Không thể lưu trạng thái giới thiệu. Vui lòng thử lại."
            } finally { saving = false }
        }
    }
    fun dismiss() { message = null }
}
