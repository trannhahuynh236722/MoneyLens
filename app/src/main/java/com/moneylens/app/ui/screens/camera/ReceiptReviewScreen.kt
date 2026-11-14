package com.moneylens.app.ui.screens.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.*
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.data.ocr.ReceiptOcrEngine
import com.moneylens.app.data.ocr.ReceiptOcrResult
import com.moneylens.app.ui.components.MoneyLensBackground
import com.moneylens.app.ui.components.MoneyLensNotice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ReceiptReviewScreen(
    photoPath: String,
    onBack: () -> Unit,
    onRetake: () -> Unit,
    onConfirmDraft: ((ReceiptOcrResult) -> Unit)? = null
) {
    val context = LocalContext.current

    var rotationDegrees by remember { mutableFloatStateOf(0f) }
    var isProcessing by remember { mutableStateOf(true) }
    var ocrResult by remember { mutableStateOf<ReceiptOcrResult?>(null) }
    var showRawText by remember { mutableStateOf(false) }
    var noticeMessage by remember { mutableStateOf<String?>(null) }

    // Editable draft fields
    var editedAmount by remember { mutableStateOf("") }
    var editedMerchant by remember { mutableStateOf("") }
    var editedDate by remember { mutableStateOf("") }
    var editedNote by remember { mutableStateOf("") }

    // User manual modification protection flags
    var userEditedAmount by rememberSaveable { mutableStateOf(false) }
    var userEditedMerchant by rememberSaveable { mutableStateOf(false) }
    var userEditedDate by rememberSaveable { mutableStateOf(false) }
    var userEditedNote by rememberSaveable { mutableStateOf(false) }

    // Load and decode image preview
    val bitmapState = remember(photoPath, rotationDegrees) {
        mutableStateOf<ImageBitmap?>(null)
    }

    LaunchedEffect(photoPath, rotationDegrees) {
        bitmapState.value = withContext(Dispatchers.IO) {
            runCatching {
                val file = File(photoPath)
                if (!file.exists()) return@runCatching null
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                val src = BitmapFactory.decodeFile(photoPath, opts) ?: return@runCatching null
                if (rotationDegrees != 0f) {
                    val matrix = Matrix().apply { postRotate(rotationDegrees) }
                    Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true).asImageBitmap()
                } else {
                    src.asImageBitmap()
                }
            }.getOrNull()
        }
    }

    // Run ML Kit Text Recognition on photo with rotation angle
    LaunchedEffect(photoPath, rotationDegrees) {
        isProcessing = true
        val result = ReceiptOcrEngine.processReceiptImage(context, photoPath, rotationDegrees)
        ocrResult = result
        isProcessing = false

        // Only populate fields that user has NOT manually edited!
        if (!userEditedAmount) editedAmount = result.amount?.toString() ?: ""
        if (!userEditedMerchant) editedMerchant = result.merchant.orEmpty()
        if (!userEditedDate) editedDate = result.date.orEmpty()
        if (!userEditedNote) editedNote = result.note.orEmpty()
    }

    MoneyLensBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Quay lại"
                    )
                }
                Text(
                    text = "Xem lại hóa đơn",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onRetake) {
                    Text("Chụp lại", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Image Preview Box
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Box(contentAlignment = Alignment.Center) {
                    val bitmap = bitmapState.value
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = "Ảnh hóa đơn",
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(20.dp))
                        )
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                                contentDescription = null,
                                modifier = Modifier.size(48.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Đang tải ảnh…",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Rotate Action Button Overlay
                    IconButton(
                        onClick = { rotationDegrees = (rotationDegrees + 90f) % 360f },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(12.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.5f))
                    ) {
                        Icon(
                            imageVector = Icons.Default.RotateRight,
                            contentDescription = "Xoay ảnh",
                            tint = Color.White
                        )
                    }
                }
            }

            // AI OCR Status & Results Card (Figma Node 78:2593)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Kết quả AI bóc tách",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        // Confidence Status Badge
                        val result = ocrResult
                        val badgeColor = when {
                            isProcessing -> MaterialTheme.colorScheme.secondaryContainer
                            result?.confidenceLabel == "Tin cậy cao" -> Color(0xFFE5F5ED)
                            else -> Color(0xFFFCEDCD)
                        }
                        val badgeTextColor = when {
                            isProcessing -> MaterialTheme.colorScheme.onSecondaryContainer
                            result?.confidenceLabel == "Tin cậy cao" -> Color(0xFF1B6B40)
                            else -> Color(0xFF8A5400)
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = badgeColor
                        ) {
                            Text(
                                text = if (isProcessing) "Đang bóc tách…" else (result?.confidenceLabel ?: "Cần kiểm tra"),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = badgeTextColor,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    if (isProcessing) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Text("Đang đọc chữ từ hóa đơn bằng Google ML Kit…", fontSize = 12.sp)
                        }
                    } else {
                        // Amount Field
                        OutlinedTextField(
                            value = editedAmount,
                            onValueChange = {
                                editedAmount = it.filter { c -> c.isDigit() }
                                userEditedAmount = true
                            },
                            label = { Text("Số tiền thanh toán") },
                            placeholder = { Text("0") },
                            suffix = { Text("đ", fontWeight = FontWeight.Bold) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            textStyle = LocalTextStyle.current.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        )

                        // Merchant Field
                        OutlinedTextField(
                            value = editedMerchant,
                            onValueChange = {
                                editedMerchant = it
                                userEditedMerchant = true
                            },
                            label = { Text("Cửa hàng / Người bán") },
                            placeholder = { Text("vd: Co.opmart, Highlands Coffee...") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        )

                        // Date Field
                        OutlinedTextField(
                            value = editedDate,
                            onValueChange = {
                                editedDate = it
                                userEditedDate = true
                            },
                            label = { Text("Ngày giao dịch") },
                            placeholder = { Text("dd/MM/yyyy") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        )

                        // Note / Items Field
                        OutlinedTextField(
                            value = editedNote,
                            onValueChange = {
                                editedNote = it
                                userEditedNote = true
                            },
                            label = { Text("Ghi chú / Sản phẩm") },
                            placeholder = { Text("Ghi chú hóa đơn") },
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        )

                        // Toggle Raw Recognized Text
                        val rawText = ocrResult?.rawText.orEmpty()
                        if (rawText.isNotBlank()) {
                            TextButton(
                                onClick = { showRawText = !showRawText },
                                modifier = Modifier.align(Alignment.Start)
                            ) {
                                Text(
                                    text = if (showRawText) "Ẩn văn bản gốc ▲" else "Xem văn bản gốc từ hóa đơn ▼",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            AnimatedVisibility(visible = showRawText) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                ) {
                                    Text(
                                        text = rawText,
                                        fontSize = 11.sp,
                                        lineHeight = 16.sp,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Bottom Action Buttons
            Button(
                onClick = {
                    val parsedAmount = editedAmount.toLongOrNull()
                    val updatedResult = ReceiptOcrResult(
                        merchant = editedMerchant.ifBlank { null },
                        date = editedDate.ifBlank { null },
                        amount = parsedAmount,
                        note = editedNote.ifBlank { null },
                        rawText = ocrResult?.rawText.orEmpty(),
                        confidenceLabel = ocrResult?.confidenceLabel ?: "Đã xác nhận",
                        isSuccess = parsedAmount != null && parsedAmount > 0L
                    )
                    if (onConfirmDraft != null) {
                        onConfirmDraft(updatedResult)
                    } else {
                        noticeMessage = "Đã xác nhận kết quả nháp OCR (Chưa tạo giao dịch tự động)."
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(16.dp),
                enabled = !isProcessing
            ) {
                Text(
                    text = "Xác nhận kết quả nháp",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            }

            OutlinedButton(
                onClick = onRetake,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text("Chụp lại hóa đơn khác")
            }

            Spacer(modifier = Modifier.height(18.dp))
        }
    }

    noticeMessage?.let { msg ->
        MoneyLensNotice(msg) { noticeMessage = null }
    }
}
