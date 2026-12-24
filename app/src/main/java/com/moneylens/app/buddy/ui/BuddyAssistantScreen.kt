package com.moneylens.app.buddy.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.moneylens.app.BuildConfig
import com.moneylens.app.buddy.BUDDY_INPUT_LIMIT
import com.moneylens.app.buddy.BuddyAssistantService
import com.moneylens.app.buddy.BuddyFinancialAssistant
import com.moneylens.app.buddy.BuddyAccountFinanceSnapshot
import com.moneylens.app.buddy.buildBuddyAccountFinanceSnapshot
import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.RemoteTransactionState
import com.moneylens.app.data.RemoteMonthlyBudgetRepository
import com.moneylens.app.data.RemoteMonthlyBudgetMonthState
import java.time.YearMonth
import com.moneylens.app.data.LocalFinanceStore
import com.moneylens.app.data.LocalTransactionStore
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.remote.rememberIsOnline
import java.time.LocalDate
import com.moneylens.app.buddy.buddyToday
import com.moneylens.app.buddy.BuddySavingsConversation
import com.moneylens.app.buddy.BuddySavingsDraft
import com.moneylens.app.buddy.BuddyChatTurn
import com.moneylens.app.buddy.BuddyAssistantMode
import com.moneylens.app.buddy.BuddyAssistantResult
import com.moneylens.app.buddy.BuddyPreferencesStore
import com.moneylens.app.buddy.BuddyTaskPhase
import com.moneylens.app.buddy.BuddyTranslationDirection
import com.moneylens.app.ui.components.MoneyLensBackground
import com.moneylens.app.ui.components.MoneyLensCard
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class BuddyChatFixture(
    val loginId: Long,
    val snapshot: BuddyAccountFinanceSnapshot,
    val online: Boolean,
    val label: String = "QA · Dữ liệu giả lập"
)

