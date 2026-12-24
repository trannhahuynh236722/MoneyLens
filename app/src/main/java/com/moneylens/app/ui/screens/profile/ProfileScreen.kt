package com.moneylens.app.ui.screens.profile

import com.moneylens.app.buddy.ui.buddyAvoid
import com.moneylens.app.buddy.ui.BuddyProtectedText as Text
import androidx.compose.ui.platform.testTag

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moneylens.app.R
import com.moneylens.app.data.*
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.ui.components.*
import com.moneylens.app.ui.screens.auth.AuthViewModel
import com.moneylens.app.ui.theme.AppearanceMode
import com.moneylens.app.ui.theme.LocalAppearanceSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    onLogin: (() -> Unit)? = null,
    onFinance: (() -> Unit)? = null,
    onCategories: (() -> Unit)? = null,
    onSavingsGoals: (() -> Unit)? = null,
    onReplayIntroduction: () -> Unit = {},
    onReplayBuddyTour: () -> Unit = {},
    onNotifications: () -> Unit = {},
    onPrivacy: () -> Unit = {},
    onSecurity: () -> Unit = {},
    onInbox: () -> Unit = {},
    onRemoteTransactions: (() -> Unit)? = null,
    authViewModel: AuthViewModel = viewModel()
) {

    // =====================================================
    // 1. DATA & SESSION
    // =====================================================

    val store = LocalTransactionStore.current
    val appearance = LocalAppearanceSettings.current
    val context = LocalContext.current

    // Theo dõi tài khoản đã đăng nhập
    val currentUser = AuthSessionStore.currentUser

    var notice by remember {
        mutableStateOf<String?>(null)
    }

    var showLogoutConfirm by remember {
        mutableStateOf(false)
    }

    var themeSheet by remember {
        mutableStateOf(false)
    }

    var exportSnapshot by remember {
        mutableStateOf<String?>(null)
    }

    var exporting by remember {
        mutableStateOf(false)
    }

    val scope = rememberCoroutineScope()

    // =====================================================
    // 2. EXPORT CSV
    // =====================================================

    val export = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        val payload = exportSnapshot
        exportSnapshot = null

        if (uri != null && payload != null && !exporting) {
            exporting = true

            scope.launch {
                val ok = writeCsvToUri(
                    context,
                    uri,
                    payload
                )

                exporting = false

                notice = if (ok) {
                    "Đã xuất CSV giao dịch thành công."
                } else {
                    "Không ghi được file CSV. Vui lòng thử lại."
                }
            }
        }
    }

    // =====================================================
    // 3. PROFILE UI
    // =====================================================

    MoneyLensBackground {

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                22.dp,
                26.dp,
                22.dp,
                24.dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {

            // =================================================
            // ACCOUNT
            // =================================================

            item {

                Text(
                    text = "Tài khoản",
                    fontSize = 24.sp,
                    lineHeight = 32.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.buddyAvoid().padding(bottom = 6.dp)
                )

                Surface(
                    modifier = Modifier,
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {

                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {

                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Outlined.Person,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                            }

                            Column(
                                modifier = Modifier.weight(1f)
                            ) {

                                // Tên tài khoản
                                Text(
                                    text = currentUser?.fullName
                                        ?: "Bạn của MoneyLens",
                                    fontSize = 15.sp,
                                    lineHeight = 22.sp,
                                    fontWeight = FontWeight.Bold
                                )

                                // Email tài khoản
                                Text(
                                    text = currentUser?.email
                                        ?: "Dữ liệu lưu cục bộ trên thiết bị",
                                    fontSize = 10.sp,
                                    lineHeight = 15.sp,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant
                                )
                            }
                        }

                        // Chỉ hiển thị thông báo khi chưa đăng nhập
                        if (currentUser == null) {

                            Text(
                                text = "Đăng nhập để sử dụng tài khoản MoneyLens. " +
                                        "Tính năng đồng bộ dữ liệu và AI nâng cao " +
                                        "đang được phát triển.",
                                fontSize = 11.sp,
                                lineHeight = 17.sp,
                                color = MaterialTheme.colorScheme
                                    .onSurfaceVariant,
                                modifier = Modifier.padding(top = 10.dp)
                            )
                        }

                        // =================================================
                        // LOGIN / LOGOUT BUTTON
                        // =================================================

                        Button(
                            onClick = {

                                if (currentUser != null) {

                                    // Xác nhận đăng xuất tài khoản
                                    showLogoutConfirm = true

                                } else {

                                    // Điều hướng đến LoginScreen
                                    onLogin?.invoke() ?: run {

                                        notice =
                                            "Màn hình đăng nhập đang kết nối máy chủ."
                                    }
                                }
                            },
                            enabled = !authViewModel.busy,
                            modifier = Modifier
                                .padding(top = 12.dp)
                                .buddyAvoid().fillMaxWidth()
                                .height(44.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) {

                            if (authViewModel.busy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text(
                                    text = if (currentUser != null) {
                                        "Đăng xuất"
                                    } else {
                                        "Đăng nhập / Đăng ký"
                                    },
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // =================================================
            // FINANCE MANAGEMENT TITLE
            // =================================================

            item {

                Text(
                    text = "Quản lý tài chính",
                    fontSize = 17.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(
                        start = 3.dp,
                        top = 4.dp
                    )
                )
            }

            // =================================================
            // FINANCE MANAGEMENT CARD
            // =================================================

            item {

                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {

                    Column(
                        modifier = Modifier.padding(
                            horizontal = 10.dp,
                            vertical = 4.dp
                        )
                    ) {

                        ProfileItem(
                            title = "Tùy chọn tài chính",
                            subtitle = "Tiền tệ, thời gian, ví mặc định",
                            asset = "dbce8.svg",
                            background = Color(0xFFFCEDCD),
                            onClick = {

                                onFinance?.invoke() ?: run {

                                    notice =
                                        "Tùy chọn tài chính đang được hoàn thiện. " +
                                                "Hiện ứng dụng sử dụng VND, " +
                                                "tuần bắt đầu Thứ Hai và kỳ tháng từ ngày 01."
                                }
                            }
                        )

                        ProfileDivider()

                        ProfileItem(
                            title = "Danh mục chi tiêu",
                            subtitle = "Quản lý nhóm thu và chi",
                            asset = "8da19.svg",
                            background = Color(0xFFE8F0FF),
                            onClick = {

                                onCategories?.invoke() ?: run {

                                    notice =
                                        "Quản lý danh mục đang được hoàn thiện. " +
                                                "Bạn vẫn có thể chọn danh mục khi thêm giao dịch " +
                                                "và tùy chỉnh Thêm nhanh ở Home."
                                }
                            }
                        )

                        ProfileDivider()

                        ProfileItem(
                            title = "Mục tiêu tiết kiệm",
                            subtitle = "Theo dõi mục tiêu của bạn",
                            asset = "232e6.svg",
                            background = Color(0xFFE5F5ED),
                            onClick = {

                                onSavingsGoals?.invoke() ?: run {

                                    notice =
                                        "Mục tiêu tiết kiệm chưa được kết nối."
                                }
                            }
                        )

                        ProfileDivider()

                        ProfileItem(
                            title = "Giao dịch máy chủ",
                            subtitle = "Xem giao dịch đồng bộ trên đám mây (Chỉ đọc)",
                            asset = "a118e.svg",
                            background = Color(0xFFF0E5FF),
                            onClick = {
                                onRemoteTransactions?.invoke()
                            }
                        )
                    }
                }
            }

            // =================================================
            // SETTINGS TITLE
            // =================================================

            item {

                Text(
                    text = "Cài đặt & quyền riêng tư",
                    fontSize = 17.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 3.dp)
                )
            }

            // =================================================
            // SETTINGS CARD
            // =================================================

            item {

                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {

                    Column(
                        modifier = Modifier.padding(
                            horizontal = 10.dp,
                            vertical = 4.dp
                        )
                    ) {

                        ProfileItem(
                            "Thông báo",
                            "Quản lý quyền nhận thông báo",
                            "73ea8.svg",
                            Color(0xFFEEE7FF),
                            onNotifications
                        )

                        ProfileDivider()

                        ProfileItem(
                            "Bảo mật",
                            "Mật khẩu và khóa ứng dụng",
                            "c6e1c.svg",
                            Color(0xFFE5F5ED),
                            onSecurity
                        )

                        ProfileDivider()

                        ProfileItem(
                            "Snap Inbox",
                            "Ảnh hóa đơn chờ xử lý",
                            "9e25e.svg",
                            Color(0xFFEDE9FC),
                            onInbox
                        )

                        ProfileDivider()

                        ProfileItem(
                            "AI & Quyền riêng tư",
                            "Kiểm soát dữ liệu và AI",
                            "0cc2e.svg",
                            Color(0xFFEDE9FC),
                            onPrivacy
                        )

                        ProfileDivider()

                        ProfileItem(
                            title = "Giao diện & Hiển thị",
                            subtitle = appearance?.mode?.label
                                ?: "Theo hệ thống",
                            asset = "2dbc3.svg",
                            background = Color(0xFFF7E3EE),
                            onClick = {
                                themeSheet = true
                            }
                        )

                        if (com.moneylens.app.BuildConfig.DEBUG) {
                            val buddyPrefsStore = remember(context) {
                                com.moneylens.app.buddy.BuddyPreferencesStore.getInstance(context)
                            }
                            val buddyPrefs by buddyPrefsStore.state.collectAsState()
                            ProfileDivider()
                            Row(
                                modifier = Modifier
                                    .buddyAvoid().fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Trợ lý Buddy toàn ứng dụng",
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Hiển thị Buddy V2 nổi (Debug)",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    modifier = Modifier.testTag("buddy-global-toggle"),
                                    checked = buddyPrefs.enabled,
                                    onCheckedChange = { buddyPrefsStore.setEnabled(it) }
                                )
                            }
                            Row(
                                Modifier.buddyAvoid().fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("Giọng nói Buddy", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Text("Đọc câu trả lời bằng giọng có sẵn trên thiết bị", fontSize = 12.sp)
                                }
                                Switch(
                                    modifier = Modifier.testTag("buddy-voice-toggle"),
                                    checked = buddyPrefs.voiceEnabled,
                                    enabled = buddyPrefs.enabled,
                                    onCheckedChange = buddyPrefsStore::setVoiceEnabled
                                )
                            }
                            androidx.compose.material3.TextButton(
                                modifier = Modifier.buddyAvoid().padding(horizontal = 8.dp),
                                enabled = buddyPrefs.enabled,
                                onClick = {
                                    buddyPrefsStore.setTourCompleted(false)
                                    onReplayBuddyTour()
                                }
                            ) { Text("Xem lại hướng dẫn Buddy") }
                        }

                        ProfileDivider()

                        ProfileItem(
                            title = if (exporting) {
                                "Đang xuất dữ liệu…"
                            } else {
                                "Xuất dữ liệu"
                            },
                            subtitle = "CSV giao dịch trên thiết bị",
                            asset = "9e25e.svg",
                            background = Color(0xFFFFF3DC),
                            onClick = {

                                if (
                                    !exporting &&
                                    !store.loading &&
                                    store.error == null
                                ) {

                                    exportSnapshot = transactionsCsv(
                                        store.transactions
                                    )

                                    export.launch(
                                        "MoneyLens-${java.time.LocalDate.now()}.csv"
                                    )

                                } else if (store.loading) {

                                    notice = "Đang tải dữ liệu giao dịch. Vui lòng thử lại."

                                } else if (store.error != null) {

                                    notice = store.error
                                }
                            }
                        )
                    }
                }
            }

            // =================================================
            // LOCAL DATA INFORMATION
            // =================================================

            item {

                Text(
                    text = "Giao dịch hiện được lưu trên thiết bị. " +
                            "Tính năng đồng bộ dữ liệu đang được phát triển.",
                    fontSize = 10.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )

                MoneyLensTextButton(
                    onClick = onReplayIntroduction
                ) {

                    Text(
                        text = "Xem lại giới thiệu",
                        fontSize = 11.sp
                    )
                }
            }
        }
    }

    // =====================================================
    // 4. NOTIFICATION & LOGOUT CONFIRMATION
    // =====================================================

    notice?.let {

        MoneyLensNotice(it) {
            notice = null
        }
    }

    authViewModel.message?.let { authMsg ->
        MoneyLensNotice(authMsg) {
            authViewModel.dismissMessage()
        }
    }

    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            title = { Text("Đăng xuất tài khoản?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Phiên đăng nhập trên thiết bị sẽ bị xóa. Dữ liệu cục bộ (giao dịch, ví, ngân sách, mục tiêu tiết kiệm, ảnh hóa đơn) vẫn được giữ nguyên."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLogoutConfirm = false
                        authViewModel.logout()
                    }
                ) {
                    Text("Đăng xuất", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirm = false }) {
                    Text("Hủy")
                }
            }
        )
    }

    // =====================================================
    // 5. THEME BOTTOM SHEET
    // =====================================================

    if (themeSheet) {

        ModalBottomSheet(
            onDismissRequest = {
                themeSheet = false
            }
        ) {

            Column(
                modifier = Modifier
                    .buddyAvoid().fillMaxWidth()
                    .padding(22.dp)
            ) {

                Text(
                    text = "Giao diện & Hiển thị",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    text = "Chọn giao diện phù hợp với bạn",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                AppearanceMode.entries.forEach { mode ->

                    Surface(
                        onClick = {

                            scope.launch {

                                if (
                                    appearance?.select(mode) == true
                                ) {

                                    themeSheet = false

                                } else {

                                    notice =
                                        "Không lưu được giao diện. Vui lòng thử lại."
                                }
                            }
                        },
                        color = Color.Transparent
                    ) {

                        Row(
                            modifier = Modifier
                                .buddyAvoid().fillMaxWidth()
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {

                            RadioButton(
                                selected = appearance?.mode == mode,
                                onClick = null
                            )

                            Text(
                                text = mode.label,
                                modifier = Modifier.padding(start = 12.dp)
                            )
                        }
                    }
                }

                Spacer(
                    modifier = Modifier.height(24.dp)
                )
            }
        }
    }
}

// =====================================================
// REUSABLE PROFILE ITEM
// =====================================================

@Composable
private fun ProfileItem(
    title: String,
    subtitle: String,
    asset: String,
    background: Color,
    onClick: () -> Unit
) {

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface
    ) {

        Row(
            modifier = Modifier
                .buddyAvoid().fillMaxWidth()
                .heightIn(min = 50.dp)
                .padding(vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp)
        ) {

            Surface(
                shape = RoundedCornerShape(11.dp),
                color = background
            ) {

                FigmaAsset(
                    asset,
                    Modifier
                        .padding(9.dp)
                        .size(17.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f)
            ) {

                Text(
                    text = title,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    text = subtitle,
                    fontSize = 10.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            FigmaAsset(
                "0317e.svg",
                Modifier
                    .padding(end = 8.dp)
                    .size(5.dp, 9.dp),
                MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// =====================================================
// PROFILE DIVIDER
// =====================================================

@Composable
private fun ProfileDivider() {

    HorizontalDivider(
        modifier = Modifier.padding(
            horizontal = 6.dp,
            vertical = 2.dp
        ),
        color = MaterialTheme.colorScheme.outline.copy(
            alpha = 0.25f
        )
    )
}

// =====================================================
// WRITE CSV
// =====================================================

private suspend fun writeCsvToUri(
    context: Context,
    uri: android.net.Uri,
    payload: String
): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val stream = context.contentResolver.openOutputStream(uri, "wt")
            ?: context.contentResolver.openOutputStream(uri)
            ?: return@runCatching false

        stream.use { output ->
            output.write(payload.toByteArray(Charsets.UTF_8))
            output.flush()
        }
        true
    }.getOrDefault(false)
}