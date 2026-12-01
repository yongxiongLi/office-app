package com.yongxiongli.officeproductivity.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yongxiongli.officeproductivity.data.MeetingEntity
import com.yongxiongli.officeproductivity.data.TaskEntity
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

private enum class AppPage { HOME, TASKS, MEETINGS, REPORTS }
private enum class TaskFilter(val label: String) { TODAY("待办"), UPCOMING("即将到期"), COMPLETED("已完成"), ALL("全部任务") }
private val urgentRed = Color(0xFFD32F2F)
private val reportTitleYellow = Color(0xFFFFC107)

@Composable
fun DashboardScreen(viewModel: TaskViewModel, onReminderPermissionNeeded: () -> Unit) {
    val tasks by viewModel.tasks.collectAsStateWithLifecycle(initialValue = emptyList())
    val meetings by viewModel.meetings.collectAsStateWithLifecycle(initialValue = emptyList())
    var page by remember { mutableStateOf(AppPage.HOME) }
    var filter by remember { mutableStateOf(TaskFilter.ALL) }
    var monthlyReport by remember { mutableStateOf(false) }
    var showTaskDialog by remember { mutableStateOf(false) }
    var showMeetingDialog by remember { mutableStateOf(false) }
    var editingTask by remember { mutableStateOf<TaskEntity?>(null) }
    var editingMeeting by remember { mutableStateOf<MeetingEntity?>(null) }

    Scaffold(floatingActionButton = {}) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (page != AppPage.HOME) TextButton(onClick = { page = AppPage.HOME }) { Text("‹ 返回首页") }
            when (page) {
                AppPage.HOME -> HomeScreen(
                    onTasks = { filter = TaskFilter.ALL; page = AppPage.TASKS },
                    onMeetings = { page = AppPage.MEETINGS },
                    onReports = { monthlyReport = false; page = AppPage.REPORTS },
                )
                AppPage.TASKS -> TaskScreen(
                    tasks = tasks,
                    filter = filter,
                    onFilter = { filter = it },
                    onNew = { editingTask = null; showTaskDialog = true },
                    onEdit = { editingTask = it; showTaskDialog = true },
                    onComplete = { task, completed -> viewModel.setCompleted(task, completed) },
                    onDelete = { viewModel.deleteTask(it) },
                )
                AppPage.MEETINGS -> MeetingsScreen(
                    meetings = meetings,
                    onNew = { editingMeeting = null; showMeetingDialog = true },
                    onEdit = { editingMeeting = it; showMeetingDialog = true },
                    onDelete = { viewModel.deleteMeeting(it) },
                )
                AppPage.REPORTS -> ReportsScreen(tasks, monthlyReport) { monthlyReport = it }
            }
        }
    }

    if (showTaskDialog) TaskDialog(
        task = editingTask,
        onDismiss = { showTaskDialog = false; editingTask = null },
        onSave = { title, content, due, reminder, urgent, assignee ->
            val existing = editingTask
            if (existing == null) viewModel.addTask(title, content, due, reminder, urgent, assignee)
            else viewModel.updateTask(existing.id, title, content, due, reminder, urgent, assignee)
            showTaskDialog = false
            editingTask = null
            if (reminder != null) onReminderPermissionNeeded()
        },
    )

    if (showMeetingDialog) MeetingDialog(
        meeting = editingMeeting,
        onDismiss = { showMeetingDialog = false; editingMeeting = null },
        onSave = { title, meetingTime, meetingReminder, participants, notes, actionTitle, owner, actionDue, actionReminder, actionUrgent ->
            val existing = editingMeeting
            if (existing == null) {
                viewModel.addMeeting(title, meetingTime, meetingReminder, participants, notes, actionTitle, owner, actionDue, actionReminder, actionUrgent)
            } else {
                viewModel.updateMeeting(existing.id, title, meetingTime, meetingReminder, participants, notes)
            }
            showMeetingDialog = false
            editingMeeting = null
            if (meetingReminder != null || actionReminder != null) onReminderPermissionNeeded()
        },
    )
}

