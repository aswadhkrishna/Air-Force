package com.airforce.boost

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.airforce.boost.ui.AirForceViewModel
import com.airforce.boost.ui.screens.CommandScreen
import com.airforce.boost.ui.screens.RadioOffScreen
import com.airforce.boost.ui.screens.SettingsLogsScreen
import com.airforce.boost.ui.screens.TelemetryScreen
import com.airforce.boost.ui.theme.AirForceColors
import com.airforce.boost.ui.theme.AirForceTheme

class MainActivity : ComponentActivity() {

    private val app by lazy { application as AirForceApp }
    private val viewModel: AirForceViewModel by viewModels {
        AirForceViewModel.Factory(app.repository)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        app.commandExecutor.registerShizukuListeners()

        setContent {
            AirForceTheme {
                AirForceShell(viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        app.commandExecutor.refreshPrivilegeState()
    }

    override fun onDestroy() {
        app.commandExecutor.unregisterShizukuListeners()
        super.onDestroy()
    }
}

private enum class NavTab(val label: String, val icon: ImageVector) {
    COMMAND("Command", Icons.Rounded.Bolt),
    RADIO("RadioOff", Icons.Rounded.CellTower),
    TELEMETRY("Telemetry", Icons.Rounded.Speed),
    CONFIG("Config", Icons.Rounded.Tune)
}

@Composable
private fun AirForceShell(viewModel: AirForceViewModel) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = NavTab.entries

    Scaffold(
        containerColor = AirForceColors.ObsidianBg,
        bottomBar = {
            NavigationBar(
                containerColor = AirForceColors.PanelSurface
            ) {
                tabs.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = {
                            Icon(imageVector = tab.icon, contentDescription = tab.label)
                        },
                        label = { Text(tab.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AirForceColors.AfterburnerCyan,
                            selectedTextColor = AirForceColors.AfterburnerCyan,
                            indicatorColor = AirForceColors.AfterburnerCyan.copy(alpha = 0.14f),
                            unselectedIconColor = AirForceColors.TextMuted,
                            unselectedTextColor = AirForceColors.TextMuted
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(AirForceColors.ObsidianBg)
                .padding(innerPadding)
        ) {
            when (tabs[selectedTab]) {
                NavTab.COMMAND -> CommandScreen(viewModel)
                NavTab.RADIO -> RadioOffScreen(viewModel)
                NavTab.TELEMETRY -> TelemetryScreen(viewModel)
                NavTab.CONFIG -> SettingsLogsScreen(viewModel)
            }
        }
    }
}
