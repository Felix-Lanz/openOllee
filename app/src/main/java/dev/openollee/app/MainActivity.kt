package dev.openollee.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import dev.openollee.app.ui.MainViewModel
import dev.openollee.app.ui.screens.ActivityScreen
import dev.openollee.app.ui.screens.DashboardScreen
import dev.openollee.app.ui.screens.FacesScreen
import dev.openollee.app.ui.screens.SettingsAndLabScreen
import dev.openollee.app.ui.screens.TimeScreen
import dev.openollee.app.ui.theme.OpenOlleeTheme

private data class NavTab(val label: String, val icon: ImageVector)

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            OpenOlleeTheme {
                OpenOlleeRoot(viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshHealthConnectStatus()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OpenOlleeRoot(vm: MainViewModel) {
    val snackbarHostState = remember { SnackbarHostState() }
    val watch by vm.watchState.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) }

    val tabs = remember {
        listOf(
            NavTab("Watch", Icons.Default.Watch),
            NavTab("Faces", Icons.Default.GridView),
            NavTab("Time", Icons.Default.Schedule),
            NavTab("Activity", Icons.Default.DirectionsWalk),
            NavTab("Settings", Icons.Default.Settings),
        )
    }

    val blePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val allGranted = grants.values.all { it }
        if (allGranted) {
            vm.emitMessage("Bluetooth permissions granted — ready to pair")
        } else {
            vm.emitMessage("Bluetooth permissions are required to scan and connect")
        }
    }

    val hcPermissionLauncher = rememberLauncherForActivityResult(
        contract = PermissionController.createRequestPermissionResultContract(),
    ) {
        vm.refreshHealthConnectStatus()
    }

    LaunchedEffect(Unit) {
        vm.messages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    fun requestRuntimePermissions() {
        val perms = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        blePermissionLauncher.launch(perms.toTypedArray())
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "OpenOllee",
                        fontWeight = FontWeight.Bold,
                    )
                },
                actions = {
                    Text(
                        text = watch.connectionState.label,
                        modifier = Modifier.padding(end = 16.dp),
                    )
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { innerPadding ->
        androidx.compose.foundation.layout.Box(Modifier.padding(innerPadding)) {
            when (selectedTab) {
                0 -> DashboardScreen(
                    vm = vm,
                    onRequestBlePermissions = ::requestRuntimePermissions,
                )
                1 -> FacesScreen(vm = vm)
                2 -> TimeScreen(vm = vm)
                3 -> ActivityScreen(
                    vm = vm,
                    onRequestHealthConnectPermissions = {
                        hcPermissionLauncher.launch(vm.healthConnect.requiredPermissions)
                    },
                )
                4 -> SettingsAndLabScreen(vm = vm)
            }
        }
    }
}
