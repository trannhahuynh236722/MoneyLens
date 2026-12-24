package com.moneylens.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.remote.smartsnap.HybridAnalyzeRequestDto
import com.moneylens.app.data.remote.smartsnap.HybridAnalyzeResponseDto
import com.moneylens.app.data.remote.smartsnap.SmartSnapHybridApi
import com.moneylens.app.data.smartsnap.CloudConsentAttestation
import com.moneylens.app.data.smartsnap.CloudImageCropPreparer
import com.moneylens.app.data.smartsnap.CropRegionNormalized
import com.moneylens.app.data.smartsnap.HybridCloudAnalysisRepository
import com.moneylens.app.data.smartsnap.HybridCloudOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import java.io.File

class Gate3dHybridPreflightTest {
    private class PausedApi : SmartSnapHybridApi {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var posts = 0
            private set

        override suspend fun getHybridStatus(authorization: String) = error("Unexpected status request")

        override suspend fun analyzeHybrid(
            authorization: String,
            idempotencyKey: String,
            request: HybridAnalyzeRequestDto
        ): Response<HybridAnalyzeResponseDto> {
            posts++
            entered.complete(Unit)
            release.await()
            return Response.error(503, "{}".toResponseBody())
        }
    }

    private fun session(user: String, loginId: Long) =
        AuthSessionSnapshot("qa-test-token", user, Long.MAX_VALUE, loginId = loginId)

    private fun consent(hash: String? = null) = CloudConsentAttestation(
        cloudConsentAccepted = true,
        age18Confirmed = true,
        cropPreviewConfirmed = true,
        privacyNoticeAcknowledged = true,
        regionNotEeaUkChConfirmed = true,
        trainingConsentIncluded = false,
        cropSha256 = hash
    )

    @Test
    fun cancellationDuringDispatchDoesNotPostAgain() = runBlocking {
        val api = PausedApi()
        val owner = session("101", 1)
        val repository = HybridCloudAnalysisRepository(api) { owner }
        val dispatch = async {
            repository.analyzeCroppedProduct("cWEtY3JvcA==", null, null, consent())
        }
        withTimeout(5000) { api.entered.await() }
        dispatch.cancelAndJoin()
        api.release.complete(Unit)
        assertTrue(dispatch.isCancelled)
        assertEquals(1, api.posts)
    }

    @Test
    fun accountChangeDuringDispatchDropsPreviousResult() = runBlocking {
        val api = PausedApi()
        var current = session("101", 1)
        val repository = HybridCloudAnalysisRepository(api) { current }
        val dispatch = async {
            repository.analyzeCroppedProduct("cWEtY3JvcA==", null, null, consent())
        }
        withTimeout(5000) { api.entered.await() }
        current = session("202", 2)
        api.release.complete(Unit)
        assertEquals(HybridCloudOutcome.SessionChanged, withTimeout(5000) { dispatch.await() })
        assertEquals(1, api.posts)
    }

    @Test
    fun changedRoiCannotReuseConsentWhileEarlierDispatchWaits() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File.createTempFile("gate3d-roi", ".png", context.cacheDir)
        val bitmap = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        canvas.drawColor(Color.RED)
        canvas.drawRect(100f, 0f, 200f, 100f, android.graphics.Paint().apply { color = Color.BLUE })
        source.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        try {
            val first = CloudImageCropPreparer.prepareCroppedProductJpeg(
                source.path, CropRegionNormalized(0f, 0f, .5f, 1f)
            ).getOrThrow()
            val changed = CloudImageCropPreparer.prepareCroppedProductJpeg(
                source.path, CropRegionNormalized(.5f, 0f, 1f, 1f)
            ).getOrThrow()
            try {
                assertNotEquals(first.cropSha256, changed.cropSha256)
                val api = PausedApi()
                val owner = session("101", 1)
                val repository = HybridCloudAnalysisRepository(api) { owner }
                val previous = async {
                    repository.analyzeCroppedProduct(first.base64Jpeg, null, null, consent(first.cropSha256))
                }
                try {
                    withTimeout(5000) { api.entered.await() }
                    val result = repository.analyzeCroppedProduct(
                        changed.base64Jpeg, null, null, consent(first.cropSha256)
                    )
                    assertEquals("CROP_CONSENT_HASH_MISMATCH",
                        (result as HybridCloudOutcome.ConsentOrPrivacyBlocked).code)
                    assertEquals(1, api.posts)
                } finally {
                    previous.cancelAndJoin()
                }
            } finally {
                first.previewBitmap.recycle()
                changed.previewBitmap.recycle()
            }
        } finally {
            source.delete()
        }
    }
}
