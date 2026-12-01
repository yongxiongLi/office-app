package com.yongxiongli.officeproductivity

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import com.yongxiongli.officeproductivity.data.TaskDatabase
import com.yongxiongli.officeproductivity.data.TaskRepository
import com.yongxiongli.officeproductivity.ui.DashboardScreen
import com.yongxiongli.officeproductivity.ui.ScheduleSearchAction
import com.yongxiongli.officeproductivity.ui.TaskViewModel
import com.yongxiongli.officeproductivity.ui.theme.OfficeProductivityTheme

class MainActivity : ComponentActivity() {
    private val requestNotificationsPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val database = TaskDatabase.getInstance(applicationContext)
        val viewModel = ViewModelProvider(
            this,
            TaskViewModel.Factory(TaskRepository(database.taskDao(), database.meetingDao(), applicationContext)),
        )[TaskViewModel::class.java]
        setContent {
            OfficeProductivityTheme {
                Box(Modifier.fillMaxSize()) {
                    DashboardScreen(viewModel, ::requestNotificationPermissionIfNeeded)
                    // Align the search control with the “请选择要使用的功能” subtitle.
                    Box(Modifier.align(Alignment.TopEnd).padding(top = 84.dp, end = 18.dp)) {
                        ScheduleSearchAction(viewModel)
                    }
                }
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestNotificationsPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
