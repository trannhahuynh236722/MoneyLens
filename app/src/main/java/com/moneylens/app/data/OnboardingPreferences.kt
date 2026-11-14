package com.moneylens.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Separate from the transaction store: onboarding never reads or rewrites financial data. */
class OnboardingPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("moneylens_onboarding", Context.MODE_PRIVATE)
    suspend fun isCompleted(): Boolean = withContext(Dispatchers.IO) {
        preferences.getBoolean("completed_v1", false)
    }
    suspend fun complete() = withContext(Dispatchers.IO) {
        check(preferences.edit().putBoolean("completed_v1", true).commit()) { "Không thể lưu trạng thái giới thiệu." }
    }
}
