package com.moneylens.app.ui.screens.camera

import android.app.DatePickerDialog
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.LocalFinanceStore
import com.moneylens.app.data.LocalTransactionStore
import com.moneylens.app.data.allCategories
import com.moneylens.app.data.defaultExpenseName
import com.moneylens.app.data.ocr.ReceiptOcrResult
import com.moneylens.app.ui.components.MoneyLensBackground
import com.moneylens.app.ui.components.MoneyLensNotice
import com.moneylens.app.ui.screens.finance.CategoryBadge
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiConfirmationScreen(
    photoPath: String,
    initialDraft: ReceiptOcrResult,
    onBack: () -> Unit,
    onSaveSuccess: () -> Unit,
    onViewTransaction: (Long) -> Unit = {}
) {
    val context = LocalContext.current
    val store = LocalTransactionStore.current
    val finance = LocalFinanceStore.current
    val financeState = finance?.state ?: FinanceState()
    val scope = rememberCoroutineScope()

    val draftId = rememberSaveable { System.currentTimeMillis() }
    val dateFormat = remember { DateTimeFormatter.ofPattern("dd/MM/yyyy") }
    val timeFormat = remember { DateTimeFormatter.ofPattern("HH:mm") }

    val defaultCategory = remember(financeState, store.transactions) {
        financeState.defaultExpenseName(store.transactions)
    }

    // Editable form state initialized from draft
    var amount by rememberSaveable { mutableStateOf(initialDraft.amount?.toString() ?: "") }
    var title by rememberSaveable { mutableStateOf(initialDraft.merchant.orEmpty().ifBlank { "Hóa đơn AI" }) }
    var merchant by rememberSaveable { mutableStateOf(initialDraft.merchant.orEmpty()) }
    var dateLabel by rememberSaveable { mutableStateOf(initialDraft.date ?: LocalDate.now().format(dateFormat)) }
    var categoryName by rememberSaveable { mutableStateOf(defaultCategory) }
    var selectedWalletId by rememberSaveable { mutableStateOf<String?>(financeState.defaultWalletId) }
    var note by rememberSaveable { mutableStateOf(initialDraft.note.orEmpty()) }

    // Auto-update default wallet once finance store finishes loading
    LaunchedEffect(financeState.defaultWalletId) {
        if (selectedWalletId == null && financeState.defaultWalletId != null) {
            selectedWalletId = financeState.defaultWalletId
        }
    }

    var isSaving by remember { mutableStateOf(false) }
    var savedTransactionId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showSuccess by rememberSaveable { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var chooseCategorySheet by rememberSaveable { mutableStateOf(false) }
    var chooseWalletSheet by rememberSaveable { mutableStateOf(false) }

    if (showSuccess && savedTransactionId != null) {
        ReceiptSaveSuccessDialog(
            amount = store.transactions.find { it.id == savedTransactionId }?.amount ?: amount.toLongOrNull() ?: 0L,
            title = store.transactions.find { it.id == savedTransactionId }?.title ?: title,
            onViewTransaction = { onViewTransaction(requireNotNull(savedTransactionId)) },
            onHome = onSaveSuccess,
            onDismiss = { showSuccess = false }
        )
    }

    // Load thumbnail bitmap
    val thumbnailBitmap = remember(photoPath) {
        runCatching<ImageBitmap?> {
            val file = File(photoPath)
            if (file.exists()) {
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                BitmapFactory.decodeFile(photoPath, opts)?.asImageBitmap()
            } else null
        }.getOrNull()
    }

    MoneyLensBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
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
                    text = "Xác nhận giao dịch AI",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
            }

            // Summary Card with Photo Thumbnail
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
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
                            contentDescription = "Ảnh hóa đơn",
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                            contentDescription = null,
                            modifier = Modifier.size(40.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Bóc tách từ hóa đơn",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = "Kiểm tra kỹ thông tin trước khi nhấn lưu",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
            }

            // Form Fields
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "SỐ TIỀN THANH TOÁN",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = amount,
                        onValueChange = { amount = it.filter { c -> c.isDigit() } },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = LocalTextStyle.current.copy(fontSize = 26.sp, fontWeight = FontWeight.Bold),
                        placeholder = { Text("0", fontSize = 26.sp, fontWeight = FontWeight.Bold) },
                        suffix = { Text("đ", fontSize = 20.sp, fontWeight = FontWeight.Bold) }
                    )

                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Tên giao dịch") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        singleLine = true
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            onClick = { chooseCategorySheet = true },
                            modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {},
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text("Danh mục", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(categoryName.ifBlank { "Chọn danh mục" }, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 2.dp))
                            }
                        }

                        Surface(
                            onClick = { chooseWalletSheet = true },
                            modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {},
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text("Ví thanh toán", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    text = financeState.wallets.find { it.id == selectedWalletId }?.name ?: "Chưa gắn ví",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            onClick = {
                                val parsed = runCatching { LocalDate.parse(dateLabel, dateFormat) }.getOrDefault(LocalDate.now())
                                DatePickerDialog(context, { _, year, month, dayOfMonth ->
                                    dateLabel = LocalDate.of(year, month + 1, dayOfMonth).format(dateFormat)
                                }, parsed.year, parsed.monthValue - 1, parsed.dayOfMonth).show()
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text("Ngày", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(dateLabel, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 2.dp))
                            }
                        }

                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text("Nguồn", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("Camera AI", fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 2.dp))
                            }
                        }
                    }

                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("Ghi chú hóa đơn") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        maxLines = 2
                    )
                }
            }

            val saveRepo = remember(store, finance, context) {
                com.moneylens.app.data.ReceiptSaveRepository(store, finance, context)
            }

            // Primary Save Action with Multi-click Protection & Atomic Save Repository
            Button(
                onClick = {
                    val parsedAmount = amount.toLongOrNull() ?: 0L
                    val currentTimeStr = LocalTime.now().format(timeFormat)

                    isSaving = true
                    scope.launch {
                        val result = saveRepo.saveReceiptTransaction(
                            draftId = draftId,
                            amount = parsedAmount,
                            title = title,
                            categoryName = categoryName,
                            dateLabel = dateLabel,
                            timeLabel = currentTimeStr,
                            merchantName = merchant,
                            noteText = note,
                            selectedWalletId = selectedWalletId,
                            photoPath = photoPath
                        )

                        withContext(Dispatchers.Main) {
                            when (result) {
                                is com.moneylens.app.data.ReceiptSaveResult.Success -> {
                                    isSaving = false
                                    savedTransactionId = result.transactionId
                                    showSuccess = true
                                }
                                is com.moneylens.app.data.ReceiptSaveResult.Error -> {
                                    isSaving = false
                                    errorMessage = result.message
                                }
                            }
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(16.dp),
                enabled = savedTransactionId == null && !isSaving && !store.loading && finance?.loading != true
            ) {
                Text(
                    text = if (isSaving) "Đang lưu giao dịch…" else "Lưu giao dịch",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            }

            if (savedTransactionId != null && !showSuccess) {
                TextButton(onClick = { showSuccess = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Xem kết quả đã lưu")
                }
            }
            Spacer(modifier = Modifier.height(18.dp))
        }
    }

    errorMessage?.let { msg ->
        MoneyLensNotice(msg) { errorMessage = null }
    }

    // Category Selection Sheet
    if (chooseCategorySheet) {
        val expenseCategories = remember(financeState, store.transactions) {
            financeState.allCategories(store.transactions).filter { it.type == TransactionTypeUi.EXPENSE && !it.archived }
        }
        ModalBottomSheet(onDismissRequest = { chooseCategorySheet = false }) {
            Column(Modifier.fillMaxWidth().padding(22.dp)) {
                Text("Chọn danh mục chi tiêu", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(10.dp))
                expenseCategories.forEach { item ->
                    Surface(
                        onClick = { categoryName = item.name; chooseCategorySheet = false },
                        modifier = Modifier.semantics(mergeDescendants = true) {},
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            CategoryBadge(item, Modifier.size(36.dp))
                            Text(item.name, Modifier.padding(start = 12.dp), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }

    // Wallet Selection Sheet
    if (chooseWalletSheet) {
        ModalBottomSheet(onDismissRequest = { chooseWalletSheet = false }) {
            Column(Modifier.fillMaxWidth().padding(22.dp)) {
                Text("Chọn ví thanh toán", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    onClick = { selectedWalletId = null; chooseWalletSheet = false },
                    modifier = Modifier.semantics(mergeDescendants = true) {},
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Chưa gắn ví", Modifier.padding(vertical = 12.dp), fontWeight = FontWeight.SemiBold)
                }
                financeState.wallets.filter { !it.archived }.forEach { wallet ->
                    Surface(
                        onClick = { selectedWalletId = wallet.id; chooseWalletSheet = false },
                        modifier = Modifier.semantics(mergeDescendants = true) {},
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(wallet.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}
