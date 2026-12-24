package com.moneylens.app.ui.screens.camera

import com.moneylens.app.buddy.BuddyTaskPhase
import com.moneylens.app.buddy.ui.BuddyTaskScreen
import com.moneylens.app.buddy.ui.BuddyTaskEffect

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.smartsnap.PrivateImageImportResult
import com.moneylens.app.data.smartsnap.SmartSnapPrivacyStorage
import com.moneylens.app.data.smartsnap.SmartSnapScanType
import com.moneylens.app.data.smartsnap.SnapDraftResult
import com.moneylens.app.ui.components.MoneyLensNotice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun CameraScreen(
    initialScanType: SmartSnapScanType = SmartSnapScanType.RECEIPT,
    onManualEntry: (() -> Unit)? = null,
    onRequestPermission: (() -> Unit)? = null,
    onOpenInbox: (() -> Unit)? = null,
    onReviewPhoto: ((String) -> Unit)? = null,
    onReviewSmartSnap: ((photoPath: String, scanType: SmartSnapScanType, draftUuid: String) -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var scanType by rememberSaveable(initialScanType) { mutableStateOf(initialScanType) }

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
    var captureFailed by remember { mutableStateOf(false) }

    var flashMode by remember { mutableIntStateOf(ImageCapture.FLASH_MODE_OFF) }
    var lensFacing by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
    val imageCapture = remember { ImageCapture.Builder().setFlashMode(flashMode).build() }

    var noticeMessage by remember { mutableStateOf<String?>(null) }

    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }

    val hasActivityResultOwner = LocalActivityResultRegistryOwner.current != null
    val photoPickerLauncher = if (hasActivityResultOwner) {
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia()
        ) { uri ->
            if (uri == null) {
                // User cancelled Photo Picker cleanly without altering drafts/transactions.
                return@rememberLauncherForActivityResult
            }
            scope.launch {
                val draftUuid = SnapDraftResult.newUuid()
                val accountKey = SnapDraftResult.resolveAccountKey(AuthSessionStore.snapshotOrNull())
                when (val imported = SmartSnapPrivacyStorage.importContentUriToPrivateDraft(
                    context = context,
                    uri = uri,
                    accountKey = accountKey,
                    draftUuid = draftUuid
                )) {
                    is PrivateImageImportResult.Success -> {
                        if (onReviewSmartSnap != null) {
                            onReviewSmartSnap(imported.privateFile.absolutePath, scanType, draftUuid)
                        } else if (onReviewPhoto != null) {
                            onReviewPhoto(imported.privateFile.absolutePath)
                        } else {
                            noticeMessage = "Không mở được màn xác nhận."
                        }
                    }
                    is PrivateImageImportResult.Failure -> {
                        noticeMessage = imported.reasonVi
                    }
                }
            }
        }
    } else null

    fun launchPhotoPicker() {
        val launcher = photoPickerLauncher
        if (launcher == null) {
            noticeMessage = "Không thể mở trình chọn ảnh trong ngữ cảnh hiện tại."
            return
        }
        runCatching {
            launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }.onFailure {
            noticeMessage = "Không thể mở thư viện ảnh trên thiết bị này."
        }
    }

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

    val isReceiptMode = scanType == SmartSnapScanType.RECEIPT
    BuddyTaskEffect(BuddyTaskScreen.CAMERA, when {
        isCapturing && isReceiptMode -> BuddyTaskPhase.RECEIPT_SCAN
        isCapturing -> BuddyTaskPhase.PRODUCT_SCAN
        cameraError != null || captureFailed -> BuddyTaskPhase.ERROR
        isInitializing -> BuddyTaskPhase.PROCESSING
        else -> null
    })

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0F1115))
    ) {
        when {
            // Unsupported / Permission Denied State (still offers Photo Picker & Manual Entry!)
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
                        text = "Bạn có thể chọn ảnh từ thư viện, mở Snap Inbox hoặc nhập giao dịch bằng tay.",
                        color = Color.White.copy(alpha = 0.68f),
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(22.dp))
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { launchPhotoPicker() },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("camera-pick-photo-fallback")
                        ) {
                            Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Chọn ảnh từ thư viện", fontWeight = FontWeight.Bold)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
                        if (onOpenInbox != null) {
                            TextButton(onClick = onOpenInbox) {
                                Text("Mở Snap Inbox", color = Color.White)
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

                // Viewfinder Framing Overlay
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = 96.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (isReceiptMode) "Hướng ống kính vào hóa đơn để chụp"
                            else "Hướng ống kính vào sản phẩm hoặc mã vạch",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.Black.copy(alpha = 0.5f))
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.86f)
                                .aspectRatio(if (isReceiptMode) 0.72f else 0.92f)
                                .clip(RoundedCornerShape(20.dp))
                                .border(2.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(20.dp))
                                .background(Color.Transparent)
                        )
                    }
                }

                // Top Bar Controls (Title, Mode Switcher, Flash, Switch Lens)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isReceiptMode) "Quét hóa đơn" else "Chụp sản phẩm",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (onOpenInbox != null) {
                                IconButton(
                                    onClick = onOpenInbox,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.45f))
                                        .testTag("camera-open-inbox")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Inbox,
                                        contentDescription = "Snap Inbox",
                                        tint = Color.White
                                    )
                                }
                            }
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
                                    .background(Color.Black.copy(alpha = 0.45f))
                            ) {
                                Icon(
                                    imageVector = when (flashMode) {
                                        ImageCapture.FLASH_MODE_ON -> Icons.Default.FlashOn
                                        ImageCapture.FLASH_MODE_AUTO -> Icons.Default.FlashAuto
                                        else -> Icons.Default.FlashOff
                                    },
                                    contentDescription = "Đèn Flash",
                                    tint = if (flashMode == ImageCapture.FLASH_MODE_OFF) Color.White.copy(alpha = 0.7f)
                                    else MaterialTheme.colorScheme.primary
                                )
                            }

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
                                    .background(Color.Black.copy(alpha = 0.45f))
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Cameraswitch,
                                    contentDescription = "Đổi Camera",
                                    tint = Color.White
                                )
                            }
                        }
                    }

                    // Mode Switcher Pill: Chụp sản phẩm | Quét hóa đơn
                    Row(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ScanModeChip(
                            label = "Quét hóa đơn",
                            selected = isReceiptMode,
                            testTag = "camera-mode-receipt",
                            onClick = { scanType = SmartSnapScanType.RECEIPT }
                        )
                        ScanModeChip(
                            label = "Chụp sản phẩm",
                            selected = !isReceiptMode,
                            testTag = "camera-mode-product",
                            onClick = { scanType = SmartSnapScanType.PRODUCT }
                        )
                    }
                }

                // Bottom Shutter + Photo Picker Controls
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 32.dp)
                        .padding(bottom = 90.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Photo Picker button (zero READ_MEDIA_IMAGES needed)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(enabled = !isCapturing) { launchPhotoPicker() }
                            .padding(8.dp)
                            .testTag("camera-photo-picker")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.55f))
                                .border(1.5.dp, Color.White.copy(alpha = 0.7f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PhotoLibrary,
                                contentDescription = "Chọn ảnh từ thư viện",
                                tint = Color.White
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("Thư viện", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }

                    // Shutter Button with Multi-tap Lock
                    Box(
                        modifier = Modifier
                            .size(76.dp)
                            .clip(CircleShape)
                            .border(4.dp, Color.White, CircleShape)
                            .background(if (isCapturing) Color.LightGray else Color.White.copy(alpha = 0.2f))
                            .semantics {
                                contentDescription = if (isReceiptMode) "Chụp hóa đơn" else "Chụp sản phẩm"
                            }
                            .clickable(enabled = !isCapturing) {
                                captureFailed = false
                                isCapturing = true
                                captureReceiptPhoto(
                                    context = context,
                                    imageCapture = imageCapture,
                                    onSuccess = { filePath ->
                                        isCapturing = false
                                        val draftId = SnapDraftResult.newUuid()
                                        when {
                                            onReviewSmartSnap != null -> onReviewSmartSnap(filePath, scanType, draftId)
                                            onReviewPhoto != null -> onReviewPhoto(filePath)
                                            else -> noticeMessage = "Không mở được màn xác nhận."
                                        }
                                    },
                                    onError = { err ->
                                        isCapturing = false
                                        captureFailed = true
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

                    // Manual entry shortcut
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(enabled = onManualEntry != null) { onManualEntry?.invoke() }
                            .padding(8.dp)
                            .testTag("camera-manual-entry")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.55f))
                                .border(1.5.dp, Color.White.copy(alpha = 0.7f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.EditNote,
                                contentDescription = "Nhập thủ công",
                                tint = Color.White
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("Nhập tay", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }


            }
        }
    }

    noticeMessage?.let { msg ->
        MoneyLensNotice(msg) { noticeMessage = null }
    }
}

@Composable
private fun ScanModeChip(
    label: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) Color.White else Color.Transparent,
        modifier = Modifier.testTag(testTag)
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) Color(0xFF1A1C1E) else Color.White.copy(alpha = 0.85f),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
        )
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
