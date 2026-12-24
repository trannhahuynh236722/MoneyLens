package com.moneylens.app.ui.screens.finance.remote

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.data.MAX_REMOTE_CATEGORY_NAME_LENGTH
import com.moneylens.app.data.REMOTE_CATEGORY_PALETTE_HEX
import com.moneylens.app.data.RemoteCategoryType
import com.moneylens.app.data.RemoteFinanceCategory
import com.moneylens.app.ui.components.FigmaAsset
import com.moneylens.app.ui.components.MoneyLensCard
import com.moneylens.app.ui.components.MoneyLensTextButton
import com.moneylens.app.ui.screens.finance.categoryAsset
import com.moneylens.app.ui.screens.finance.categoryBackgrounds
import com.moneylens.app.ui.theme.MoneyLensError
import com.moneylens.app.ui.theme.MoneyLensPurple
import com.moneylens.app.ui.theme.MoneyLensSuccess

private val REMOTE_CATEGORY_ICON_OPTIONS = listOf(
    "food",
    "bag",
    "car",
    "home",
    "game",
    "health",
    "study",
    "wallet",
    "other"
)

@Composable
fun RemoteCategoriesContent(
    viewModel: RemoteFinanceCategoriesViewModel,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val editorDraft by viewModel.editorDraft.collectAsState()
    val pendingArchive by viewModel.pendingArchive.collectAsState()
    val mutationPhase by viewModel.mutationPhase.collectAsState()

    var selectedType by rememberSaveable { mutableStateOf(RemoteCategoryType.EXPENSE) }
    var query by rememberSaveable { mutableStateOf("") }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    var systemInfoCategory by remember { mutableStateOf<RemoteFinanceCategory?>(null) }

    val isSubmitting = mutationPhase is RemoteCategoryMutationPhase.Submitting
    val allCategories = (uiState as? RemoteFinanceCategoriesUiState.Success)?.categories.orEmpty()

    Column(modifier = modifier.fillMaxSize()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp)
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
                    text = "Danh mục máy chủ · Không ghi đè dữ liệu trên thiết bị",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        if (editorDraft == null) {
            RemoteCategoryMutationBanner(
                mutationPhase = mutationPhase,
                onLogin = onLogin,
                onDismiss = { viewModel.clearMutationFeedback() }
            )
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (val state = uiState) {
                RemoteFinanceCategoriesUiState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(color = MoneyLensPurple)
                            Text(
                                "Đang tải danh mục từ máy chủ...",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                RemoteFinanceCategoriesUiState.AuthenticationRequired,
                RemoteFinanceCategoriesUiState.Idle -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        MoneyLensCard(Modifier.fillMaxWidth()) {
                            Icon(
                                Icons.Default.Lock,
                                contentDescription = null,
                                tint = MoneyLensPurple,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(Modifier.height(8.dp))
                            Text("Yêu cầu đăng nhập", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(
                                "Đăng nhập tài khoản để xem và quản lý danh mục cá nhân trên máy chủ MoneyLens.",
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

                RemoteFinanceCategoriesUiState.Forbidden -> {
                    RemoteCategoryErrorCard(
                        icon = Icons.Default.Warning,
                        iconTint = MoneyLensError,
                        title = "Truy cập bị từ chối",
                        message = "Tài khoản hiện tại không có quyền truy cập danh mục máy chủ.",
                        buttonLabel = "Thử lại",
                        onAction = { viewModel.retry() }
                    )
                }

                RemoteFinanceCategoriesUiState.NotFound -> {
                    RemoteCategoryErrorCard(
                        icon = Icons.Default.Warning,
                        iconTint = MoneyLensError,
                        title = "Không tìm thấy dữ liệu",
                        message = "Máy chủ không tìm thấy tài nguyên danh mục được yêu cầu.",
                        buttonLabel = "Tải lại",
                        onAction = { viewModel.retry() }
                    )
                }

                is RemoteFinanceCategoriesUiState.ValidationError -> {
                    RemoteCategoryErrorCard(
                        icon = Icons.Default.Warning,
                        iconTint = MoneyLensError,
                        title = "Yêu cầu không hợp lệ",
                        message = state.message ?: "Tham số truy vấn danh mục không được máy chủ chấp nhận.",
                        buttonLabel = "Tải lại",
                        onAction = { viewModel.retry() }
                    )
                }

                RemoteFinanceCategoriesUiState.NetworkError -> {
                    RemoteCategoryErrorCard(
                        icon = Icons.Default.WifiOff,
                        iconTint = MaterialTheme.colorScheme.error,
                        title = "Lỗi kết nối mạng",
                        message = "Không thể kết nối tới máy chủ MoneyLens. Kiểm tra mạng và thử lại.",
                        buttonLabel = "Thử lại",
                        onAction = { viewModel.retry() }
                    )
                }

                is RemoteFinanceCategoriesUiState.ServerError -> {
                    RemoteCategoryErrorCard(
                        icon = Icons.Default.Warning,
                        iconTint = MaterialTheme.colorScheme.error,
                        title = "Lỗi máy chủ (${state.statusCode})",
                        message = "Máy chủ đang gặp sự cố tạm thời. Dữ liệu trên thiết bị vẫn an toàn.",
                        buttonLabel = "Tải lại",
                        onAction = { viewModel.retry() }
                    )
                }

                RemoteFinanceCategoriesUiState.InvalidResponse -> {
                    RemoteCategoryErrorCard(
                        icon = Icons.Default.Warning,
                        iconTint = MaterialTheme.colorScheme.error,
                        title = "Dữ liệu không hợp lệ",
                        message = "Phản hồi danh mục từ máy chủ không đúng định dạng.",
                        buttonLabel = "Tải lại",
                        onAction = { viewModel.retry() }
                    )
                }

                RemoteFinanceCategoriesUiState.Empty -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        MoneyLensCard(Modifier.fillMaxWidth()) {
                            Text("Chưa có danh mục trên máy chủ", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(
                                "Tài khoản này chưa có danh mục nào trên máy chủ. Bạn có thể tạo danh mục mới hoặc làm mới lại danh sách.",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { viewModel.retry() },
                                    enabled = !isSubmitting
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Làm mới")
                                }
                                Button(
                                    onClick = { viewModel.openCreateEditor(selectedType) },
                                    enabled = !isSubmitting,
                                    colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple)
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Thêm danh mục")
                                }
                            }
                        }
                    }
                }

                is RemoteFinanceCategoriesUiState.Success -> {
                    val filtered = remember(state.categories, selectedType, query, showArchived) {
                        state.categories.filter { item ->
                            item.type == selectedType &&
                                (showArchived || !item.archived) &&
                                item.name.contains(query, ignoreCase = true)
                        }
                    }

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        item {
                            MoneyLensCard(Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = "${state.categories.count { it.type == selectedType && !it.archived }} danh mục ${if (selectedType == RemoteCategoryType.EXPENSE) "chi tiêu" else "thu nhập"} trên máy chủ",
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        val accountText = state.userEmail?.takeIf { it.isNotBlank() }?.let { "Tài khoản: $it · " } ?: ""
                                        Text(
                                            text = "${accountText}Đồng bộ trực tiếp với máy chủ",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TextButton(
                                        onClick = { viewModel.retry() },
                                        enabled = !isSubmitting
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Làm mới", fontSize = 12.sp)
                                    }
                                }
                            }
                        }

                        item {
                            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) {
                                Row(Modifier.padding(4.dp)) {
                                    listOf(RemoteCategoryType.EXPENSE, RemoteCategoryType.INCOME).forEach { option ->
                                        MoneyLensTextButton(
                                            onClick = { selectedType = option },
                                            modifier = Modifier.weight(1f),
                                            colors = ButtonDefaults.textButtonColors(
                                                containerColor = if (option == selectedType) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent,
                                                contentColor = MaterialTheme.colorScheme.onSurface
                                            )
                                        ) {
                                            Text(
                                                text = if (option == RemoteCategoryType.EXPENSE) "Chi tiêu" else "Thu nhập",
                                                fontSize = 12.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        item {
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                placeholder = { Text("Tìm danh mục máy chủ...", fontSize = 12.sp) },
                                shape = RoundedCornerShape(14.dp)
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = showArchived, onCheckedChange = { showArchived = it })
                                Text("Hiện danh mục đã lưu trữ", fontSize = 11.sp)
                            }
                        }

                        if (filtered.isEmpty()) {
                            item {
                                MoneyLensCard(Modifier.fillMaxWidth()) {
                                    Text("Không có danh mục máy chủ phù hợp.", fontSize = 13.sp)
                                }
                            }
                        } else {
                            items(filtered, key = { it.categoryId }) { category ->
                                RemoteCategoryItemCard(
                                    category = category,
                                    enabled = !isSubmitting,
                                    onClick = {
                                        if (category.systemCategory) {
                                            systemInfoCategory = category
                                        } else {
                                            viewModel.openEditEditor(category)
                                        }
                                    },
                                    onArchiveToggle = { viewModel.requestArchiveToggle(category) }
                                )
                            }
                        }

                        item {
                            Button(
                                onClick = { viewModel.openCreateEditor(selectedType) },
                                enabled = !isSubmitting,
                                colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Text("+  Thêm danh mục")
                            }
                        }
                    }
                }
            }
        }
    }

    val currentDraft = editorDraft
    if (currentDraft != null) {
        val editingCategory = currentDraft.categoryId?.let { id ->
            allCategories.find { it.categoryId == id }
        }
        RemoteCategoryEditorSheet(
            draft = currentDraft,
            editingCategory = editingCategory,
            mutationPhase = mutationPhase,
            onNameChange = { viewModel.updateDraftName(it) },
            onTypeChange = { viewModel.updateDraftType(it) },
            onIconChange = { viewModel.updateDraftIcon(it) },
            onColorChange = { viewModel.updateDraftColor(it) },
            onDefaultChange = { viewModel.updateDraftDefault(it) },
            onSave = { viewModel.submitEditor() },
            onArchiveToggle = { target -> viewModel.requestArchiveToggle(target) },
            onDismiss = { viewModel.closeEditor() }
        )
    }

    val archivePrompt = pendingArchive
    if (archivePrompt != null) {
        RemoteCategoryArchiveConfirmDialog(
            prompt = archivePrompt,
            isSubmitting = isSubmitting,
            onConfirm = { viewModel.confirmArchiveToggle() },
            onDismiss = { viewModel.dismissArchivePrompt() }
        )
    }

    val infoCat = systemInfoCategory
    if (infoCat != null) {
        AlertDialog(
            onDismissRequest = { systemInfoCategory = null },
            icon = {
                Icon(Icons.Default.Info, contentDescription = null, tint = MoneyLensPurple)
            },
            title = { Text("Danh mục hệ thống (Chỉ đọc)") },
            text = {
                Text(
                    "\"${infoCat.name}\" là danh mục mặc định của hệ thống nên không thể sửa tên, đổi loại hoặc lưu trữ. Bạn vẫn có thể tạo danh mục cá nhân mới hoặc đặt danh mục cá nhân làm mặc định.",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(onClick = { systemInfoCategory = null }) {
                    Text("Đã hiểu")
                }
            }
        )
    }
}

@Composable
private fun RemoteCategoryMutationBanner(
    mutationPhase: RemoteCategoryMutationPhase,
    onLogin: () -> Unit,
    onDismiss: () -> Unit
) {
    when (mutationPhase) {
        is RemoteCategoryMutationPhase.Submitting -> {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                color = MoneyLensPurple
            )
        }
        is RemoteCategoryMutationPhase.Success -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MoneyLensSuccess.copy(alpha = 0.14f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MoneyLensSuccess,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = mutationPhase.message,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Đóng", fontSize = 11.sp)
                    }
                }
            }
        }
        is RemoteCategoryMutationPhase.Rejected -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = mutationPhase.message,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f)
                    )
                    if (mutationPhase.statusCode == 401) {
                        TextButton(onClick = onLogin) {
                            Text("Đăng nhập", fontSize = 11.sp)
                        }
                    } else {
                        TextButton(onClick = onDismiss) {
                            Text("Đóng", fontSize = 11.sp)
                        }
                    }
                }
            }
        }
        RemoteCategoryMutationPhase.NetworkError -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Default.WifiOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Mất kết nối mạng khi cập nhật danh mục. Hãy làm mới để kiểm tra trạng thái mới nhất.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Đóng", fontSize = 11.sp)
                    }
                }
            }
        }
        is RemoteCategoryMutationPhase.SessionChanged -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = mutationPhase.message,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Đóng", fontSize = 11.sp)
                    }
                }
            }
        }
        else -> Unit
    }
}

