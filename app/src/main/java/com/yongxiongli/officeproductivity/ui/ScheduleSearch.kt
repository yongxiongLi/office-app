package com.yongxiongli.officeproductivity.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yongxiongli.officeproductivity.data.MeetingEntity
import com.yongxiongli.officeproductivity.data.TaskEntity

@Composable
internal fun ScheduleSearchAction(viewModel: TaskViewModel) {
    var showSearch by remember { mutableStateOf(false) }
    Button(onClick = { showSearch = true }) { Text("搜索") }
    if (showSearch) SearchDialog(
        tasks = viewModel.tasks.collectAsStateWithLifecycle(initialValue = emptyList()).value,
        meetings = viewModel.meetings.collectAsStateWithLifecycle(initialValue = emptyList()).value,
        onDismiss = { showSearch = false },
    )
}

@Composable
private fun SearchDialog(tasks: List<TaskEntity>, meetings: List<MeetingEntity>, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val needle = query.trim()
    val matchingTasks = remember(tasks, needle) {
        if (needle.isBlank()) emptyList() else tasks.filter {
            it.title.contains(needle, ignoreCase = true) ||
                it.content.contains(needle, ignoreCase = true) ||
                it.assignee.contains(needle, ignoreCase = true)
        }
    }
    val matchingMeetings = remember(meetings, needle) {
        if (needle.isBlank()) emptyList() else meetings.filter {
            it.title.contains(needle, ignoreCase = true) ||
                it.participants.contains(needle, ignoreCase = true) ||
                it.notes.contains(needle, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("搜索日程和会议纪要") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("输入标题、内容或负责人") },
                    singleLine = true,
                )
                if (needle.isBlank()) {
                    Text("可搜索日程标题、内容、负责人，以及会议标题、参与人和纪要内容。")
                } else if (matchingTasks.isEmpty() && matchingMeetings.isEmpty()) {
                    Text("没有找到匹配结果。")
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (matchingTasks.isNotEmpty()) item {
                            Text("日程管理（${matchingTasks.size}）", style = MaterialTheme.typography.titleSmall)
                        }
                        items(matchingTasks, key = { "task-${it.id}" }) { task ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Text(task.title, style = MaterialTheme.typography.titleMedium)
                                if (task.content.isNotBlank()) Text(task.content, style = MaterialTheme.typography.bodySmall)
                                if (task.assignee.isNotBlank()) Text("负责人：${task.assignee}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (matchingMeetings.isNotEmpty()) item {
                            Text("会议纪要（${matchingMeetings.size}）", style = MaterialTheme.typography.titleSmall)
                        }
                        items(matchingMeetings, key = { "meeting-${it.id}" }) { meeting ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Text(meeting.title, style = MaterialTheme.typography.titleMedium)
                                if (meeting.participants.isNotBlank()) Text("参与人：${meeting.participants}", style = MaterialTheme.typography.bodySmall)
                                if (meeting.notes.isNotBlank()) Text(meeting.notes, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
