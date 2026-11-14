package com.moneylens.app.ui.components

import android.graphics.BitmapFactory
import android.graphics.Picture
import android.util.Base64
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.caverock.androidsvg.SVG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Bundled original Figma artwork. Never fetches a temporary asset URL at runtime. */
@Composable
fun FigmaAsset(file: String, modifier: Modifier = Modifier, tint: Color? = null) {
    val context = LocalContext.current
    if (file.endsWith(".png") || file.endsWith(".png.base64")) {
        val bitmap by produceState<android.graphics.Bitmap?>(null, file) {
            value = withContext(Dispatchers.IO) {
                context.assets.open("figma/$file").use { stream ->
                    if (file.endsWith(".base64")) {
                        val bytes = Base64.decode(stream.readBytes(), Base64.DEFAULT)
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    } else BitmapFactory.decodeStream(stream)
                }
            }
        }
        bitmap?.let { Image(it.asImageBitmap(), null, modifier, contentScale = ContentScale.Fit,
            colorFilter = tint?.let { color -> ColorFilter.tint(color) }) }
    } else {
        val picture by produceState<Picture?>(null, file) {
            value = withContext(Dispatchers.IO) {
                context.assets.open("figma/$file").use { SVG.getFromInputStream(it).renderToPicture() }
            }
        }
        Canvas(modifier) {
            picture?.let { art ->
                drawIntoCanvas { canvas ->
                    val native = canvas.nativeCanvas
                    val paint = tint?.let { color -> android.graphics.Paint().apply {
                        colorFilter = android.graphics.PorterDuffColorFilter(color.toArgb(), android.graphics.PorterDuff.Mode.SRC_IN)
                    } }
                    val checkpoint = if (paint == null) native.save()
                        else native.saveLayer(0f, 0f, size.width, size.height, paint)
                    // Scale the viewport as a whole; keep the original SVG document untouched.
                    val scale = minOf(size.width / art.width, size.height / art.height)
                    native.translate((size.width - art.width * scale) / 2, (size.height - art.height * scale) / 2)
                    native.scale(scale, scale)
                    native.drawPicture(art)
                    native.restoreToCount(checkpoint)
                }
            }
        }
    }
}
