package com.moneylens.app.ui.screens.camera

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import com.moneylens.app.ui.theme.MoneyLensDesign
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.ui.components.*

/** Presentation-only snapshot. Production has no pending-image repository yet. */
data class SnapInboxItem(val id: String, val title: String, val date: String, val processed: Boolean = false, val artwork: String = "receipt")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnapInboxScreen(onBack: () -> Unit, onCapture: () -> Unit, items: List<SnapInboxItem> = emptyList()) {
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var newestFirst by rememberSaveable { mutableStateOf(true) }
    var sortSheet by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<SnapInboxItem?>(null) }
    val visible = items.filter { filter == 0 || it.processed == (filter == 2) }.let { if (newestFirst) it else it.reversed() }
    MoneyLensBackground {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(23.dp, 12.dp, 23.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.width(36.dp).then(Modifier.semantics { contentDescription = "Quay lại" })) { Group3Asset("e254c.svg", Modifier.size(12.dp, 22.dp), MaterialTheme.colorScheme.onSurface) }
                    Text("Snap Inbox", fontSize = 23.sp, fontWeight = FontWeight.Bold)
                }
                Text("Chụp trước, xử lý khi bạn sẵn sàng", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item { Surface(shape = RoundedCornerShape(23.dp), color = if (MoneyLensDesign.colors.isDark) MaterialTheme.colorScheme.secondaryContainer else Color(0xFFE7F1F8)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 148.dp).padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Ảnh đang chờ xử lý", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${items.count { !it.processed }.toString().padStart(2, '0')} ảnh", fontSize = 31.sp, fontWeight = FontWeight.Bold)
                        Text("Chưa tạo giao dịch từ các ảnh này", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                            Text("Kho lưu tạm • Chưa hỗ trợ", Modifier.padding(horizontal = 10.dp, vertical = 4.dp), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    Box(Modifier.size(128.dp, 128.dp)) {
                        Group3Asset("e0bff.svg", Modifier.fillMaxSize())
                        Group3Asset("09b6d.svg", Modifier.align(Alignment.TopEnd).size(24.dp))
                        Group3Asset("96b1e.png", Modifier.align(Alignment.Center).size(108.dp, 110.dp))
                    }
                }
            } }
            item { Surface(shape = RoundedCornerShape(15.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = .35f)) {
                Row(Modifier.fillMaxWidth().selectableGroup().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("Tất cả", "Chưa xử lý", "Đã xử lý").forEachIndexed { index, title ->
                    Surface(shape = RoundedCornerShape(12.dp), color = if (filter == index) MaterialTheme.colorScheme.surface else Color.Transparent,
                        modifier = Modifier.weight(1f).selectable(selected = filter == index, role = Role.Tab, onClick = { filter = index })) {
                        Box(Modifier.heightIn(min = 40.dp).padding(horizontal = 2.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                            Text(title, fontSize = 11.sp, textAlign = TextAlign.Center, color = if (filter == index) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            } } }
            item { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Ảnh gần đây", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                MoneyLensTextButton(onClick = { sortSheet = true }) { Text("Sắp xếp", fontSize = 11.sp) }
            } }
            if (visible.isEmpty()) item { MoneyLensCard {
                Text("Chưa có ảnh", fontWeight = FontWeight.Bold)
                Text("Kho lưu ảnh chờ xử lý chưa được hỗ trợ. Bạn có thể chụp hóa đơn bằng luồng Camera hiện có.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }
            items(visible, key = { it.id }) { item ->
                Surface(onClick = { selected = item }, shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 91.dp).padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Surface(shape = RoundedCornerShape(14.dp), color = Color.Transparent) {
                            Box(Modifier.size(62.dp, 68.dp), contentAlignment = Alignment.Center) {
                                Group3Asset(if (item.artwork == "cart") "5991d.svg" else if (item.artwork == "bag") "4173e.svg" else "7c81c.svg", Modifier.fillMaxSize())
                                if (item.artwork == "cart" || item.artwork == "bag") Group3Asset(if (item.artwork == "cart") "9f7e5.svg" else "6a437.svg", Modifier.size(27.dp))
                                else Box(Modifier.size(31.dp, 54.dp)) {
                                    Group3Asset("9e678.svg", Modifier.fillMaxSize())
                                    listOf("2ea83.svg", "ecfcc.svg", "37539.svg", "b8735.svg", "25364.svg").forEachIndexed { index, asset ->
                                        Group3Asset(asset, Modifier.padding(start = 6.dp, top = (10 + index * 7).dp).size(20.dp, 3.dp))
                                    }
                                }
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(item.title, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text(item.date, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Surface(shape = RoundedCornerShape(12.dp), color = if (MoneyLensDesign.colors.isDark) MaterialTheme.colorScheme.primaryContainer else Color(0xFFF8E5EF)) {
                                Text(if (item.processed) "Đã xử lý" else "Chưa xử lý", Modifier.widthIn(min = 92.dp).padding(horizontal = 10.dp, vertical = 4.dp), textAlign = TextAlign.Center, fontSize = 9.5.sp, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                        Group3Asset("0317e.svg", Modifier.size(6.dp, 12.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item { Row(verticalAlignment = Alignment.CenterVertically) {
                Group3Asset("5d539.svg", Modifier.size(14.dp)); Spacer(Modifier.width(8.dp))
                Text("Ảnh chưa xử lý không tính vào chi tiêu.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }
            item { Button(onClick = onCapture, colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).drawWithCache {
                val gradient = Brush.linearGradient(listOf(Color(0xFFE9ACBB), Color(0xFFD88EB0)), end = Offset(size.width * 229.111f / 342f, size.height * 163.241f / 48f))
                onDrawBehind { drawRoundRect(gradient, cornerRadius = androidx.compose.ui.geometry.CornerRadius(15.dp.toPx())) }
            }, shape = RoundedCornerShape(15.dp)) { Group3Asset("76ad9.svg", Modifier.size(20.dp)); Spacer(Modifier.width(12.dp)); Text("Chụp ảnh mới", fontWeight = FontWeight.Bold) } }
        }
    }
    if (sortSheet) ModalBottomSheet(onDismissRequest = { sortSheet = false }) {
        Column(Modifier.padding(24.dp)) {
            Text("Sắp xếp", style = MaterialTheme.typography.titleLarge)
            MoneyLensTextButton(onClick = { newestFirst = true; sortSheet = false }) { Text("Mới nhất trước") }
            MoneyLensTextButton(onClick = { newestFirst = false; sortSheet = false }) { Text("Cũ nhất trước") }
        }
    }
    selected?.let { item -> ModalBottomSheet(onDismissRequest = { selected = null }) {
        Column(Modifier.padding(24.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleLarge)
            Text("Xử lý ảnh, tải lên và tạo giao dịch từ Inbox chưa được hỗ trợ. Không có dữ liệu nào được thay đổi.")
            MoneyLensTextButton(onClick = { selected = null }) { Text("Đóng") }
        }
    } }
}
