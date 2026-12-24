package com.moneylens.app.ui.screens.auth

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.moneylens.app.ui.components.*

enum class PermissionEducation { CAMERA, NOTIFICATIONS, AI_PRIVACY }

private fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/** Opened only by an explicit Camera/settings action, never by cold startup. */
@Composable
fun PermissionScreen(kind: PermissionEducation, onBack: () -> Unit, onContinue: () -> Unit) {
    val context = LocalContext.current
    val activity = context.activity()
    val permission = if (kind == PermissionEducation.CAMERA) Manifest.permission.CAMERA
        else Manifest.permission.POST_NOTIFICATIONS
    var rationale by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    var permanentlyDenied by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) onContinue()
        else {
            permanentlyDenied = activity?.let { !ActivityCompat.shouldShowRequestPermissionRationale(it, permission) } == true
            denied = true
        }
    }
    fun request() {
        when {
            kind == PermissionEducation.AI_PRIVACY -> onContinue()
            kind == PermissionEducation.NOTIFICATIONS && Build.VERSION.SDK_INT < 33 -> {
                if (androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()) onContinue()
                else { permanentlyDenied = true; denied = true }
            }
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED -> onContinue()
            activity != null && ActivityCompat.shouldShowRequestPermissionRationale(activity, permission) -> rationale = true
            else -> launcher.launch(permission)
        }
    }
    IntroStage {
        art("1d78a.svg", 262f, -18f, 192f)
        TextButton(onBack, slot(16f, 60f, 52f, 52f)) { FigmaAsset("a2058.svg", Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onBackground) }
        Surface(slot(274f, 73f, 89f, 29f), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {}
        label("BƯỚC ${kind.ordinal + 1} / 3", 81f, 11f, true, true, 274f, 89f)
        when (kind) {
            PermissionEducation.CAMERA -> {
                art("9ddf8.svg", 61f, 173f, 272f, 264f)
                art("57ace.svg", 82f, 405f, 238f, 26f)
                art("ff2f9.svg", 56f, 204f, 32f, 34f)
                art("d8d72.svg", 299f, 215f, 24f, 23f)
                art("783d9.svg", 293f, 371f, 22f)
                art("da00c.svg", 96f, 387f, 10f)
                art("a25d8.svg", 282f, 167.5f, 30f, 27.5f)
                art("moneylens_buddy_white.png", 72f, 182f, 246f, 242f)
                label("Cho phép truy cập\nCamera?", 460f, 26f, true)
                label("Chụp hóa đơn khi bạn cần nhập\ngiao dịch nhanh bằng Camera.", 545f, 14f, muted = true)
                Surface(slot(25f, 614f, 340f, 75f), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {}
                art("71f95.svg", 42f, 633f, 38f)
                art("c0f3c.svg", 54f, 651f, 13f, 12f)
                art("45729.svg", 57f, 642f, 7f, 8f)
                label("Bạn chủ động cấp quyền", 627.5f, 13.5f, true, x = 91f, width = 250f, align = androidx.compose.ui.text.style.TextAlign.Left)
                label("Chỉ yêu cầu khi bạn mở Camera.", 649f, 11f, muted = true, x = 91f, width = 250f, align = androidx.compose.ui.text.style.TextAlign.Left)
                action("Cho phép", 716f, ::request)
                action("Để sau", 782f, onBack, false)
            }
            PermissionEducation.NOTIFICATIONS -> {
                art("38251.svg", 59f, 164f, 272f)
                art("c6260.svg", 50f, 204f, 283f, 180f)
                art("82efd.png", 78f, 203f, 224f, 211f)
                art("70a42.svg", 241f, 181f, 96f)
                label("Bật thông báo?", 459f, 27f, true)
                label("Nhắc bạn khi ngân sách sắp hết\nvà khi tới hạn mục tiêu tiết kiệm.", 511f, 14f, muted = true)
                Surface(slot(25f, 598f, 340f, 91f), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {}
                art("c8ef2.svg", 40f, 624f, 40f)
                art("3add0.svg", 48f, 625f, 26f, 23f)
                art("e6fcb.svg", 58f, 651f, 6f, 2f)
                label("Nhắc nhở đúng lúc", 615f, 13.3f, true, x = 91f, width = 250f, align = androidx.compose.ui.text.style.TextAlign.Left)
                label("Chọn nhận nhắc ngân sách và mục tiêu.\nCó thể bật hoặc tắt bất kỳ lúc nào.", 638f, 11f, muted = true, x = 91f, width = 250f, align = androidx.compose.ui.text.style.TextAlign.Left)
                action("Bật thông báo", 716f, ::request)
                action("Để sau", 782f, onBack, false)
            }
            PermissionEducation.AI_PRIVACY -> {
                art("2532a.svg", 55f, 150f, 280f, 244f)
                art("82efd.png", 94f, 170f, 196f, 200f)
                art("da418.svg", 244f, 199f, 86f)
                label("AI an toàn và bảo mật", 410.5f, 23.5f, true)
                label("AI gợi ý thông tin từ ảnh bạn chọn.\nBạn sửa và xác nhận trước khi lưu.", 459f, 13.2f, muted = true)
                Surface(slot(25f, 520f, 340f, 187f), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {}
                listOf("AI chỉ xử lý khi bạn yêu cầu", "Bạn xem và sửa kết quả trước khi lưu",
                    "Giao dịch cần được bạn xác nhận", "Quản lý quyền truy cập trong Cài đặt").forEachIndexed { index, text ->
                    art("289a5.svg", 46.5f, 531.5f + index * 41, 27f)
                    art("1fdc2.svg", 54f, 540f + index * 41, 13f, 11f)
                    label(text, 537.5f + index * 41, 12.4f, true, x = 85f, width = 260f, align = androidx.compose.ui.text.style.TextAlign.Left)
                }
                action("Tôi hiểu", 739f, onContinue)
                label("Bạn luôn có thể quản lý quyền trong Cài đặt.", 809f, 11f, muted = true)
            }
        }
    }
    if (rationale) AlertDialog(onDismissRequest = { rationale = false }, title = { Text("Quyền truy cập") },
        text = { Text(if (kind == PermissionEducation.CAMERA) "Camera chỉ được sử dụng khi bạn chủ động chụp hóa đơn."
            else "Cho phép thông báo để nhận lời nhắc bạn đã chọn. Bạn có thể tắt sau.") },
        confirmButton = { TextButton(onClick = { rationale = false; launcher.launch(permission) }) { Text("Tiếp tục") } },
        dismissButton = { TextButton(onClick = { rationale = false }) { Text("Để sau") } })
    if (denied) AlertDialog(onDismissRequest = { denied = false }, title = { Text("Chưa cấp quyền") },
        text = { Text("Bạn vẫn có thể quản lý thu chi cục bộ. " + if (permanentlyDenied) "Bạn có thể cấp quyền trong Cài đặt." else "Bạn có thể thử lại khi cần.") },
        confirmButton = { TextButton(onClick = { denied = false; onBack() }) { Text("Tiếp tục dùng cục bộ") } },
        dismissButton = { if (permanentlyDenied) TextButton(onClick = {
            denied = false
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
        }) { Text("Mở Cài đặt") } })
}
