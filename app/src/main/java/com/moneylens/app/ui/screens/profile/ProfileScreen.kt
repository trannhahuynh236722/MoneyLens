package com.moneylens.app.ui.screens.profile

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.moneylens.app.R
import com.moneylens.app.data.*
import com.moneylens.app.ui.components.*
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.theme.AppearanceMode
import com.moneylens.app.ui.theme.LocalAppearanceSettings
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    onLogin: (() -> Unit)? = null,
    onFinance: (() -> Unit)? = null,
    onCategories: (() -> Unit)? = null,
    onSavingsGoals: (() -> Unit)? = null,
    onReplayIntroduction: () -> Unit = {},
    onNotifications: () -> Unit = {},
    onPrivacy: () -> Unit = {},
    onSecurity: () -> Unit = {},
    onInbox: () -> Unit = {}
) {
    val store = LocalTransactionStore.current
    val appearance = LocalAppearanceSettings.current
    val context = LocalContext.current
    var notice by remember { mutableStateOf<String?>(null) }
    var themeSheet by remember { mutableStateOf(false) }
    var exportSnapshot by remember { mutableStateOf<String?>(null) }
    var exporting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val payload = exportSnapshot ?: return@rememberLauncherForActivityResult
        if (uri != null) {
            exporting = true
            scope.launch {
                val ok = writeCsvToUri(context, uri, payload)
                exporting = false
                notice = if (ok) "Đã xuất CSV giao dịch thành công." else "Không ghi được file CSV. Vui lòng thử lại."
            }
        }
    }

    MoneyLensBackground {
        DashboardArtwork()
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(22.dp, 26.dp, 22.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("Tài khoản", fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 6.dp))
                Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Image(painterResource(R.drawable.moneylens_login_cat), null, Modifier.size(54.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Bạn của MoneyLens", fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold)
                                Text("Dữ liệu lưu cục bộ trên thiết bị", fontSize = 10.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Text("Đăng nhập để đồng bộ dữ liệu và dùng các tính năng AI nâng cao.",
                            fontSize = 11.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 10.dp))
                        Button(onClick = { onLogin?.invoke() ?: run { notice = "Màn hình đăng nhập đang kết nối máy chủ." } },
                            modifier = Modifier.padding(top = 12.dp).fillMaxWidth().height(44.dp),
                            shape = RoundedCornerShape(14.dp)) {
                            Text("Đăng nhập / Đăng ký", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            item {
                Text("Quản lý tài chính", fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 3.dp, top = 4.dp))
            }
            item {
                Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                        ProfileItem("Tùy chọn tài chính", "Tiền tệ, thời gian, ví mặc định", "dbce8.svg", Color(0xFFFCEDCD), { onFinance?.invoke() ?: run { notice = "Tùy chọn tài chính đang được hoàn thiện. Hiện ứng dụng sử dụng VND, tuần bắt đầu Thứ Hai và kỳ tháng từ ngày 01." } })
                        ProfileDivider()
                        ProfileItem("Danh mục chi tiêu", "Quản lý nhóm thu và chi", "8da19.svg", Color(0xFFE8F0FF), { onCategories?.invoke() ?: run { notice = "Quản lý danh mục đang được hoàn thiện. Bạn vẫn có thể chọn danh mục khi thêm giao dịch và tùy chỉnh Thêm nhanh ở Home." } })
                        ProfileDivider()
                        ProfileItem("Mục tiêu tiết kiệm", "Theo dõi mục tiêu của bạn", "232e6.svg", Color(0xFFE5F5ED),
                            { onSavingsGoals?.invoke() ?: run { notice = "Mục tiêu tiết kiệm chưa được kết nối." } })
                    }
                }
            }
            item {
                Text("Cài đặt & quyền riêng tư", fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 3.dp))
            }
            item {
                Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                        ProfileItem("Thông báo", "Quản lý quyền nhận thông báo", "73ea8.svg", Color(0xFFEEE7FF), onNotifications)
                        ProfileDivider()
                        ProfileItem("Bảo mật", "Mật khẩu và khóa ứng dụng", "c6e1c.svg", Color(0xFFE5F5ED),
                            onSecurity)
                        ProfileDivider()
                        ProfileItem("Snap Inbox", "Ảnh hóa đơn chờ xử lý", "9e25e.svg", Color(0xFFEDE9FC), onInbox)
                        ProfileDivider()
                        ProfileItem("AI & Quyền riêng tư", "Kiểm soát dữ liệu và AI", "0cc2e.svg", Color(0xFFEDE9FC), onPrivacy)
                        ProfileDivider()
                        ProfileItem("Giao diện & Hiển thị", appearance?.mode?.label ?: "Theo hệ thống", "2dbc3.svg", Color(0xFFF7E3EE), { themeSheet = true })
                        ProfileDivider()
                        ProfileItem(if (exporting) "Đang xuất dữ liệu…" else "Xuất dữ liệu", "CSV giao dịch trên thiết bị", "9e25e.svg", Color(0xFFFFF3DC), {
                            if (!exporting && !store.loading && store.error == null) {
                                exportSnapshot = transactionsCsv(store.transactions)
                                export.launch("MoneyLens-${java.time.LocalDate.now()}.csv")
                            } else if (store.error != null) notice = store.error
                        })
                    }
                }
            }
            item {
                Text("Giao dịch được lưu trên thiết bị. Đồng bộ và xác thực chưa kết nối máy chủ.",
                    fontSize = 10.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp))
                MoneyLensTextButton(onClick = onReplayIntroduction) { Text("Xem lại giới thiệu", fontSize = 11.sp) }
            }
        }
    }
    notice?.let { MoneyLensNotice(it) { notice = null } }
    if (themeSheet) ModalBottomSheet(onDismissRequest = { themeSheet = false }) {
        Column(Modifier.fillMaxWidth().padding(22.dp)) {
            Text("Giao diện & Hiển thị", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("Chọn giao diện phù hợp với bạn", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            AppearanceMode.entries.forEach { mode ->
                Surface(onClick = {
                    scope.launch {
                        if (appearance?.select(mode) == true) themeSheet = false
                        else notice = "Không lưu được giao diện. Vui lòng thử lại."
                    }
                }, color = Color.Transparent) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = appearance?.mode == mode, onClick = null)
                        Text(mode.label, Modifier.padding(start = 12.dp))
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ProfileItem(title: String, subtitle: String, asset: String, background: Color, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            Surface(shape = RoundedCornerShape(11.dp), color = background) {
                FigmaAsset(asset, Modifier.padding(9.dp).size(17.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, fontSize = 10.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FigmaAsset("0317e.svg", Modifier.padding(end = 8.dp).size(5.dp, 9.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ProfileDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 6.dp, vertical = 2.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = .25f))
}

private fun writeCsvToUri(context: Context, uri: android.net.Uri, payload: String): Boolean {
    return runCatching {
        context.contentResolver.openOutputStream(uri)?.use { stream ->
            stream.write(payload.toByteArray(Charsets.UTF_8))
        } != null
    }.getOrDefault(false)
}

private fun transactionsCsv(items: List<TransactionUi>): String {
    val builder = StringBuilder()
    builder.append("id,title,category,amount,type,date,time,merchant,iconKey\n")
    items.forEach { item ->
        builder.append("${item.id},\"${item.title.replace("\"", "\"\"")}\",\"${item.category}\",${item.amount},${item.type.name},${item.dateLabel},${item.time},\"${(item.merchant ?: "").replace("\"", "\"\"")}\",${item.iconKey}\n")
    }
    return builder.toString()
}
