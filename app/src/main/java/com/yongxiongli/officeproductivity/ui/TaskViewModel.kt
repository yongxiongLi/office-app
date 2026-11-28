package com.yongxiongli.officeproductivity.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.yongxiongli.officeproductivity.data.MeetingEntity
import com.yongxiongli.officeproductivity.data.TaskEntity
import com.yongxiongli.officeproductivity.data.TaskRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

class TaskViewModel(private val repository: TaskRepository) : ViewModel() {
    val tasks: Flow<List<TaskEntity>> = repository.tasks
    val meetings: Flow<List<MeetingEntity>> = repository.meetings

    fun canScheduleExactAlarms(): Boolean = repository.canScheduleExactAlarms()
    fun openExactAlarmPermissionSettings() = repository.openExactAlarmPermissionSettings()

    fun addTask(title: String, content: String, dueAtMillis: Long?, reminderAtMillis: Long?, urgent: Boolean, assignee: String) {
        viewModelScope.launch { repository.addTask(title, content, dueAtMillis, reminderAtMillis, urgent, assignee) }
    }

    fun updateTask(taskId: Long, title: String, content: String, dueAtMillis: Long?, reminderAtMillis: Long?, urgent: Boolean, assignee: String) {
        viewModelScope.launch { repository.updateTask(taskId, title, content, dueAtMillis, reminderAtMillis, urgent, assignee) }
    }

    fun updateMeeting(meetingId: Long, title: String, meetingAtMillis: Long, reminderAtMillis: Long?, participants: String, notes: String) {
        viewModelScope.launch { repository.updateMeeting(meetingId, title, meetingAtMillis, reminderAtMillis, participants, notes) }
    }

    fun addMeeting(title: String, meetingAtMillis: Long, meetingReminderAtMillis: Long?, participants: String, notes: String,
                   actionTitle: String, actionAssignee: String, actionDueAtMillis: Long?, actionReminderAtMillis: Long?, actionUrgent: Boolean) {
        viewModelScope.launch { repository.addMeeting(title, meetingAtMillis, meetingReminderAtMillis, participants, notes, actionTitle, actionAssignee, actionDueAtMillis, actionReminderAtMillis, actionUrgent) }
    }

    fun setCompleted(task: TaskEntity, completed: Boolean) { viewModelScope.launch { repository.setCompleted(task, completed) } }
    fun deleteTask(taskId: Long) { viewModelScope.launch { repository.deleteTask(taskId) } }
    fun deleteMeeting(meetingId: Long) { viewModelScope.launch { repository.deleteMeeting(meetingId) } }

    class Factory(private val repository: TaskRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(TaskViewModel::class.java))
            return TaskViewModel(repository) as T
        }
    }
}