@Composable
private fun HomeScreen(onTasks: () -> Unit, onMeetings: () -> Unit, onReports: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Flow办公", style = MaterialTheme.typography.headlineLarge)
        Text("请选择要使用的功能", style = MaterialTheme.typography.bodyLarge)
        HomeMenuItem("日程管理", "查看和管理日程、截止时间与提醒", onTasks)
        HomeMenuItem("会议纪要", "记录讨论内容，并把行动项关联到日程", onMeetings)
        HomeMenuItem("周报 / 月报", "汇总本周或本月已完成的工作", onReports)
    }
}

@Composable
private fun HomeMenuItem(title: String, description: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("›", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun TaskScreen(
    tasks: List<TaskEntity>, filter: TaskFilter, onFilter: (TaskFilter) -> Unit,
    onNew: () -> Unit, onEdit: (TaskEntity) -> Unit,
    onComplete: (TaskEntity, Boolean) -> Unit, onDelete: (Long) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("日程管理", modifier = Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
        Button(onClick = onNew) { Text("新建日程 +") }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        TaskFilter.entries.forEach { item ->
            val selected = item == filter
            Surface(
                onClick = { onFilter(item) }, modifier = Modifier.weight(1f).heightIn(min = 36.dp),
                shape = RoundedCornerShape(50),
                color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 1.dp, vertical = 9.dp), contentAlignment = Alignment.Center) {
                    Text(item.label, fontSize = 11.sp, maxLines = 1, textAlign = TextAlign.Center)
                }
            }
        }
    }
    val now = System.currentTimeMillis()
    val soon = now + 7L * 24 * 60 * 60 * 1000
    val visible = tasks.filter { task ->
        when (filter) {
            // “待办” means every unfinished task, regardless of its due date.
            TaskFilter.TODAY -> !task.isCompleted
            TaskFilter.UPCOMING -> !task.isCompleted && task.dueAtMillis?.let { it >= now && it <= soon } == true
            TaskFilter.COMPLETED -> task.isCompleted
            TaskFilter.ALL -> true
        }
    }
    if (visible.isEmpty()) Text("暂无${filter.label}日程")
    else LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(visible, key = { it.id }) { task -> TaskCard(task, { onComplete(task, it) }, { onEdit(task) }, { onDelete(task.id) }) }
    }
}

