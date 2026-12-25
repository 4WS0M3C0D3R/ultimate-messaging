package com.ultimate.messaging

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ultimate.messaging.about.AboutUpdatesScreen
import com.ultimate.messaging.lab.DeliveryLabScreen
import com.ultimate.messaging.messages.MessagesScreen
import com.ultimate.messaging.privileged.PrivilegedModuleScreen
import com.ultimate.messaging.pdu.ThemePalette
import com.ultimate.messaging.ui.UltimateTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var palette by remember { mutableStateOf(ThemePalette.CYBER_AMOLED) }
            UltimateMessagingShell(
                palette = palette,
                onPaletteChange = { palette = it }
            )
        }
    }
}

@Composable
private fun UltimateMessagingShell(
    palette: ThemePalette,
    onPaletteChange: (ThemePalette) -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf(
        Triple("Messages", Icons.Rounded.ChatBubble, 0),
        Triple("Lab", Icons.Rounded.Science, 1),
        Triple("Root/Shizuku", Icons.Rounded.Security, 2),
        Triple("About", Icons.Rounded.Info, 3),
    )

    UltimateTheme(palette = palette) {
        Scaffold(
            bottomBar = {
                NavigationBar {
                    tabs.forEach { (label, icon, idx) ->
                        NavigationBarItem(
                            selected = selectedTab == idx,
                            onClick = { selectedTab = idx },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label) }
                        )
                    }
                }
            }
        ) { innerPadding ->
            when (selectedTab) {
                0 -> MessagesScreen(modifier = Modifier.padding(innerPadding))
                1 -> DeliveryLabScreen(modifier = Modifier.padding(innerPadding))
                2 -> PrivilegedModuleScreen(modifier = Modifier.padding(innerPadding))
                else -> AboutUpdatesScreen(
                    modifier = Modifier.padding(innerPadding),
                    currentPalette = palette,
                    onPaletteChange = onPaletteChange,
                    repoSlug = BuildConfig.GITHUB_REPO,
                    versionName = BuildConfig.VERSION_NAME
                )
            }
        }
    }
}
