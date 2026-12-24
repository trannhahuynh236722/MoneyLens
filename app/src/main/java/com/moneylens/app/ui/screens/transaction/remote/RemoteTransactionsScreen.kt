package com.moneylens.app.ui.screens.transaction.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moneylens.app.data.RemoteTransaction
import com.moneylens.app.ui.components.MoneyLensBackground
import com.moneylens.app.ui.components.MoneyLensCard
import com.moneylens.app.ui.theme.MoneyLensError
import com.moneylens.app.ui.theme.MoneyLensPurple
import com.moneylens.app.ui.theme.MoneyLensSuccess
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteTransactionsScreen(
    onBack: () -> Unit = {},
    onLogin: () -> Unit = {},
    onTransactionClick: (Long) -> Unit = {},
    onAddTransaction: () -> Unit = {},
    viewModel: RemoteTransactionListViewModel = viewModel()
) {
    val currentSession = com.moneylens.app.data.auth.AuthSessionStore.snapshotOrNull()
    LaunchedEffect(currentSession?.loginId) {
        viewModel.checkSessionAndLoad()
    }

    val uiState by viewModel.uiState.collectAsState()

    MoneyLensBackground {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            "Giao dịch máy chủ",
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Quay lại")
                        }
                    },
                    actions = {
                        IconButton(onClick = onAddTransaction) {
                            Icon(Icons.Default.Add, contentDescription = "Thêm giao dịch máy chủ")
                        }
                        IconButton(onClick = { viewModel.refresh() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Làm mới")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                )
            }
        ) { innerPadding ->
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp)
            ) {
                RemoteTransactionsContent(
                    uiState = uiState,
                    onRefresh = { viewModel.refresh() },
                    onLogin = onLogin,
                    onTransactionClick = onTransactionClick
                )
            }
        }
    }
}

@Composable
fun RemoteTransactionsContent(
    uiState: RemoteTransactionUiState,
    onRefresh: () -> Unit,
    onLogin: () -> Unit,
    onTransactionClick: (Long) -> Unit = {},
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        // Clear server label banner
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp)
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Default.Cloud,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Dữ liệu máy chủ (Chỉ đọc) · Không tự động ghi đè bộ nhớ thiết bị",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        when (uiState) {
            is RemoteTransactionUiState.Loading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(color = MoneyLensPurple)
                        Text(
                            "Đang tải giao dịch từ máy chủ...",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            is RemoteTransactionUiState.AuthenticationRequired, RemoteTransactionUiState.Idle -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    MoneyLensCard(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                        Icon(
                            Icons.Default.Lock,
                            contentDescription = null,
                            tint = MoneyLensPurple,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Yêu cầu đăng nhập",
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(
                            "Vui lòng đăng nhập tài khoản để xem các giao dịch đã đồng bộ trên máy chủ MoneyLens.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = onLogin,
                            colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple)
                        ) {
                            Text("Đăng nhập ngay")
                        }
                    }
                }
            }

            is RemoteTransactionUiState.Forbidden -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    MoneyLensCard(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            tint = MoneyLensError,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("Truy cập bị từ chối", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            "Bạn không có quyền truy cập vào danh sách giao dịch này.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = onRefresh) {
                            Text("Thử lại")
                        }
                    }
                }
            }

            is RemoteTransactionUiState.NetworkError -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    MoneyLensCard(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                        Icon(
                            Icons.Default.WifiOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("Lỗi kết nối mạng", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            "Không thể kết nối đến máy chủ. Vui lòng kiểm tra kết nối mạng và thử lại.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = onRefresh) {
                            Text("Thử lại")
                        }
                    }
                }
            }

            is RemoteTransactionUiState.ServerError -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    MoneyLensCard(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("Lỗi máy chủ (${uiState.statusCode})", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            "Máy chủ MoneyLens tạm thời không phản hồi. Vui lòng thử lại sau.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = onRefresh) {
                            Text("Tải lại")
                        }
                    }
                }
            }

            is RemoteTransactionUiState.InvalidResponse -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    MoneyLensCard(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                        Text("Dữ liệu không hợp lệ", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            "Dữ liệu nhận từ máy chủ không đúng định dạng.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = onRefresh) {
                            Text("Tải lại")
                        }
                    }
                }
            }

            is RemoteTransactionUiState.Empty -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    MoneyLensCard(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                        Text("Chưa có giao dịch trên máy chủ", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            "Không tìm thấy giao dịch nào đã lưu cho tài khoản của bạn.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = onRefresh) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Làm mới")
                        }
                    }
                }
            }

            is RemoteTransactionUiState.Success -> {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Đã tải: ${uiState.transactions.size} giao dịch",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Làm mới", fontSize = 12.sp)
                    }
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(uiState.transactions, key = { it.transactionId }) { tx ->
                        RemoteTransactionCard(tx, onClick = { onTransactionClick(tx.transactionId) })
                    }
                }
            }
        }
    }
}

private val remoteDateFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")

@Composable
fun RemoteTransactionCard(
    transaction: RemoteTransaction,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val isIncome = transaction.transactionType == "INCOME"
    val amountColor = if (isIncome) MoneyLensSuccess else MoneyLensError
    val prefix = if (isIncome) "+" else "-"

    val surfaceModifier = modifier.fillMaxWidth()

    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = surfaceModifier,
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp
        ) {
            RemoteTransactionCardContent(transaction, isIncome, amountColor, prefix)
        }
    } else {
        Surface(
            modifier = surfaceModifier,
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp
        ) {
            RemoteTransactionCardContent(transaction, isIncome, amountColor, prefix)
        }
    }
}

@Composable
private fun RemoteTransactionCardContent(
    transaction: RemoteTransaction,
    isIncome: Boolean,
    amountColor: Color,
    prefix: String
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
            // Source icon
            Surface(
                modifier = Modifier.size(40.dp),
                shape = RoundedCornerShape(12.dp),
                color = if (isIncome) MoneyLensSuccess.copy(alpha = 0.12f) else MoneyLensError.copy(alpha = 0.12f)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.Cloud,
                        contentDescription = "Máy chủ",
                        tint = amountColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = transaction.title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    // Distinctive badge
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MoneyLensPurple.copy(alpha = 0.12f)
                    ) {
                        Text(
                            text = "MÁY CHỦ",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = MoneyLensPurple,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }

                Spacer(Modifier.height(2.dp))

                val dateText = try {
                    transaction.transactionDate.format(remoteDateFormatter)
                } catch (_: Exception) {
                    transaction.transactionDate.toString()
                }

                val categoryText = if (transaction.categoryId != null) "Danh mục #${transaction.categoryId}" else "Chung"
                val sourceText = transaction.sourceType ?: "MANUAL"

                Text(
                    text = "$dateText · $categoryText · $sourceText",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (!transaction.note.isNullOrBlank()) {
                    Text(
                        text = transaction.note,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Text(
                text = prefix + formatRemoteAmount(transaction.amount),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = amountColor
            )
        }
    }

fun formatRemoteAmount(amount: BigDecimal): String {
    val format = NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN"))
    format.minimumFractionDigits = 0
    format.maximumFractionDigits = 2
    return format.format(amount) + " đ"
}
