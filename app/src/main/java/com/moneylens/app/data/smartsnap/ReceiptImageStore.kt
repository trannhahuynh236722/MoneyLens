package com.moneylens.app.data.smartsnap

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.remote.ApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.File

/** Receipt images remain private to the signed-in account on both device and server. */
object ReceiptImageStore {
    suspend fun upload(owner: AuthSessionSnapshot, transactionId: Long, path: String): Boolean =
        withContext(Dispatchers.IO) {
            try {
                if (!owner.sameLogin(AuthSessionStore.snapshotOrNull())) return@withContext false
                val file = File(path)
                if (!file.isFile || file.length() !in 1..32_000_000) return@withContext false
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext false
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2400) sample *= 2
                val bitmap = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?: return@withContext false
                val bytes = try {
                    ByteArrayOutputStream().use { out ->
                        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out))
                        out.toByteArray()
                    }
                } finally { bitmap.recycle() }
                if (bytes.size > 8 * 1024 * 1024 || !owner.sameLogin(AuthSessionStore.snapshotOrNull())) return@withContext false
                ApiClient.receiptImageApi.put("Bearer ${owner.accessToken}", transactionId,
                    bytes.toRequestBody("image/jpeg".toMediaType())).isSuccessful &&
                    owner.sameLogin(AuthSessionStore.snapshotOrNull())
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { false }
        }

    suspend fun download(owner: AuthSessionSnapshot, transactionId: Long): Bitmap? = withContext(Dispatchers.IO) {
        try {
            if (!owner.sameLogin(AuthSessionStore.snapshotOrNull())) return@withContext null
            val response = ApiClient.receiptImageApi.get("Bearer ${owner.accessToken}", transactionId)
            val bytes = response.body()?.use { body ->
                if (body.contentLength() > 8 * 1024 * 1024) return@withContext null
                body.byteStream().readNBytes(8 * 1024 * 1024 + 1)
            } ?: return@withContext null
            if (bytes.size > 8 * 1024 * 1024 || !owner.sameLogin(AuthSessionStore.snapshotOrNull())) return@withContext null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 2 })
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
    }
}
