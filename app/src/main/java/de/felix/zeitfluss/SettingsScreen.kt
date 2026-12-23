@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package de.felix.zeitfluss

import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
fun SettingsScreen(dynamicColor: Boolean, indicator: Boolean, onDynamicColor: (Boolean) -> Unit, onIndicator: (Boolean) -> Unit, onBackups: () -> Unit) {
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = { TopAppBar(title = { Text("Einstellungen") }, windowInsets = WindowInsets(0)) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            if (android.os.Build.VERSION.SDK_INT >= 31) ListItem(
                headlineContent = { Text("Systemfarben") },
                trailingContent = { Switch(checked = dynamicColor, onCheckedChange = null) },
                modifier = Modifier.padding(horizontal = 8.dp).toggleable(value = dynamicColor, role = Role.Switch, onValueChange = onDynamicColor),
            )
            ListItem(
                headlineContent = { Text("Sperrbildschirm") },
                trailingContent = { Switch(checked = indicator, onCheckedChange = null) },
                modifier = Modifier.padding(horizontal = 8.dp).toggleable(value = indicator, role = Role.Switch, onValueChange = onIndicator),
            )
            HorizontalDivider(Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            ListItem(
                headlineContent = { Text("Backups") },
                trailingContent = { Text("›", style = MaterialTheme.typography.headlineSmall) },
                modifier = Modifier.padding(horizontal = 8.dp).clickable(onClick = onBackups),
            )
        }
    }
}

@Composable
fun ScreenTopBar(title: String, onBack: (() -> Unit)? = null) {
    TopAppBar(
        title = { Text(title) },
        windowInsets = WindowInsets(0),
        navigationIcon = {
            if (onBack != null) IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Zurück")
            }
        },
    )
}