@Composable
private fun UrgentBadge(modifier: Modifier = Modifier) {
    Box(Modifier.size(36.dp).then(modifier).border(BorderStroke(2.dp, urgentRed), CircleShape), contentAlignment = Alignment.Center) {
        Text("急", color = urgentRed, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun TaskCard(task: TaskEntity, onComplete: (Boolean) -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    val isUrgent = task.priority == "URGENT"
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (isUrgent) UrgentBadge(Modifier.padding(end = 6.dp))
                Text(task.title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { onComplete(!task.isCompleted) }) { Text(if (task.isCompleted) "撤销" else "完成") }
                TextButton(onClick = onEdit) { Text("编辑") }
                TextButton(onClick = onDelete) { Text("删除") }
            }
            Column(Modifier.fillMaxWidth().padding(start = if (isUrgent) 8.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (task.content.isNotBlank()) Text("日程内容：${task.content}", style = MaterialTheme.typography.bodySmall)
                task.assignee.takeIf { it.isNotBlank() }?.let { Text("负责人：$it", style = MaterialTheme.typography.bodySmall) }
                Text("记录时间：${formatDateTime(task.createdAtMillis)}", style = MaterialTheme.typography.bodySmall)
                task.dueAtMillis?.let { Text("日程时间：${formatDateTime(it)}", style = MaterialTheme.typography.bodySmall) }
                task.reminderAtMillis?.let { Text("提醒时间：${formatDateTime(it)}", style = MaterialTheme.typography.bodySmall) }
                if (task.isCompleted) task.completedAtMillis?.let { Text("完成时间：${formatDateTime(it)}", style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
private fun MeetingsScreen(meetings: List<MeetingEntity>, onNew: () -> Unit, onEdit: (MeetingEntity) -> Unit, onDelete: (Long) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("会议纪要", modifier = Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
        Button(onClick = onNew) { Text("新建会议纪要 +") }
    }
    Text("记录讨论内容，并把行动项关联到日程。")
    if (meetings.isEmpty()) Text("还没有会议纪要。点击“新建会议纪要 +”开始添加。")
    else LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(meetings, key = { it.id }) { meeting ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(meeting.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { onEdit(meeting) }) { Text("编辑") }
                        TextButton(onClick = { onDelete(meeting.id) }) { Text("删除") }
                    }
                    Text("会议时间：${formatDateTime(meeting.meetingAtMillis)}", style = MaterialTheme.typography.bodySmall)
                    meeting.reminderAtMillis?.let { Text("提醒时间：${formatDateTime(it)}", style = MaterialTheme.typography.bodySmall) }
                    if (meeting.participants.isNotBlank()) Text("参与人：${meeting.participants}")
                    if (meeting.notes.isNotBlank()) Text(meeting.notes)
                }
            }
        }
    }
}

@Composable
private fun ReportsScreen(tasks: List<TaskEntity>, monthly: Boolean, onMonthlyChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val now = System.currentTimeMillis()
    val weekStart = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.DAY_OF_WEEK, firstDayOfWeek)
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val monthStart = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val selectedStart = if (monthly) monthStart else weekStart
    val completed = tasks.filter { it.isCompleted && (it.completedAtMillis ?: 0L) >= selectedStart }
    val unfinished = tasks.filterNot { it.isCompleted }

    val createCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            val weeklyDone = tasks.filter { it.isCompleted && (it.completedAtMillis ?: 0L) >= weekStart }
            val monthlyDone = tasks.filter { it.isCompleted && (it.completedAtMillis ?: 0L) >= monthStart }
            val csv = buildReportCsv(
                weeklyDone, tasks.filterNot { it.isCompleted },
                monthlyDone, tasks.filterNot { it.isCompleted },
            )
            val saved = runCatching {
                context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { writer ->
                    writer.write("\uFEFF")
                    writer.write(csv)
                } ?: error("无法写入导出文件")
            }.isSuccess
            Toast.makeText(context, if (saved) "周报和月报已导出" else "导出失败，请重试", Toast.LENGTH_SHORT).show()
        }
    }

    Text("周报 / 月报", style = MaterialTheme.typography.headlineMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!monthly) Button(onClick = { onMonthlyChange(false) }) { Text("周报") } else OutlinedButton(onClick = { onMonthlyChange(false) }) { Text("周报") }
        if (monthly) Button(onClick = { onMonthlyChange(true) }) { Text("月报") } else OutlinedButton(onClick = { onMonthlyChange(true) }) { Text("月报") }
        OutlinedButton(onClick = { createCsv.launch("周报月报.csv") }) { Text("导出") }
    }
    Text(if (monthly) "本月完成 ${completed.size} 项" else "本周完成 ${completed.size} 项", style = MaterialTheme.typography.titleLarge)
    val tableScroll = rememberScrollState()
    LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("已完成日程", style = MaterialTheme.typography.titleMedium) }
        item { ReportTableHeader(tableScroll) }
        if (completed.isEmpty()) item { Text("该时间段还没有已完成日程。") }
        else items(completed, key = { "completed-${it.id}" }) { task -> ReportTaskRow(task, tableScroll, completed = true) }

        item { Text("未完成日程（${unfinished.size}）", style = MaterialTheme.typography.titleLarge) }
        if (unfinished.isEmpty()) item { Text("当前没有未完成日程。") }
        else {
            item { ReportTableHeader(tableScroll) }
            items(unfinished, key = { "unfinished-${it.id}" }) { task -> ReportTaskRow(task, tableScroll, completed = false) }
        }
    }
}

private fun csvCell(value: String): String = "\"${value.replace("\"", "\"\"")}\""

private fun buildReportCsv(
    weeklyDone: List<TaskEntity>, weeklyUnfinished: List<TaskEntity>,
    monthlyDone: List<TaskEntity>, monthlyUnfinished: List<TaskEntity>,
): String = buildString {
    appendLine("报表,状态,日程标题,日程内容,负责人,完成时间")
    fun section(name: String, status: String, tasks: List<TaskEntity>, isCompleted: Boolean) {
        tasks.forEach { task ->
            appendLine(listOf(
                name, status, task.title, task.content, task.assignee,
                if (isCompleted) task.completedAtMillis?.let { formatDateTime(it) }.orEmpty() else "",
            ).joinToString(",", transform = ::csvCell))
        }
    }
    section("周报", "已完成", weeklyDone, true)
    section("周报", "未完成", weeklyUnfinished, false)
    section("月报", "已完成", monthlyDone, true)
    section("月报", "未完成", monthlyUnfinished, false)
}

