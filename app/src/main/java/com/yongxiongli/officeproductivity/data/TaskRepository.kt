package com.yongxiongli.officeproductivity.data

import android.content.Context
import kotlinx.coroutines.flow.Flow

class TaskRepository(
    private val taskDao: TaskDao,
    private val meetingDao: MeetingDao,
    context: Context,
) {
    private val reminderScheduler = TaskReminderScheduler(context)

    val tasks: Flow<List<TaskEntity>> = taskDao.observeTasks()
    val meetings: Flow<List<MeetingEntity>> = meetingDao.observeMeetings()

    suspend fun addTask(
        title: String,
        content: String,
        dueAtMillis: Long?,
        reminderAtMillis: Long?,
        urgent: Boolean,
        assignee: String,
        meetingId: Long? = null,
    ) {
        val cleanTitle = title.trim()
        val id = taskDao.insert(
            TaskEntity(
                title = cleanTitle,
                content = content.trim(),
                dueAtMillis = dueAtMillis,
                reminderAtMillis = reminderAtMillis,
                priority = if (urgent) "URGENT" else "MEDIUM",
                assignee = assignee.trim(),
                meetingId = meetingId,
            ),
        )
        reminderAtMillis?.let { reminderScheduler.schedule(id, cleanTitle, it) }
    }

    suspend fun updateTask(
        taskId: Long,
        title: String,
        content: String,
        dueAtMillis: Long?,
        reminderAtMillis: Long?,
        urgent: Boolean,
        assignee: String,
    ) {
        val cleanTitle = title.trim()
        taskDao.updateDetails(taskId, cleanTitle, content.trim(), dueAtMillis, reminderAtMillis, if (urgent) "URGENT" else "MEDIUM", assignee.trim())
        reminderScheduler.cancel(taskId)
        reminderAtMillis?.let { reminderScheduler.schedule(taskId, cleanTitle, it) }
    }

    suspend fun updateMeeting(meetingId: Long, title: String, meetingAtMillis: Long, reminderAtMillis: Long?, participants: String, notes: String) {
        val cleanTitle = title.trim()
        meetingDao.updateDetails(meetingId, cleanTitle, meetingAtMillis, reminderAtMillis, participants.trim(), notes.trim())
        reminderScheduler.cancelMeeting(meetingId)
        reminderAtMillis?.let { reminderScheduler.scheduleMeeting(meetingId, cleanTitle, it) }
    }

    suspend fun setCompleted(task: TaskEntity, completed: Boolean) {
        taskDao.setCompleted(task.id, completed, if (completed) System.currentTimeMillis() else null)
        if (completed) reminderScheduler.cancel(task.id)
        else task.reminderAtMillis?.let { reminderScheduler.schedule(task.id, task.title, it) }
    }

    suspend fun deleteTask(taskId: Long) {
        taskDao.delete(taskId)
        reminderScheduler.cancel(taskId)
    }

    suspend fun addMeeting(
        title: String,
        meetingAtMillis: Long,
        meetingReminderAtMillis: Long?,
        participants: String,
        notes: String,
        actionTitle: String,
        actionAssignee: String,
        actionDueAtMillis: Long?,
        actionReminderAtMillis: Long?,
        actionUrgent: Boolean,
    ) {
        val cleanTitle = title.trim()
        val meetingId = meetingDao.insert(
            MeetingEntity(
                title = cleanTitle,
                meetingAtMillis = meetingAtMillis,
                participants = participants.trim(),
                notes = notes.trim(),
                reminderAtMillis = meetingReminderAtMillis,
            ),
        )
        meetingReminderAtMillis?.let { reminderScheduler.scheduleMeeting(meetingId, cleanTitle, it) }
        if (actionTitle.isNotBlank()) addTask(actionTitle, "", actionDueAtMillis, actionReminderAtMillis, actionUrgent, actionAssignee, meetingId)
    }

    suspend fun deleteMeeting(meetingId: Long) {
        meetingDao.delete(meetingId)
        reminderScheduler.cancelMeeting(meetingId)
    }

    fun canScheduleExactAlarms(): Boolean = reminderScheduler.canScheduleExactAlarms()
    fun openExactAlarmPermissionSettings() = reminderScheduler.openExactAlarmPermissionSettings()
}