@Composable
private fun RemoteCategoryErrorCard(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    message: String,
    buttonLabel: String,
    onAction: () -> Unit
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        MoneyLensCard(Modifier.fillMaxWidth()) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(36.dp))
            Spacer(Modifier.height(8.dp))
            Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(message, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Button(onClick = onAction) {
                Text(buttonLabel)
            }
        }
    }
}

@Composable
private fun RemoteCategoryItemCard(
    category: RemoteFinanceCategory,
    enabled: Boolean,
    onClick: () -> Unit,
    onArchiveToggle: () -> Unit
) {
    val backgroundColor = parseRemoteCategoryColor(category.colorHex, category.categoryId)
    val assetFile = remoteCategoryAssetName(category.iconKey)

    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(17.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                modifier = Modifier.size(42.dp),
                shape = RoundedCornerShape(13.dp),
                color = backgroundColor
            ) {
                Box(contentAlignment = Alignment.Center) {
                    FigmaAsset(assetFile, Modifier.size(22.dp))
                }
            }

            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = category.name + if (category.archived) " · Đã lưu trữ" else "",
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RemoteCategoryBadge(
                        label = if (category.systemCategory) "Hệ thống" else "Cá nhân",
                        containerColor = if (category.systemCategory) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MoneyLensPurple.copy(alpha = 0.14f)
                        },
                        contentColor = if (category.systemCategory) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MoneyLensPurple
                        }
                    )

                    RemoteCategoryBadge(
                        label = if (category.type == RemoteCategoryType.EXPENSE) "Chi tiêu" else "Thu nhập",
                        containerColor = if (category.type == RemoteCategoryType.EXPENSE) {
                            MoneyLensError.copy(alpha = 0.12f)
                        } else {
                            MoneyLensSuccess.copy(alpha = 0.12f)
                        },
                        contentColor = if (category.type == RemoteCategoryType.EXPENSE) {
                            MoneyLensError
                        } else {
                            MoneyLensSuccess
                        }
                    )

                    if (category.defaultCategory) {
                        RemoteCategoryBadge(
                            label = "Mặc định",
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }

                    if (category.archived) {
                        RemoteCategoryBadge(
                            label = "Lưu trữ",
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (category.systemCategory) {
                Icon(
                    Icons.Default.Lock,
                    contentDescription = "Danh mục hệ thống chỉ đọc",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            } else {
                IconButton(
                    onClick = onArchiveToggle,
                    enabled = enabled,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = if (category.archived) Icons.Default.Unarchive else Icons.Default.Archive,
                        contentDescription = if (category.archived) "Khôi phục danh mục" else "Lưu trữ danh mục",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                FigmaAsset("49d69.svg", Modifier.size(17.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemoteCategoryEditorSheet(
    draft: RemoteCategoryDraft,
    editingCategory: RemoteFinanceCategory?,
    mutationPhase: RemoteCategoryMutationPhase,
    onNameChange: (String) -> Unit,
    onTypeChange: (RemoteCategoryType) -> Unit,
    onIconChange: (String) -> Unit,
    onColorChange: (String) -> Unit,
    onDefaultChange: (Boolean) -> Unit,
    onSave: () -> Unit,
    onArchiveToggle: (RemoteFinanceCategory) -> Unit,
    onDismiss: () -> Unit
) {
    val isSubmitting = mutationPhase is RemoteCategoryMutationPhase.Submitting
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !isSubmitting || it != SheetValue.Hidden }
    )
    val selectedColor = parseRemoteCategoryColor(draft.colorHex, draft.categoryId ?: 0L)

    ModalBottomSheet(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (draft.mode == RemoteCategoryEditorMode.CREATE) {
                    "Thêm danh mục máy chủ"
                } else {
                    "Sửa danh mục máy chủ"
                },
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = if (draft.isArchived) {
                    "Danh mục này đang được lưu trữ trên máy chủ."
                } else {
                    "Đồng bộ trực tiếp lên tài khoản MoneyLens của bạn."
                },
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = draft.name,
                onValueChange = { if (it.length <= MAX_REMOTE_CATEGORY_NAME_LENGTH) onNameChange(it) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Tên danh mục") },
                supportingText = {
                    Text("${draft.name.length}/$MAX_REMOTE_CATEGORY_NAME_LENGTH ký tự", fontSize = 11.sp)
                },
                singleLine = true,
                enabled = !isSubmitting,
                shape = RoundedCornerShape(13.dp)
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(RemoteCategoryType.EXPENSE, RemoteCategoryType.INCOME).forEach { option ->
                    FilterChip(
                        selected = draft.type == option,
                        onClick = { onTypeChange(option) },
                        enabled = !isSubmitting,
                        label = { Text(if (option == RemoteCategoryType.EXPENSE) "Chi tiêu" else "Thu nhập") },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Text("Chọn biểu tượng", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(REMOTE_CATEGORY_ICON_OPTIONS) { choice ->
                    Surface(
                        onClick = { if (!isSubmitting) onIconChange(choice) },
                        modifier = Modifier.size(48.dp),
                        shape = RoundedCornerShape(13.dp),
                        color = selectedColor,
                        border = if (draft.iconKey == choice) {
                            BorderStroke(2.dp, MaterialTheme.colorScheme.secondary)
                        } else {
                            null
                        }
                    ) {
                        Box(
                            modifier = Modifier.semantics {
                                contentDescription = "Biểu tượng máy chủ $choice"
                                selected = draft.iconKey == choice
                            },
                            contentAlignment = Alignment.Center
                        ) {
                            FigmaAsset(categoryAsset(choice), Modifier.size(22.dp))
                        }
                    }
                }
            }

            Text("Màu sắc danh mục", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(REMOTE_CATEGORY_PALETTE_HEX) { index, hex ->
                    val swatchColor = parseRemoteCategoryColor(hex, index.toLong())
                    val isSelected = draft.colorHex.equals(hex, ignoreCase = true)
                    Surface(
                        onClick = { if (!isSubmitting) onColorChange(hex) },
                        modifier = Modifier.size(42.dp),
                        shape = CircleShape,
                        color = swatchColor,
                        border = if (isSelected) {
                            BorderStroke(2.dp, MaterialTheme.colorScheme.secondary)
                        } else {
                            null
                        }
                    ) {
                        Box(
                            modifier = Modifier.semantics {
                                contentDescription = "Màu danh mục máy chủ ${index + 1}"
                                selected = isSelected
                            }
                        )
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Dùng làm danh mục mặc định", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    if (draft.type != RemoteCategoryType.EXPENSE || draft.isArchived) {
                        Text(
                            text = if (draft.isArchived) {
                                "Danh mục đã lưu trữ không thể đặt làm mặc định."
                            } else {
                                "Chỉ áp dụng cho danh mục chi tiêu."
                            },
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = draft.defaultCategory && draft.type == RemoteCategoryType.EXPENSE && !draft.isArchived,
                    enabled = !isSubmitting && draft.type == RemoteCategoryType.EXPENSE && !draft.isArchived,
                    onCheckedChange = onDefaultChange
                )
            }

            val inlineError = when (mutationPhase) {
                is RemoteCategoryMutationPhase.ValidationError -> mutationPhase.message
                is RemoteCategoryMutationPhase.Rejected -> mutationPhase.message
                RemoteCategoryMutationPhase.NetworkError ->
                    "Mất kết nối mạng. Không rõ máy chủ đã lưu thay đổi hay chưa — hãy làm mới danh sách trước khi gửi lại."
                is RemoteCategoryMutationPhase.SessionChanged -> mutationPhase.message
                else -> null
            }
            inlineError?.let { msg ->
                Text(msg, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            }

            Button(
                onClick = onSave,
                enabled = !isSubmitting,
                colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(if (isSubmitting) "Đang lưu..." else "Lưu danh mục")
            }

            if (draft.mode == RemoteCategoryEditorMode.EDIT && editingCategory != null) {
                MoneyLensTextButton(
                    onClick = { onArchiveToggle(editingCategory) },
                    enabled = !isSubmitting,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (editingCategory.archived) "Khôi phục danh mục" else "Lưu trữ danh mục",
                        color = if (editingCategory.archived) MoneyLensPurple else MaterialTheme.colorScheme.error
                    )
                }
            }

            MoneyLensTextButton(
                onClick = onDismiss,
                enabled = !isSubmitting,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Hủy")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun RemoteCategoryArchiveConfirmDialog(
    prompt: RemoteCategoryArchivePrompt,
    isSubmitting: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        title = {
            Text(
                if (prompt.targetArchived) "Xác nhận lưu trữ danh mục?" else "Khôi phục danh mục?"
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Danh mục: \"${prompt.category.name}\"", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text(
                    text = if (prompt.targetArchived) {
                        "Danh mục sẽ bị ẩn khỏi bộ chọn mặc định khi tạo giao dịch mới, nhưng toàn bộ giao dịch lịch sử vẫn được giữ nguyên."
                    } else {
                        "Danh mục sẽ hoạt động trở lại trên máy chủ và có thể chọn khi tạo giao dịch hoặc ngân sách."
                    },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isSubmitting,
                colors = if (prompt.targetArchived) {
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                } else {
                    ButtonDefaults.buttonColors(containerColor = MoneyLensPurple)
                }
            ) {
                Text(
                    when {
                        isSubmitting -> "Đang xử lý..."
                        prompt.targetArchived -> "Lưu trữ"
                        else -> "Khôi phục"
                    }
                )
            }
        },
        dismissButton = {
            MoneyLensTextButton(onClick = onDismiss, enabled = !isSubmitting) {
                Text("Hủy")
            }
        }
    )
}

@Composable
private fun RemoteCategoryBadge(
    label: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(shape = RoundedCornerShape(6.dp), color = containerColor) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

internal fun remoteCategoryAssetName(iconKey: String?): String {
    return when (iconKey?.trim()?.lowercase()) {
        "food", "bag", "car", "home", "game", "health", "study", "wallet", "other" ->
            categoryAsset(iconKey.trim().lowercase())
        else -> categoryAsset("other") // Safe fallback icon for unsupported or null server iconKey
    }
}

internal fun parseRemoteCategoryColor(colorHex: String?, categoryId: Long): Color {
    if (colorHex != null) {
        val hex = colorHex.removePrefix("#")
        if (hex.length == 6) {
            val rgb = hex.toLongOrNull(16)
            if (rgb != null) {
                return Color(0xFF000000L or rgb)
            }
        }
    }
    return categoryBackgrounds[(categoryId % categoryBackgrounds.size).toInt().coerceIn(0, categoryBackgrounds.lastIndex)]
}
