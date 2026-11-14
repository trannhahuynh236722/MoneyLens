package com.moneylens.app.ui.screens.profile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.ui.components.*

@Composable
fun AccountSecurityScreen(onBack: () -> Unit) {
    var notice by remember { mutableStateOf<String?>(null) }
    MoneyLensBackground {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp, 16.dp, 18.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.width(30.dp).then(Modifier.semantics { contentDescription = "Quay lại" })) { Group3Asset("e254c.svg", Modifier.size(12.dp, 22.dp), MaterialTheme.colorScheme.onSurface) }
                Text("Bảo mật tài khoản", fontSize = 21.sp, fontWeight = FontWeight.Bold)
            } }
            item { Surface(shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = .85f)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 154.dp).padding(horizontal = 18.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Tài khoản của bạn\nChưa bật bảo vệ", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Text("Bảo mật chưa được cấu hình", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(14.dp))
                        Text("Chế độ cục bộ. Khóa ứng dụng và xác thực chưa được hỗ trợ.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Box(Modifier.size(110.dp, 116.dp)) {
                        Group3Asset("a0d5a.svg", Modifier.align(Alignment.TopEnd).size(94.dp))
                        Group3Asset("7634f.svg", Modifier.align(Alignment.TopEnd).padding(top = 15.dp, end = 17.dp).size(62.dp, 79.dp))
                        Group3Asset("d9772.svg", Modifier.align(Alignment.TopEnd).padding(top = 38.dp, end = 39.dp).size(17.dp, 22.dp))
                        Group3Asset("58a60.png", Modifier.align(Alignment.BottomStart).size(83.dp, 84.dp))
                    }
                }
            } }
            item { Text("Cài đặt bảo mật", fontSize = 17.sp, fontWeight = FontWeight.Bold) }
            item { MoneyLensCard {
                val rows = listOf(
                    Triple("Đổi mật khẩu", "Cập nhật mật khẩu định kỳ", "7a801.svg"),
                    Triple("Khóa bằng sinh trắc học", "Vân tay hoặc khuôn mặt", "9c4fd.svg"),
                    Triple("Xác thực 2 bước", "Bảo vệ thêm với mã xác minh", "7bbf8.svg"),
                    Triple("Nhận cảnh báo đăng nhập", "Thông báo khi có thiết bị lạ", "a118e.svg"),
                    Triple("Thiết bị đã đăng nhập", "Quản lý thiết bị của bạn", "37105.svg"))
                rows.forEachIndexed { index, (title, subtitle, asset) ->
                    Surface(onClick = { notice = "$title: chưa hỗ trợ. Ứng dụng chưa kết nối xác thực; không có thay đổi bảo mật nào được thực hiện." }, color = MaterialTheme.colorScheme.surface) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                                Group3Asset(listOf("e5f3d.svg", "5415a.svg", "9e9f2.svg", "fff20.svg", "504d1.svg")[index], Modifier.fillMaxSize())
                                Group3Asset(asset, Modifier.size(20.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text(subtitle, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("Chưa hỗ trợ", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.widthIn(max = 58.dp))
                        }
                    }
                    if (index < rows.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = .3f))
                }
            } }
            item { Text("Phiên đăng nhập hiện tại", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            item { MoneyLensCard(Modifier.fillMaxWidth()) { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Group3Asset("995fc.svg", Modifier.size(22.dp))
                Column(Modifier.weight(1f)) { Text("Thiết bị hiện tại", fontSize = 13.sp, fontWeight = FontWeight.Bold); Text("Android • MoneyLens • Chế độ cục bộ", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } } }
            item { OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface), onClick = { notice = "Chưa hỗ trợ đăng xuất thiết bị. Không có phiên xác thực máy chủ đang được quản lý." }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                Group3Asset("d81f7.svg", Modifier.size(20.dp)); Spacer(Modifier.width(12.dp)); Text("Đăng xuất khỏi tất cả thiết bị")
            } }
        }
    }
    notice?.let { MoneyLensNotice(it) { notice = null } }
}