@Composable
internal fun BuddyAssistantScreen(
    mode: BuddyAssistantMode,
    onBack: () -> Unit,
    offlineTurns: SnapshotStateList<BuddyChatTurn>,
    onlineTurns: SnapshotStateList<BuddyChatTurn>,
    fixture: BuddyChatFixture? = null,
    qaPrompt: Pair<Int, String>? = null
) {
    if (!BuildConfig.DEBUG) return
    val qa = fixture
    val chat = mode == BuddyAssistantMode.CHAT
    var live by remember { mutableStateOf(false) }
    var consentPending by remember { mutableStateOf(false) }
    var sendPending by remember { mutableStateOf(false) }
    val finance = if (qa == null) LocalFinanceStore.current else null
    val transactions = if (qa == null) LocalTransactionStore.current else null
    val online = if (qa == null) rememberIsOnline().value else qa.online
    val context = LocalContext.current
    val preferences = remember(context) { BuddyPreferencesStore.getInstance(context) }
    val prefs by preferences.state.collectAsState()
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var draft by remember { mutableStateOf("") }
    LaunchedEffect(qaPrompt) { if (qa != null && qaPrompt != null) draft = qaPrompt.second }
    var direction by remember { mutableStateOf(BuddyTranslationDirection.EN_VI) }
    var phase by remember { mutableStateOf<BuddyTaskPhase?>(null) }
    var request by remember { mutableStateOf<Job?>(null) }
    val turns = if (live && chat) onlineTurns else offlineTurns
    val currentLoginId = qa?.loginId ?: AuthSessionStore.snapshotOrNull()?.loginId
    val today = buddyToday()
    var localContext by remember(currentLoginId) { mutableStateOf<String?>(null) }
    var savingsDraft by remember(currentLoginId) { mutableStateOf<BuddySavingsDraft?>(null) }
    var loadedSnapshot by remember(currentLoginId) { mutableStateOf<BuddyAccountFinanceSnapshot?>(null) }
    var loadFailure by remember(currentLoginId) { mutableStateOf<String?>(null) }
    val accountSnapshot = qa?.snapshot ?: loadedSnapshot
    fun ownerId() = qa?.loginId ?: AuthSessionStore.snapshotOrNull()?.loginId
    LaunchedEffect(currentLoginId) { live = false; sendPending = false; draft = ""; request?.cancel(); phase = null }
    LaunchedEffect(currentLoginId, online, YearMonth.from(today)) {
        if (qa != null || !chat || currentLoginId == null || !online) return@LaunchedEffect
        val owner = AuthSessionStore.snapshotOrNull() ?: return@LaunchedEffect
        val month = YearMonth.now()
        val txResult = RemoteTransactionRepository().load()
        if (!owner.sameLogin(AuthSessionStore.snapshotOrNull())) return@LaunchedEffect
        if (txResult !is RemoteTransactionState.Success) {
            loadedSnapshot = null
            loadFailure = when (txResult) {
                RemoteTransactionState.AuthenticationRequired, RemoteTransactionState.Forbidden -> "Hãy đăng nhập lại để tải giao dịch tài khoản."
                RemoteTransactionState.NetworkError -> "Không kết nối được máy chủ giao dịch."
                else -> "Không tải được giao dịch tài khoản. Hãy thử mở lại Chat."
            }
            return@LaunchedEffect
        }
        loadFailure = null
        val budgetResult = RemoteMonthlyBudgetRepository().loadMonth(month.toString(), owner)
        if (!owner.sameLogin(AuthSessionStore.snapshotOrNull())) return@LaunchedEffect
        loadedSnapshot = buildBuddyAccountFinanceSnapshot(
            currentLoginId, month,
            txResult.items,
            budgetResult as? RemoteMonthlyBudgetMonthState.Success
        )
    }
    val busy = phase == BuddyTaskPhase.PROCESSING || phase == BuddyTaskPhase.THINKING
    BuddyTaskEffect(if (chat) BuddyTaskScreen.CHAT else BuddyTaskScreen.TRANSLATE, phase)

    fun exit() {
        request?.cancel()
        onBack()
    }
    BackHandler(onBack = ::exit)

    fun submit(approvedOnline: Boolean = false) {
        val input = draft.trim()
        if (input.isEmpty() || phase == BuddyTaskPhase.PROCESSING || phase == BuddyTaskPhase.THINKING) return
        val submittedDirection = direction
        val savingsStep = if (chat) BuddySavingsConversation.advance(input, savingsDraft, today) else null
        val localQuestion = BuddyFinancialAssistant.resolveFollowUp(input, localContext)
        val topic = BuddyFinancialAssistant.classify(localQuestion)
        val sendOnline = chat && live && savingsStep == null && topic == BuddyFinancialAssistant.Topic.GENERAL
        if (sendOnline && !online) { sendPending = false; phase = BuddyTaskPhase.ERROR }
        if (sendOnline && online && qa == null && !approvedOnline) { sendPending = true; return }
        sendPending = false
        val submittedLoginId = currentLoginId
        focus.clearFocus()
        keyboard?.hide()
        request?.cancel()
        if (!chat) turns.clear()
        phase = BuddyTaskPhase.PROCESSING
        request = scope.launch {
            if (!live) delay(300)
            phase = BuddyTaskPhase.THINKING
            if (ownerId() != submittedLoginId) { phase = null; return@launch }
            val result = if (savingsStep != null) BuddyAssistantResult.Reply(savingsStep.message, java.util.Locale.forLanguageTag("vi-VN"))
            else if (chat && !sendOnline) {
                BuddyFinancialAssistant.answer(
                    localQuestion, finance?.state ?: com.moneylens.app.data.FinanceState(),
                    if (submittedLoginId == null) transactions?.transactions.orEmpty() else emptyList(), today,
                    accountSignedIn = submittedLoginId != null,
                    financeReady = finance != null && !finance.loading && finance.error == null,
                    transactionsReady = transactions != null && !transactions.loading && transactions.error == null,
                    accountLoginId = submittedLoginId,
                    accountSnapshot = accountSnapshot
                )
            } else if (sendOnline && (!online || qa != null)) BuddyAssistantResult.Unsupported("Không có kết nối AI trực tuyến. Bạn vẫn có thể hỏi về chi tiêu và tiết kiệm trên máy.")
            else BuddyAssistantService.adapter.respond(mode, input, submittedDirection)
            if (ownerId() != submittedLoginId) { phase = null; return@launch }
            if (chat) savingsDraft = savingsStep?.draft
            if (chat && !sendOnline) localContext = localQuestion
            if (chat && (!live || result is BuddyAssistantResult.Reply)) draft = ""
            if (turns.size == 20) turns.removeAt(0)
            turns.add(BuddyChatTurn(input, result, sentOnline = sendOnline))
            phase = if (result is BuddyAssistantResult.Reply) BuddyTaskPhase.ANSWERING else BuddyTaskPhase.ERROR
            delay(2200)
            phase = null
        }
    }

    MoneyLensBackground {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = ::exit, modifier = Modifier.testTag("buddy-assistant-back")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Quay lại")
                }
                Column {
                    Text(mode.title, style = MaterialTheme.typography.headlineSmall)
                    Text(if (qa != null) qa.label else if (!online) "Ngoại tuyến · Mất mạng" else if (live) "AI trực tuyến" else "Xử lý trên máy", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary)
                    if (qa == null && !online && loadedSnapshot != null) {
                        Text("Số liệu từ lần tải gần nhất.", style = MaterialTheme.typography.labelMedium)
                    }
                    if (qa == null && online) loadFailure?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error) }
                }
            }
            if (chat && !imeVisible && qa == null && BuddyAssistantService.liveEnabled) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("AI trực tuyến", modifier = Modifier.weight(1f))
                    Switch(checked = live, enabled = !busy && currentLoginId != null, onCheckedChange = { selected ->
                        if (selected) consentPending = true else { request?.cancel(); live = false; phase = null }
                    })
                }
                if (currentLoginId == null) Text("Đăng nhập để sử dụng AI trực tuyến.", style = MaterialTheme.typography.labelMedium)
            }
            if (chat && !imeVisible && qa == null && !BuddyAssistantService.liveEnabled) {
                Text("AI trực tuyến chưa được bật trong bản này.", style = MaterialTheme.typography.labelMedium)
            }
            if (sendPending) AlertDialog(
                onDismissRequest = { sendPending = false },
                title = { Text("Gửi câu hỏi trực tuyến?") },
                text = { Text("Chỉ câu hỏi này sẽ được gửi đến AI. Kiểm tra nội dung trước khi xác nhận: ${draft.trim()}") },
                confirmButton = { TextButton(onClick = { submit(approvedOnline = true) }) { Text("Gửi đến AI") } },
                dismissButton = { TextButton(onClick = { sendPending = false }) { Text("Hủy") } }
            )
            if (consentPending) AlertDialog(
                onDismissRequest = { consentPending = false },
                title = { Text("Bật AI trực tuyến?") },
                text = { Text("Câu hỏi kiến thức chung có thể được gửi đến AI sau khi bạn xác nhận từng lần. Số liệu tài chính cá nhân được xử lý trên máy.") },
                confirmButton = { TextButton(onClick = { live = true; consentPending = false }) { Text("Đồng ý") } },
                dismissButton = { TextButton(onClick = { consentPending = false }) { Text("Hủy") } }
            )
            if (!imeVisible && chat) {
                Text(if (live) "Câu hỏi kiến thức chung sẽ được xem lại trước khi gửi đến AI."
                    else "Hỏi về chi tiêu hôm nay, tuần này, tháng này hoặc lập kế hoạch tiết kiệm. Số liệu được tính trên máy và không gửi tới AI.", style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { draft = "Tháng này tôi đã chi bao nhiêu?" }, enabled = !busy) {
                    Text("Tháng này tôi đã chi bao nhiêu?")
                }
                TextButton(onClick = { draft = "Mục tiêu tiết kiệm của tôi còn thiếu bao nhiêu?" }, enabled = !busy) {
                    Text("Mục tiêu tiết kiệm còn thiếu bao nhiêu?")
                }
            } else if (!imeVisible) {
                Text(if (live) "Văn bản bạn chọn dịch sẽ được gửi đến dịch vụ AI."
                    else "Thử dịch các cụm từ mẫu giữa tiếng Anh và tiếng Việt.", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BuddyTranslationDirection.entries.forEach { option ->
                        FilterChip(selected = direction == option, enabled = !busy,
                            onClick = { direction = option }, label = { Text(option.label) })
                    }
                }
                TextButton(onClick = { draft = direction.example }, enabled = !busy) {
                    Text("Thử: ${direction.example}")
                }
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().testTag("buddy-assistant-results"),
                reverseLayout = true,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(turns.toList().asReversed()) { turn ->
                    if (chat) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                modifier = Modifier.align(Alignment.End).fillMaxWidth(0.8f),
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(turn.input, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyLarge)
                            }
                            Surface(
                                modifier = Modifier.align(Alignment.Start).fillMaxWidth(0.8f),
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                BuddyResultText(turn.result, Modifier.padding(12.dp))
                            }
                        }
                    } else MoneyLensCard(Modifier.fillMaxWidth()) {
                        Text(turn.input, style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(6.dp))
                        BuddyResultText(turn.result)
                    }
                }
            }
            val status = when (phase) {
                BuddyTaskPhase.PROCESSING -> "Buddy đang chờ xử lý…"
                BuddyTaskPhase.THINKING -> "Buddy đang suy nghĩ…"
                BuddyTaskPhase.ANSWERING -> if (chat) "Buddy đã trả lời" else if (live) "Đã dịch văn bản" else "Đã dịch câu mẫu"
                BuddyTaskPhase.ERROR -> if (live) "Yêu cầu chưa hoàn tất" else "Không có kết quả thử nghiệm"
                else -> "Buddy đang chờ bạn"
            }
            Text(status, style = MaterialTheme.typography.labelMedium, modifier = Modifier.testTag("buddy-assistant-status"))
            val latest = turns.lastOrNull()?.result as? BuddyAssistantResult.Reply
            if (qa == null && prefs.enabled && prefs.voiceEnabled && !busy && latest != null) BuddyReadReply(latest)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= BUDDY_INPUT_LIMIT) draft = it },
                    modifier = Modifier.weight(1f).testTag("buddy-assistant-input"),
                    enabled = !busy,
                    label = { Text(if (chat) "Tin nhắn" else "Văn bản cần dịch") },
                    maxLines = 3
                )
                Button(
                    onClick = { submit() },
                    enabled = draft.isNotBlank() && !busy,
                    modifier = Modifier.testTag("buddy-assistant-submit")
                ) { Text(if (chat) "Gửi" else "Dịch") }
            }
        }
    }
}

private fun buddyMarkdown(source: String) = buildAnnotatedString {
    val bold = Regex("\\*\\*(.+?)\\*\\*")
    var cursor = 0
    bold.findAll(source).forEach { match ->
        append(source.substring(cursor, match.range.first))
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(match.groupValues[1]) }
        cursor = match.range.last + 1
    }
    append(source.substring(cursor))
}

@Composable
private fun BuddyResultText(result: BuddyAssistantResult, modifier: Modifier = Modifier) {
    when (result) {
        is BuddyAssistantResult.Reply -> Text(buddyMarkdown(result.text), modifier, style = MaterialTheme.typography.bodyLarge)
        is BuddyAssistantResult.Unsupported -> Text(result.message, modifier,
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
}
