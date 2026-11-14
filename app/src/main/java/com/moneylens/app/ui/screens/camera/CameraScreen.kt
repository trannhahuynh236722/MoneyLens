package com.moneylens.app.ui.screens.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.moneylens.app.ui.components.MoneyLensNotice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun CameraScreen(
    onManualEntry: (() -> Unit)? = null,
    onRequestPermission: (() -> Unit)? = null,
    onReviewPhoto: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val hasCameraPermission = remember(context) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    }
    val hasCameraHardware = remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    }

    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var isInitializing by remember { mutableStateOf(true) }
    var isCapturing by remember { mutableStateOf(false) }

    var flashMode by remember { mutableIntStateOf(ImageCapture.FLASH_MODE_OFF) }
    var lensFacing by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
    val imageCapture = remember { ImageCapture.Builder().setFlashMode(flashMode).build() }

    var lastCapturedPath by remember { mutableStateOf<String?>(null) }
    var thumbnailBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var noticeMessage by remember { mutableStateOf<String?>(null) }

    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }

    // Synchronize flashMode on imageCapture
    LaunchedEffect(flashMode) {
        runCatching { imageCapture.flashMode = flashMode }
    }

    // Initialize Camera Provider
    LaunchedEffect(hasCameraHardware, hasCameraPermission) {
        if (!hasCameraHardware) {
            isInitializing = false
            cameraError = "Thiết bị không hỗ trợ Camera."
            return@LaunchedEffect
        }
        if (!hasCameraPermission) {
            isInitializing = false
            cameraError = "Chưa được cấp quyền truy cập Camera."
            return@LaunchedEffect
        }

        isInitializing = true
        cameraError = null

        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            try {
                cameraProvider = providerFuture.get()
                isInitializing = false
            } catch (e: Exception) {
                isInitializing = false
                cameraError = "Không thể kết nối Camera: ${e.localizedMessage ?: "Lỗi không xác định"}"
            }
        }, ContextCompat.getMainExecutor(context))
    }

    // Bind preview and capture to lifecycle cleanly without unbinding on every recomposition
    LaunchedEffect(cameraProvider, lifecycleOwner, lensFacing, previewViewRef) {
        val provider = cameraProvider ?: return@LaunchedEffect
        val previewView = previewViewRef ?: return@LaunchedEffect

        try {
            provider.unbindAll()
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }
            val cameraSelector = CameraSelector.Builder()
                .requireLensFacing(lensFacing)
                .build()

            if (!provider.hasCamera(cameraSelector)) {
                noticeMessage = "Ống kính này không khả dụng trên thiết bị."
                return@LaunchedEffect
            }

            val camera = provider.bindToLifecycle(
                lifecycleOwner,
                cameraSelector,
                preview,
                imageCapture
            )

            // Auto-fallback if flash unit is not supported on front/mock camera
            if (!camera.cameraInfo.hasFlashUnit() && flashMode != ImageCapture.FLASH_MODE_OFF) {
                flashMode = ImageCapture.FLASH_MODE_OFF
            }
        } catch (e: Exception) {
            cameraError = "Không khởi tạo được luồng xem Camera: ${e.localizedMessage}"
        }
    }

    // Unbind camera cleanly on disposal to prevent lifecycle detach crashes
    DisposableEffect(lifecycleOwner) {
        onDispose {
            runCatching { cameraProvider?.unbindAll() }
            previewViewRef = null
        }
    }

    // Cleanup camera when screen leaves composition
    DisposableEffect(lifecycleOwner) {
        onDispose {
            runCatching { cameraProvider?.unbindAll() }
        }
    }

    // Downsample & Decode thumbnail off main thread
    LaunchedEffect(lastCapturedPath) {
        val path = lastCapturedPath
        if (path == null) {
            thumbnailBitmap = null
            return@LaunchedEffect
        }
        thumbnailBitmap = withContext(Dispatchers.IO) {
            runCatching {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, options)
                val sampleSize = calculateInSampleSize(options, 128, 128)
                val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                BitmapFactory.decodeFile(path, decodeOptions)?.asImageBitmap()
            }.getOrNull()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0F1115))
    ) {
        when {
            // Unsupported / Error State
            cameraError != null -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.CameraEnhance,
                        contentDescription = "Lỗi Camera",
                        tint = Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.size(72.dp)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = cameraError ?: "Lỗi Camera",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Bạn vẫn có thể nhập thông tin giao dịch bằng tay.",
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(24.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (!hasCameraPermission && onRequestPermission != null) {
                            Button(
                                onClick = onRequestPermission,
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Cấp quyền Camera", fontWeight = FontWeight.Bold)
                            }
                        }
                        if (onManualEntry != null) {
                            OutlinedButton(
                                onClick = onManualEntry,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                            ) {
                                Text("Nhập tay")
                            }
                        }
                    }
                }
            }

            // Initializing State
            isInitializing -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Đang khởi tạo Camera…",
                        color = Color.White,
                        fontSize = 14.sp
                    )
                }
            }

            // Live Camera Preview
            cameraProvider != null -> {
                AndroidView(
                    factory = { ctx ->
                        PreviewView(ctx).apply {
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                            previewViewRef = this
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Viewfinder Framing Overlay (Figma Node 78:2354)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = 80.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Hướng ống kính vào hóa đơn để chụp",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.Black.copy(alpha = 0.5f))
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                        Spacer(modifier = Modifier.height(24.dp))
                        // Frame Box
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.88f)
                                .aspectRatio(0.72f)
                                .clip(RoundedCornerShape(20.dp))
                                .border(2.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(20.dp))
                                .background(Color.Transparent)
                        )
                    }
                }

                // Top Bar Controls (Flash, Switch Lens)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Quét hóa đơn",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        // Flash Toggle
                        IconButton(
                            onClick = {
                                flashMode = when (flashMode) {
                                    ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_ON
                                    ImageCapture.FLASH_MODE_ON -> ImageCapture.FLASH_MODE_AUTO
                                    else -> ImageCapture.FLASH_MODE_OFF
                                }
                            },
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.4f))
                        ) {
                            Icon(
                                imageVector = when (flashMode) {
                                    ImageCapture.FLASH_MODE_ON -> Icons.Default.FlashOn
                                    ImageCapture.FLASH_MODE_AUTO -> Icons.Default.FlashAuto
                                    else -> Icons.Default.FlashOff
                                },
                                contentDescription = "Đèn Flash",
                                tint = if (flashMode == ImageCapture.FLASH_MODE_OFF) Color.White.copy(alpha = 0.6f) else MaterialTheme.colorScheme.primary
                            )
                        }

                        // Lens Switch
                        IconButton(
                            onClick = {
                                lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                                    CameraSelector.LENS_FACING_FRONT
                                } else {
                                    CameraSelector.LENS_FACING_BACK
                                }
                            },
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.4f))
                        ) {
                            Icon(
                                imageVector = Icons.Default.Cameraswitch,
                                contentDescription = "Đổi Camera",
                                tint = Color.White
                            )
                        }
                    }
                }

                // Bottom Shutter Controls
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 90.dp),
                    contentAlignment = Alignment.Center
                ) {
                    // Shutter Button with Multi-tap Lock
                    Box(
                        modifier = Modifier
                            .size(76.dp)
                            .clip(CircleShape)
                            .border(4.dp, Color.White, CircleShape)
                            .background(if (isCapturing) Color.LightGray else Color.White.copy(alpha = 0.2f))
                            .semantics { contentDescription = "Chụp hóa đơn" }
                            .clickable(enabled = !isCapturing) {
                                isCapturing = true
                                // Clean up previous unkept temp photo if retaking
                                lastCapturedPath?.let { old ->
                                    runCatching { File(old).delete() }
                                }
                                captureReceiptPhoto(
                                    context = context,
                                    imageCapture = imageCapture,
                                    onSuccess = { filePath ->
                                        isCapturing = false
                                        lastCapturedPath = filePath
                                        noticeMessage = "Đã chụp hóa đơn thành công!"
                                    },
                                    onError = { err ->
                                        isCapturing = false
                                        noticeMessage = "Lỗi khi chụp ảnh: $err"
                                    }
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (isCapturing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(36.dp),
                                color = Color.White,
                                strokeWidth = 3.dp
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(60.dp)
                                    .clip(CircleShape)
                                    .background(Color.White)
                            )
                        }
                    }
                }

                // Captured Thumbnail Preview & Actions (Bottom Sheet Banner)
                AnimatedVisibility(
                    visible = lastCapturedPath != null,
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    lastCapturedPath?.let { path ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surface,
                            tonalElevation = 8.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                val bitmap = thumbnailBitmap
                                if (bitmap != null) {
                                    Image(
                                        bitmap = bitmap,
                                        contentDescription = "Ảnh đã chụp",
                                        modifier = Modifier
                                            .size(54.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                                        contentDescription = null,
                                        modifier = Modifier.size(36.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Đã lưu ảnh hóa đơn",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Ảnh lưu cục bộ. Chưa tạo giao dịch tự động.",
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TextButton(onClick = {
                                        runCatching { File(path).delete() }
                                        lastCapturedPath = null
                                    }) {
                                        Text("Chụp lại", fontSize = 11.sp)
                                    }
                                    if (onReviewPhoto != null) {
                                        Button(
                                            onClick = { onReviewPhoto(path) },
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                        ) {
                                            Text("Xem lại AI", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    noticeMessage?.let { msg ->
        MoneyLensNotice(msg) { noticeMessage = null }
    }
}

private fun calculateInSampleSize(options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int): Int {
    val height = options.outHeight
    val width = options.outWidth
    var inSampleSize = 1
    if (height > reqHeight || width > reqWidth) {
        val halfHeight = height / 2
        val halfWidth = width / 2
        while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
            inSampleSize *= 2
        }
    }
    return inSampleSize
}

private fun captureReceiptPhoto(
    context: Context,
    imageCapture: ImageCapture,
    onSuccess: (String) -> Unit,
    onError: (String) -> Unit
) {
    val receiptsDir = File(context.cacheDir, "receipts").apply { if (!exists()) mkdirs() }
    val photoFile = File(receiptsDir, "receipt_${System.currentTimeMillis()}.jpg")
    val outputOptions = ImageCapture.OutputFileOptions.Builder(photoFile).build()
    val executor = ContextCompat.getMainExecutor(context)

    imageCapture.takePicture(
        outputOptions,
        executor,
        object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                onSuccess(photoFile.absolutePath)
            }

            override fun onError(exception: ImageCaptureException) {
                onError(exception.localizedMessage ?: "Lỗi chụp ảnh")
            }
        }
    )
}
