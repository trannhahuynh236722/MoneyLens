package com.moneylens.app.ui.screens.profile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.moneylens.app.ui.components.*
import com.moneylens.app.ui.screens.savings.SavingsReminder

/** Permission reflects Android state. Reminder scheduling is deliberately unavailable. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationSettingsScreen(onBack: () -> Unit, onPermission: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var permissionGranted by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }
    DisposableEffect(owner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) permissionGranted = NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    var notice by remember { mutableStateOf<String?>(null) }
    var quiet by remember { mutableStateOf(false) }
    var savingsEnabled by remember { mutableStateOf(SavingsReminder.enabled(context)) }
    var reminderHour by remember { mutableIntStateOf(SavingsReminder.hour(context)) }
    var reminderMinute by remember { mutableIntStateOf(SavingsReminder.minute(context)) }
    MoneyLensBackground {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(23.dp, 16.dp, 23.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.semantics { contentDescription = "Quay lại" }) {
                        FigmaAsset("e254c.svg", Modifier.size(10.dp, 19.dp), MaterialTheme.colorScheme.onSurface)
                    }
                    Text("Cài đặt thông báo", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
                Text("Chọn điều bạn muốn MoneyLens nhắc nhở", fontSize = 11.3.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item { Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = .85f)) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("NHẮC NHỞ THÔNG MINH", fontSize = 9.1.sp, color = MaterialTheme.colorScheme.secondary)
                        Text("Nhẹ nhàng, đúng lúc", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Text("Giữ kế hoạch chi tiêu\nluôn trong tầm tay bạn", fontSize = 10.2.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Box(Modifier.size(82.dp)) {
                        FigmaAsset("8116d.svg", Modifier.fillMaxSize())
                        FigmaAsset("moneylens_buddy_white.png", Modifier.align(Alignment.Center).size(77.dp, 78.dp))
                        FigmaAsset("1a09f.svg", Modifier.align(Alignment.TopEnd).size(14.dp))
                    }
                }
            } }
            item { Surface(onClick = onPermission, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    FigmaAsset("1a09f.svg", Modifier.size(24.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text("Quyền thông báo", fontSize = 11.4.sp, fontWeight = FontWeight.Bold)
                        Text("Quản lý quyền Android", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(if (permissionGranted) "Đã cấp quyền" else "Chưa cấp quyền", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } }
            item {
                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Nhắc mục tiêu tiết kiệm mỗi ngày", fontWeight = FontWeight.Bold)
                                Text("Một lời nhắc nhẹ nhàng, không chứa dữ liệu tài khoản", fontSize = 11.sp)
                            }
                            Switch(checked = savingsEnabled, onCheckedChange = {
                                SavingsReminder.set(context, it, reminderHour, reminderMinute)
                                savingsEnabled = it
                            })
                        }
                        TextButton(onClick = {
                            android.app.TimePickerDialog(context, { _, h, m ->
                                reminderHour = h; reminderMinute = m
                                SavingsReminder.set(context, savingsEnabled, h, m)
                            }, reminderHour, reminderMinute, true).show()
                        }) { Text("Giờ nhắc: %02d:%02d".format(reminderHour, reminderMinute)) }
                    }
                }
            }
            item { Row(Modifier.fillMaxWidth()) { Text("Nhắc nhở cho bạn", Modifier.weight(1f), fontSize = 16.2.sp, fontWeight = FontWeight.Bold); Text("3 loại", fontSize = 10.2.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
            item { Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    val rows = listOf(
                        Triple("Giao dịch", "Khi có khoản thu / chi mới", "ac435.svg"),
                        Triple("Ngân sách", "Khi sắp chạm giới hạn chi", "06fd5.svg"),
                        Triple("Tổng kết hằng tuần", "Báo cáo ngắn mỗi cuối tuần", "063e8.svg"))
                    val tiles = listOf("c6cec.svg", "17796.svg", "b3516.svg", "112f6.svg")
                    rows.forEachIndexed { index, (title, subtitle, icon) ->
                        NotificationRow(title, subtitle, icon, tiles[index]) { notice = "$title: chưa hỗ trợ lịch nhắc nhở. Không có thông báo nào được lên lịch." }
                        if (index < 3) HorizontalDivider(Modifier.padding(start = 48.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = .3f))
                    }
                }
            } }
            item { Text("Lựa chọn khác", fontSize = 16.2.sp, fontWeight = FontWeight.Bold) }
            item { Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    NotificationRow("Giờ yên tĩnh", "Chưa hỗ trợ • Chưa đặt lịch", "b7ca3.svg", "81647.svg") { quiet = true }
                    HorizontalDivider(Modifier.padding(start = 48.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = .3f))
                    NotificationRow("Tin mới & cập nhật", "Thông tin về tính năng mới", "4952d.svg", "553e9.svg") { notice = "Tin mới & cập nhật chưa hỗ trợ. Không đăng ký nhận tin." }
                }
            } }
            item { Button(onClick = { notice = "Cài đặt nhắc mục tiêu đã được lưu tự động. Các loại thông báo khác chưa hỗ trợ lịch nhắc." },
                modifier = Modifier.fillMaxWidth().heightIn(min = 53.dp), shape = RoundedCornerShape(14.dp)) { Text("Lưu thay đổi", fontWeight = FontWeight.Bold) } }
            item { Text("Nhắc mục tiêu tiết kiệm được lưu trên thiết bị. Quyền thông báo Android được quản lý riêng.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    notice?.let { MoneyLensNotice(it) { notice = null } }
    if (quiet) ModalBottomSheet(onDismissRequest = { quiet = false }) {
        Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Giờ yên tĩnh", style = MaterialTheme.typography.titleLarge)
            Text("Chưa hỗ trợ lịch nhắc nhở và giờ yên tĩnh. Chưa có khoảng thời gian nào được áp dụng.")
            MoneyLensTextButton(onClick = { quiet = false }) { Text("Đóng") }
        }
    }
}

@Composable
private fun NotificationRow(title: String, subtitle: String, icon: String, tile: String, onClick: () -> Unit) {
    Surface(onClick = onClick, color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().heightIn(min = 57.dp).padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            Box(Modifier.size(37.dp), contentAlignment = Alignment.Center) { FigmaAsset(tile, Modifier.fillMaxSize()); FigmaAsset(icon, Modifier.size(20.dp)) }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 12.1.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Chưa hỗ trợ", Modifier.widthIn(max = 55.dp), fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