@Composable
private fun ReportTableHeader(scrollState: androidx.compose.foundation.ScrollState) {
    Row(Modifier.horizontalScroll(scrollState)) {
        ReportTableCell("日程标题", Modifier.width(150.dp), header = true)
        ReportTableCell("日程内容", Modifier.width(260.dp), header = true)
        ReportTableCell("负责人", Modifier.width(120.dp), header = true)
        ReportTableCell("完成时间", Modifier.width(170.dp), header = true)
    }
}

@Composable
private fun ReportTaskRow(task: TaskEntity, scrollState: androidx.compose.foundation.ScrollState, completed: Boolean) {
    Row(Modifier.horizontalScroll(scrollState)) {
        ReportTableCell(task.title, Modifier.width(150.dp), title = !completed)
        ReportTableCell(task.content.ifBlank { "—" }, Modifier.width(260.dp))
        ReportTableCell(task.assignee.ifBlank { "—" }, Modifier.width(120.dp))
        ReportTableCell(if (completed) task.completedAtMillis?.let { formatDateTime(it) } ?: "—" else "—", Modifier.width(170.dp))
    }
}

@Composable
private fun ReportTableCell(value: String, modifier: Modifier = Modifier, header: Boolean = false, title: Boolean = false) {
    Box(
        modifier = modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant).padding(horizontal = 10.dp, vertical = 10.dp),
        contentAlignment = if (header) Alignment.Center else Alignment.CenterStart,
    ) {
        Text(
            value,
            style = if (header) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall,
            fontWeight = if (header || title) FontWeight.Bold else FontWeight.Normal,
            color = if (title) reportTitleYellow else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun TaskDialog(task: TaskEntity? = null, onDismiss: () -> Unit, onSave: (String, String, Long?, Long?, Boolean, String) -> Unit) {
    val context = LocalContext.current
    var pasteText by remember(task) { mutableStateOf("") }
    var title by remember(task) { mutableStateOf(task?.title.orEmpty()) }
    var content by remember(task) { mutableStateOf(task?.content.orEmpty()) }
    var assignee by remember(task) { mutableStateOf(task?.assignee.orEmpty()) }
    var urgent by remember(task) { mutableStateOf(task?.priority == "URGENT") }
    var due by remember(task) { mutableLongStateOf(task?.dueAtMillis ?: 0L) }
    var reminder by remember(task) { mutableLongStateOf(task?.reminderAtMillis ?: 0L) }
    val applyExtractedText: (String) -> Unit = { text ->
        pasteText = text
        val draft = extractTaskDraft(text)
        if (draft.title.isNotBlank()) title = draft.title
        if (draft.content.isNotBlank()) content = draft.content
        if (draft.assignee.isNotBlank()) assignee = draft.assignee
        draft.dueAtMillis?.let { due = it }
        draft.reminderAtMillis?.let { reminder = it }
        if (draft.urgent) urgent = true
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (task == null) "新建日程" else "编辑日程") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    OutlinedTextField(
                        value = pasteText, onValueChange = { pasteText = it }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("粘贴日程内容，自动提取信息") },
                        placeholder = { Text("例如：标题：项目评审\n负责人：张三\n日程时间：2026-12-01 14:30") }, minLines = 3,
                    )
                }
                item { TaskImageOcrInput(onTextRecognized = applyExtractedText) }
                item { OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { applyExtractedText(pasteText) }) { Text("识别并填入日程字段") } }
                item { OutlinedTextField(title, { title = it }, label = { Text("日程标题") }, singleLine = true) }
                item { OutlinedTextField(content, { content = it }, label = { Text("日程内容（可选）") }, minLines = 3) }
                item { OutlinedTextField(assignee, { assignee = it }, label = { Text("负责人（可选）") }, singleLine = true) }
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("加急项", modifier = Modifier.weight(1f), color = urgentRed, fontWeight = FontWeight.Bold)
                        Switch(checked = urgent, onCheckedChange = { urgent = it })
                    }
                }
                item { DateTimeButton(context, due.takeIf { it > 0L }, "设置日程时间") { due = it } }
                item { if (due > 0L) TextButton(onClick = { due = 0L }) { Text("清除日程时间") } }
                item { DateTimeButton(context, reminder.takeIf { it > 0L }, "设置提醒时间（可选）") { reminder = it } }
                item { if (reminder > 0L) TextButton(onClick = { reminder = 0L }) { Text("清除提醒时间") } }
            }
        },
        confirmButton = { TextButton(enabled = title.isNotBlank(), onClick = { onSave(title.trim(), content.trim(), due.takeIf { it > 0L }, reminder.takeIf { it > 0L }, urgent, assignee.trim()) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private data class ExtractedTaskDraft(
    val title: String = "", val content: String = "", val assignee: String = "",
    val dueAtMillis: Long? = null, val reminderAtMillis: Long? = null, val urgent: Boolean = false,
)

private fun extractTaskDraft(rawText: String): ExtractedTaskDraft {
    val lines = rawText.lines().map { it.trim() }.filter { it.isNotBlank() }
    if (lines.isEmpty()) return ExtractedTaskDraft()
    val titleLabels = setOf("标题", "日程标题", "图片大标题", "大标题", "任务", "title")
    val contentLabels = setOf("内容", "日程内容", "描述", "详情", "content", "description")
    val assigneeLabels = setOf("负责人", "执行人", "经办人", "assignee", "owner")
    val dueLabels = setOf("日程时间", "参观时间", "截止时间", "截止日期", "到期时间", "时间", "due", "deadline")
    val reminderLabels = setOf("提醒时间", "提醒", "reminder")
    val labelPattern = Regex("^([^:：]{1,12})\\s*[:：]\\s*(.*)$")
    val contentLines = mutableListOf<String>()
    val fallbackLines = mutableListOf<String>()
    var title = ""; var assignee = ""; var due: Long? = null; var reminder: Long? = null; var urgent = false
    for (line in lines) {
        val match = labelPattern.find(line)
        val label = match?.groupValues?.get(1)?.trim()?.lowercase()
        val value = match?.groupValues?.get(2)?.trim().orEmpty()
        when {
            label in titleLabels -> title = value
            label in contentLabels -> if (value.isNotBlank()) contentLines += value
            label in assigneeLabels -> assignee = value
            label in dueLabels -> due = parseDateTime(value) ?: due
            label in reminderLabels -> reminder = parseDateTime(value) ?: reminder
            else -> {
                if (Regex("加急|紧急|urgent", RegexOption.IGNORE_CASE).containsMatchIn(line)) urgent = true
                if (label == null && (parseDateTime(line) != null || line.contains("加急") || line.contains("紧急"))) {
                    if (due == null) due = parseDateTime(line)
                } else fallbackLines += line
            }
        }
    }
    if (title.isBlank() && fallbackLines.isNotEmpty()) title = fallbackLines.removeAt(0)
    contentLines += fallbackLines
    return ExtractedTaskDraft(title.trim(), contentLines.joinToString("\n").trim(), assignee.trim(), due, reminder, urgent)
}

private fun parseDateTime(text: String): Long? {
    val match = Regex("(\\d{4})[-/.年](\\d{1,2})[-/.月](\\d{1,2})(?:日)?(?:\\s*(\\d{1,2})[:：](\\d{1,2}))?").find(text) ?: return null
    return runCatching {
        val year = match.groupValues[1].toInt(); val month = match.groupValues[2].toInt(); val day = match.groupValues[3].toInt()
        val hour = match.groupValues[4].ifBlank { "0" }.toInt(); val minute = match.groupValues[5].ifBlank { "0" }.toInt()
        Calendar.getInstance().apply {
            isLenient = false
            set(Calendar.YEAR, year); set(Calendar.MONTH, month - 1); set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }.getOrNull()
}

@Composable
private fun MeetingDialog(
    meeting: MeetingEntity? = null, onDismiss: () -> Unit,
    onSave: (String, Long, Long?, String, String, String, String, Long?, Long?, Boolean) -> Unit,
) {
    val context = LocalContext.current
    var title by remember(meeting) { mutableStateOf(meeting?.title.orEmpty()) }
    var participants by remember(meeting) { mutableStateOf(meeting?.participants.orEmpty()) }
    var notes by remember(meeting) { mutableStateOf(meeting?.notes.orEmpty()) }
    var action by remember(meeting) { mutableStateOf("") }
    var owner by remember(meeting) { mutableStateOf("") }
    var actionUrgent by remember(meeting) { mutableStateOf(false) }
    var meetingTime by remember(meeting) { mutableLongStateOf(meeting?.meetingAtMillis ?: System.currentTimeMillis()) }
    var meetingReminder by remember(meeting) { mutableLongStateOf(meeting?.reminderAtMillis ?: 0L) }
    var actionDue by remember(meeting) { mutableLongStateOf(0L) }
    var actionReminder by remember(meeting) { mutableLongStateOf(0L) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (meeting == null) "新建会议纪要" else "编辑会议纪要") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { OutlinedTextField(title, { title = it }, label = { Text("会议标题") }, singleLine = true) }
                item { OutlinedTextField(notes, { notes = it }, label = { Text("会议内容") }, minLines = 3) }
                item { OutlinedTextField(participants, { participants = it }, label = { Text("参与人") }, singleLine = true) }
                item { DateTimeButton(context, meetingTime, "选择会议时间") { meetingTime = it } }
                item { DateTimeButton(context, meetingReminder.takeIf { it > 0L }, "设置会议提醒时间（可选）") { meetingReminder = it } }
                item { if (meetingReminder > 0L) TextButton(onClick = { meetingReminder = 0L }) { Text("清除会议提醒") } }
                if (meeting == null) {
                    item { Text("行动项（可选，保存后会关联创建日程）", style = MaterialTheme.typography.titleSmall) }
                    item { OutlinedTextField(action, { action = it }, label = { Text("日程内容") }, singleLine = true) }
                    item { OutlinedTextField(owner, { owner = it }, label = { Text("负责人") }, singleLine = true) }
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("行动项加急", modifier = Modifier.weight(1f), color = urgentRed, fontWeight = FontWeight.Bold)
                            Switch(checked = actionUrgent, onCheckedChange = { actionUrgent = it })
                        }
                    }
                    item { DateTimeButton(context, actionDue.takeIf { it > 0L }, "设置行动项日程时间") { actionDue = it } }
                    item { if (actionDue > 0L) TextButton(onClick = { actionDue = 0L }) { Text("清除行动项日程时间") } }
                    item { DateTimeButton(context, actionReminder.takeIf { it > 0L }, "设置行动项提醒时间（可选）") { actionReminder = it } }
                    item { if (actionReminder > 0L) TextButton(onClick = { actionReminder = 0L }) { Text("清除行动项提醒") } }
                }
            }
        },
        confirmButton = { TextButton(enabled = title.isNotBlank(), onClick = { onSave(title.trim(), meetingTime, meetingReminder.takeIf { it > 0L }, participants, notes, action, owner, actionDue.takeIf { it > 0L }, actionReminder.takeIf { it > 0L }, actionUrgent) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun DateTimeButton(context: android.content.Context, timestamp: Long?, label: String, onSelected: (Long) -> Unit) {
    OutlinedButton(onClick = {
        val current = Calendar.getInstance().apply { if (timestamp != null) timeInMillis = timestamp }
        DatePickerDialog(context, { _, year, month, day ->
            val selected = Calendar.getInstance().apply {
                if (timestamp != null) timeInMillis = timestamp
                set(Calendar.YEAR, year); set(Calendar.MONTH, month); set(Calendar.DAY_OF_MONTH, day)
            }
            TimePickerDialog(context, { _, hour, minute ->
                selected.set(Calendar.HOUR_OF_DAY, hour); selected.set(Calendar.MINUTE, minute)
                selected.set(Calendar.SECOND, 0); selected.set(Calendar.MILLISECOND, 0)
                onSelected(selected.timeInMillis)
            }, selected.get(Calendar.HOUR_OF_DAY), selected.get(Calendar.MINUTE), true).show()
        }, current.get(Calendar.YEAR), current.get(Calendar.MONTH), current.get(Calendar.DAY_OF_MONTH)).show()
    }) { Text(timestamp?.let { formatDateTime(it) } ?: label) }
}

private fun isSameDay(first: Long, second: Long): Boolean {
    val a = Calendar.getInstance().apply { timeInMillis = first }; val b = Calendar.getInstance().apply { timeInMillis = second }
    return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
}

private fun formatDateTime(timestamp: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(timestamp))
