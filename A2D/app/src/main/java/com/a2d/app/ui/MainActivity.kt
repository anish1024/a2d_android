@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.a2d.app.ui

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavType
import kotlinx.coroutines.launch
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.a2d.app.ui.auth.AuthViewModel
import com.a2d.app.ui.auth.LogoutState
import androidx.navigation.navArgument
import com.a2d.app.ui.logicgate.LogicGateScreen
import com.a2d.app.ui.logicgate.LogicGateViewModel
import com.a2d.app.ui.login.LoginScreen
import com.a2d.app.ui.task.TaskDetailScreen
import com.a2d.app.ui.task.TaskListScreen
import com.a2d.app.ui.task.TaskViewModel
import com.a2d.app.ui.theme.A2DTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            A2DTheme {
                val navController = rememberNavController()
                val backStackEntry by navController.currentBackStackEntryAsState()
                val currentRoute = backStackEntry?.destination?.route
                val onTaskList = currentRoute == "taskList" || currentRoute?.startsWith("taskDetail/") == true
                val context = LocalContext.current
                val authVm: AuthViewModel = hiltViewModel()
                val logoutState by authVm.logoutState.collectAsState()

                LaunchedEffect(logoutState) {
                    if (logoutState is LogoutState.Success) {
                        authVm.resetLogoutState()
                        navController.navigate("login") {
                            popUpTo("taskList") { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                }

                // Auth gate
                LaunchedEffect(authVm.isAuthenticated.value) {
                    val isAuth = authVm.isAuthenticated.value
                    val route = navController.currentBackStackEntry?.destination?.route
                    if (!isAuth && (route == "taskList" || route?.startsWith("taskDetail/") == true || route == "logicGate")) {
                        navController.navigate("login") {
                            popUpTo("taskList") { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                }

                Scaffold(
                    bottomBar = {
                        if (authVm.isAuthenticated.value) {
                            NavigationBar {
                                NavigationBarItem(
                                    selected = onTaskList,
                                    onClick = {
                                        navController.navigate("taskList") {
                                            popUpTo("taskList") { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    label = { Text("Tasks") },
                                    icon = {}
                                )
                                NavigationBarItem(
                                    selected = currentRoute == "logicGate",
                                    onClick = {
                                        navController.navigate("logicGate") {
                                            popUpTo("taskList") { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    label = { Text("Logic Gate") },
                                    icon = {}
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    NavHost(
                        navController = navController,
                        startDestination = "taskList",
                        modifier = Modifier.padding(innerPadding)
                    ) {
                        composable("login") {
                            LoginScreen(
                                onContinue = {
                                    navController.navigate("taskList") {
                                        popUpTo("login") { inclusive = true }
                                        launchSingleTop = true
                                    }
                                }
                            )
                        }
                        composable("taskList") {
                            val taskVm: TaskViewModel = hiltViewModel()
                            val tasks by taskVm.tasks.collectAsState()
                            val milestone by taskVm.milestoneOutput.collectAsState()
                            var showMenu by remember { mutableStateOf(false) }
                            var showPinDialog by remember { mutableStateOf(false) }
                            val coroutineScope = rememberCoroutineScope()

                            Scaffold(
                                topBar = {
                                    TopAppBar(
                                        title = { Text("A2D Focus Tasks") },
                                        actions = {
                                            IconButton(onClick = { showMenu = true }) {
                                                Icon(Icons.Filled.MoreVert, contentDescription = "More options")
                                            }
                                            DropdownMenu(
                                                expanded = showMenu,
                                                onDismissRequest = { showMenu = false }
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text("Sync") },
                                                    onClick = {
                                                        showMenu = false
                                                        coroutineScope.launch {
                                                            val message = taskVm.syncNow()
                                                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                                                        }
                                                    },
                                                    leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Set PIN") },
                                                    onClick = {
                                                        showMenu = false
                                                        showPinDialog = true
                                                    },
                                                    leadingIcon = { Icon(Icons.Filled.MoreVert, contentDescription = null) }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Sign Out") },
                                                    onClick = {
                                                        showMenu = false
                                                        authVm.logout()
                                                    },
                                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null) }
                                                )
                                            }
                                        }
                                    )
                                }
                            ) { innerPadding ->
                                TaskListScreen(
                                    tasks = tasks,
                                    milestoneOutput = milestone,
                                    welcomeText = authVm.userEmail,
                                    onTaskClick = { taskId -> navController.navigate("taskDetail/$taskId") },
                                    onToggleActivity = { taskId, activityId, achieved -> taskVm.toggleActivity(taskId, activityId, achieved) },
                                    onAddActivity = { taskId -> taskVm.addActivity(taskId) },
                                    onDeleteActivity = { taskId, activityId -> taskVm.deleteActivity(taskId, activityId) },
                                    onDeleteTask = { taskId -> taskVm.deleteTask(taskId) },
                                    onSaveEdit = { taskId, name, description -> taskVm.updateTask(taskId, name, description) },
                                    onUpdateActivity = { taskId, activityId, description -> taskVm.updateActivity(taskId, activityId, description) },
                                    onMoveTask = { taskId, up -> taskVm.moveTask(taskId, up) },
                                    onMoveTaskActivity = { taskId, activityId, up -> taskVm.moveActivity(taskId, activityId, up) },
                                    onSyncTask = { taskId ->
                                        coroutineScope.launch {
                                            val message = taskVm.syncNowForTask(taskId)
                                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onCreateSample = {
                                        val newId = System.currentTimeMillis()
                                        taskVm.createSampleTask(newId, "Task #$newId", 1)
                                    },
                                    modifier = Modifier.padding(innerPadding)
                                )
                            }

                            // PIN setup dialog - shown within taskList scope where all vars are available
                            if (showPinDialog) {
                                PinSetupDialog(
                                    title = "Set Offline PIN",
                                    onPinSet = { pin ->
                                        showPinDialog = false
                                        coroutineScope.launch {
                                            val userId = authVm.getLocalUserId()
                                            if (userId != null) {
                                                val ok = authVm.setPin(userId, pin)
                                                val msg = if (ok) "PIN set successfully" else "PIN must be 6 digits"
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            } else {
                                                Toast.makeText(context, "No user account found. Sign in first.", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    },
                                    onCancel = { showPinDialog = false }
                                )
                            }
                        }
                        composable(
                            route = "taskDetail/{taskId}",
                            arguments = listOf(navArgument("taskId") { type = NavType.LongType })
                        ) { entry ->
                            val taskId = entry.arguments?.getLong("taskId") ?: return@composable
                            val taskVm: TaskViewModel = hiltViewModel()
                            val currentTask by taskVm.currentTask.collectAsState()

                            LaunchedEffect(taskId) { taskVm.selectTask(taskId) }

                            TaskDetailScreen(
                                taskId = taskId,
                                task = currentTask,
                                onNavigateBack = { navController.navigateUp() },
                                onToggleActivity = { id, activityId, achieved -> taskVm.toggleActivity(id, activityId, achieved) },
                                onAddActivity = { id -> taskVm.addActivity(id) },
                                onDeleteActivity = { id, activityId -> taskVm.deleteActivity(id, activityId) },
                                onDeleteTask = { id -> taskVm.deleteTask(id); navController.navigateUp() },
                                onMoveTaskActivity = { taskId, activityId, up -> taskVm.moveActivity(taskId, activityId, up) },
                                onUpdateActivity = { id, activityId, newDesc -> taskVm.updateActivity(id, activityId, newDesc) }
                            )
                        }
                        composable("logicGate") {
                            val gateVm: LogicGateViewModel = hiltViewModel()
                            val result by gateVm.lastResult.collectAsState()
                            val error by gateVm.errorMessage.collectAsState()

                            LogicGateScreen(
                                lastResult = result,
                                errorMessage = error,
                                onSendPulse = { pin, pulse -> gateVm.sendPulse(pin, pulse) }
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Modal dialog for entering and saving a 6-digit offline login PIN.
 */
@Composable
fun PinSetupDialog(
    title: String,
    onPinSet: (pin: String) -> Unit,
    onCancel: () -> Unit
) {
    var pin by remember { mutableStateOf("") }
    val isValid = pin.length == 6 && pin.all { it.isDigit() }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = {
            Column {
                Text("Enter a 6-digit PIN for offline login")
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = pin,
                    onValueChange = { new ->
                        if (new.length <= 6 && new.all { it.isDigit() }) pin = new
                    },
                    label = { Text("PIN") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (isValid) onPinSet(pin) },
                enabled = isValid
            ) {
                Text("Set PIN")
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text("Cancel")
            }
        }
    )
}