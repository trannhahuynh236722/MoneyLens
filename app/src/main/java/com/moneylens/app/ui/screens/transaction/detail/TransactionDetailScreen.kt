/** Màn hình xem đầy đủ một giao dịch và các dòng hàng đính kèm. */
package com.moneylens.app.ui.screens.transaction.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import kotlinx.coroutines.launch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.components.formatVnd
import com.moneylens.app.ui.screens.transaction.displayTitle
import com.moneylens.app.ui.theme.MoneyLensError
import com.moneylens.app.ui.theme.MoneyLensPurple
import com.moneylens.app.ui.theme.MoneyLensSoftBlue
import com.moneylens.app.ui.theme.MoneyLensSoftMint
import com.moneylens.app.ui.theme.MoneyLensSoftPeach
import com.moneylens.app.ui.theme.MoneyLensSoftPink
import com.moneylens.app.ui.theme.MoneyLensSuccess

/**
 * Nhận mã giao dịch cùng callback quay lại, sửa và xóa; đọc giao dịch từ kho cục bộ rồi hiển thị
 * tổng tiền, thông tin hóa đơn và các dòng hàng.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManHinhChiTietGiaoDich(
    transactionId: Long,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val store = com.moneylens.app.data.LocalTransactionStore.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val transaction = store.transactions.find { it.id == transactionId }
    var deleteError by remember { mutableStateOf(false) }
    if (deleteError) com.moneylens.app.ui.components.MoneyLensNotice("Không xóa được giao dịch. Vui lòng thử lại.") { deleteError = false }
    var showDeleteDialog by remember { mutableStateOf(false) }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Xóa giao dịch?") },
            text = { Text("Giao dịch này sẽ bị xóa khỏi lịch sử của bạn.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        scope.launch { if (store.delete(transactionId)) onDelete() else deleteError = true }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MoneyLensError)
                ) {
                    Text("Xóa")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Hủy")
                }
            },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(28.dp)
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Chi tiết giao dịch", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Quay lại")
                    }
                },
                actions = {
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Default.Edit, contentDescription = "Chỉnh sửa", tint = MoneyLensPurple)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
        ) {
            if (transaction != null) {
                val context = androidx.compose.ui.platform.LocalContext.current
                val mediaRepo = remember(context) { com.moneylens.app.data.smartsnap.TransactionMediaRepository(context) }
                val fallbackMediaRecord by androidx.compose.runtime.produceState<com.moneylens.app.data.smartsnap.TransactionMediaRecord?>(
                    initialValue = null,
                    transaction.id
                ) {
                    value = mediaRepo.getMediaForTransaction("local", transaction.id)
                }
                val receiptFile = remember(transaction.id, transaction.hasImage, fallbackMediaRecord) {
                    val legacy = java.io.File(context.filesDir, "receipts/receipt_${transaction.id}.jpg")
                    if (legacy.isFile && legacy.length() > 0L) {
                        legacy
                    } else {
                        fallbackMediaRecord?.preferredDisplayPath?.let { java.io.File(it) } ?: legacy
                    }
                }
                val receiptBitmap: androidx.compose.ui.graphics.ImageBitmap? = remember(receiptFile, transaction.hasImage) {
                    if ((transaction.hasImage || fallbackMediaRecord != null) && receiptFile.exists()) {
                        runCatching {
                            val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }
                            val bmp = android.graphics.BitmapFactory.decodeFile(receiptFile.absolutePath, opts)
                            bmp?.asImageBitmap()
                        }.getOrNull()
                    } else null
                }

                if (receiptBitmap != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    if (receiptBitmap != null) {
                        androidx.compose.foundation.Image(
                            bitmap = receiptBitmap,
                            contentDescription = "Ảnh hóa đơn",
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Image,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                        )
                    }
                }

                }

                Column(
                    modifier = Modifier
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Category Icon
                    val (icon, bgColor) = getCategoryIconAndColor(transaction.category)
                    Surface(
                        modifier = Modifier.size(64.dp),
                        shape = RoundedCornerShape(20.dp),
                        color = bgColor
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(icon, null, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurface)
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = transaction.displayTitle(),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    val color = if (transaction.type == TransactionTypeUi.INCOME) MoneyLensSuccess else MoneyLensError
                    val prefix = if (transaction.type == TransactionTypeUi.INCOME) "+" else "-"
                    Text(
                        text = "$prefix${formatVnd(transaction.amount)}",
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Black,
                        color = color
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    // Info Section
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(modifier = Modifier.padding(20.dp)) {
                            DetailRow("Danh mục", transaction.category)
                            DetailRow("Cửa hàng", transaction.merchant ?: "Không có")
                            DetailRow("Ngày", transaction.dateLabel)
                            DetailRow("Thời gian", transaction.time)
                            DetailRow("Ghi chú", transaction.note ?: "Không có ghi chú", isLast = true)
                            TransactionItemsSection(transaction.items, transaction.itemTotalWarning, transaction.receiptBreakdown)
                        }
                    }

                    Spacer(modifier = Modifier.height(32.dp))

                    // Bottom Actions
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(
                            onClick = onEdit,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MoneyLensPurple)
                        ) {
                            Text("Chỉnh sửa")
                        }
                        Button(
                            onClick = { showDeleteDialog = true },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MoneyLensError.copy(alpha = 0.1f), contentColor = MoneyLensError),
                            elevation = null
                        ) {
                            Text("Xóa giao dịch")
                        }
                    }
                    
                    Spacer(modifier = Modifier.height(20.dp))
                }
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Không tìm thấy giao dịch", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String, isLast: Boolean = false) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Text(text = value, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
        }
        if (!isLast) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(MaterialTheme.colorScheme.background)
            )
        }
    }
}

private fun getCategoryIconAndColor(category: String): Pair<ImageVector, Color> {
    return when (category) {
        "Ăn uống" -> Icons.Default.Restaurant to MoneyLensSoftPeach
        "Di chuyển" -> Icons.Default.DirectionsCar to MoneyLensSoftBlue
        "Chăm sóc cá nhân" -> Icons.Default.Spa to MoneyLensSoftPink
        "Học tập" -> Icons.Default.School to Color(0xFFEEEAFE)
        "Thu nhập" -> Icons.Default.Payments to MoneyLensSoftMint
        else -> Icons.Default.ShoppingCart to MoneyLensSoftBlue
    }
}

private fun getMockTransactionById(id: Long): TransactionUi? {
    return listOf(
        TransactionUi(1, "Highlands Coffee", "Ăn uống", 39000L, TransactionTypeUi.EXPENSE, "07/10/2026", "08:30", "Highlands Coffee", "restaurant"),
        TransactionUi(2, "Dove Shampoo", "Chăm sóc cá nhân", 85000L, TransactionTypeUi.EXPENSE, "07/10/2026", "09:12", "WinMart", "spa"),
        TransactionUi(3, "Đổ xăng", "Di chuyển", 70000L, TransactionTypeUi.EXPENSE, "07/10/2026", "10:20", null, "directions_car"),
        TransactionUi(4, "Lương tháng 10", "Thu nhập", 18200000L, TransactionTypeUi.INCOME, "07/10/2026", "07:00", null, "payments")
    ).find { it.id == id }
}
