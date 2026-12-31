package com.bigos.evillimitter.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bigos.evillimitter.core.EngineState
import com.bigos.evillimitter.core.EvilLimiterViewModel
import com.bigos.evillimitter.core.NetEnv

private enum class Tab(val label: String) { HOSTS("Hosts"), MONITOR("Monitor"), ANALYZE("Analyze"), WATCH("Watch"), LOG("Log") }

@Composable
fun EvilLimiterApp(vm: EvilLimiterViewModel) {
    when (val state = vm.engineState) {
        is EngineState.Ready -> MainScaffold(vm, state)
        else -> SetupScreen(vm, state)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScaffold(vm: EvilLimiterViewModel, ready: EngineState.Ready) {
    var tab by rememberSaveable { mutableStateOf(Tab.HOSTS) }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Evil Limiter", fontWeight = FontWeight.Bold)
                        Text(
                            "${ready.env.interfaceName} · gw ${ready.env.gatewayIp}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == Tab.HOSTS, onClick = { tab = Tab.HOSTS },
                    icon = { Icon(Icons.Filled.Devices, null) }, label = { Text(Tab.HOSTS.label) })
                NavigationBarItem(
                    selected = tab == Tab.MONITOR, onClick = { tab = Tab.MONITOR },
                    icon = { Icon(Icons.Filled.Speed, null) }, label = { Text(Tab.MONITOR.label) })
                NavigationBarItem(
                    selected = tab == Tab.ANALYZE, onClick = { tab = Tab.ANALYZE },
                    icon = { Icon(Icons.Filled.Analytics, null) }, label = { Text(Tab.ANALYZE.label) })
                NavigationBarItem(
                    selected = tab == Tab.WATCH, onClick = { tab = Tab.WATCH },
                    icon = { Icon(Icons.Filled.Visibility, null) }, label = { Text(Tab.WATCH.label) })
                NavigationBarItem(
                    selected = tab == Tab.LOG, onClick = { tab = Tab.LOG },
                    icon = { Icon(Icons.AutoMirrored.Filled.ReceiptLong, null) }, label = { Text(Tab.LOG.label) })
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                Tab.HOSTS -> HostsScreen(vm)
                Tab.MONITOR -> MonitorScreen(vm)
                Tab.ANALYZE -> AnalyzeScreen(vm)
                Tab.WATCH -> WatchScreen(vm)
                Tab.LOG -> LogScreen(vm)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SetupScreen(vm: EvilLimiterViewModel, state: EngineState) {
    var iface by rememberSaveable { mutableStateOf("") }
    var gwIp by rememberSaveable { mutableStateOf("") }
    var gwMac by rememberSaveable { mutableStateOf("") }
    var netmask by rememberSaveable { mutableStateOf("") }
    var advancedOpen by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.checkRoot() }

    Scaffold { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // ---- hero ----
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Shield, null, tint = MaterialTheme.colorScheme.onPrimaryContainer) }
                Spacer(Modifier.size(14.dp))
                Column {
                    Text("Evil Limiter", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "Monitor, limit & block LAN device bandwidth",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // ---- root status ----
            RootStatusCard(vm)

            // ---- auto-detected config ----
            DetectedConfigCard(vm)

            // ---- advanced override ----
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(Modifier.padding(16.dp)) {
                    Row(
                        Modifier.fillMaxWidth().clickable { advancedOpen = !advancedOpen },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Manual override (advanced)", style = MaterialTheme.typography.titleSmall)
                        Icon(Icons.Filled.ExpandMore, null)
                    }
                    AnimatedVisibility(advancedOpen) {
                        Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Leave blank to use the auto-detected values above.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            OutlinedTextField(iface, { iface = it }, label = { Text("Interface") },
                                singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(gwIp, { gwIp = it }, label = { Text("Gateway IP") },
                                singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(gwMac, { gwMac = it }, label = { Text("Gateway MAC") },
                                singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(netmask, { netmask = it }, label = { Text("Netmask") },
                                singleLine = true, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            if (state is EngineState.Error) {
                Text("Error: ${state.message}", color = MaterialTheme.colorScheme.error)
            }

            Spacer(Modifier.height(4.dp))

            if (state is EngineState.Initializing) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.size(10.dp))
                    Text("Initializing engine…")
                }
            } else {
                Button(
                    onClick = { vm.initialize(iface, gwIp, gwMac, netmask) },
                    enabled = vm.rootAvailable == true,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Icon(Icons.Filled.Shield, null)
                    Spacer(Modifier.size(8.dp))
                    Text("Initialize engine", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun RootStatusCard(vm: EvilLimiterViewModel) {
    val root = vm.rootAvailable
    val (container, onContainer) = when (root) {
        true -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        false -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        null -> MaterialTheme.colorScheme.surfaceContainer to MaterialTheme.colorScheme.onSurface
    }
    Card(colors = CardDefaults.cardColors(containerColor = container)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            when (root) {
                true -> Icon(Icons.Filled.CheckCircle, null, tint = onContainer)
                false -> Icon(Icons.Filled.Error, null, tint = onContainer)
                null -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = onContainer)
            }
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when (root) {
                        true -> "Root access granted"
                        false -> "Root access denied"
                        null -> "Requesting root access…"
                    },
                    color = onContainer, fontWeight = FontWeight.SemiBold,
                )
                Text(
                    when (root) {
                        true -> "Ready to run the ARP engine as root."
                        false -> "Grant the su prompt, then tap retry."
                        null -> "Approve the superuser request if prompted."
                    },
                    color = onContainer, style = MaterialTheme.typography.bodySmall,
                )
            }
            if (root != true) {
                IconButton(onClick = { vm.checkRoot() }) {
                    Icon(Icons.Filled.Refresh, "Retry", tint = onContainer)
                }
            }
        }
    }
}

@Composable
private fun DetectedConfigCard(vm: EvilLimiterViewModel) {
    val cfg: NetEnv? = vm.detectedConfig
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Router, null, tint = MaterialTheme.colorScheme.secondary)
                    Spacer(Modifier.size(8.dp))
                    Text("Detected configuration", style = MaterialTheme.typography.titleSmall)
                }
                if (vm.detecting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else IconButton(onClick = { vm.detectConfig() }, enabled = vm.rootAvailable == true) {
                    Icon(Icons.Filled.Refresh, "Re-detect")
                }
            }
            Spacer(Modifier.height(8.dp))
            when {
                cfg != null -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ConfigRow("Interface", cfg.interfaceName)
                    ConfigRow("Local IP", cfg.localIp)
                    ConfigRow("Local MAC", cfg.localMac)
                    ConfigRow("Gateway IP", cfg.gatewayIp)
                    ConfigRow("Gateway MAC", cfg.gatewayMac)
                    ConfigRow("Netmask", cfg.netmask)
                }
                vm.detecting -> Text("Resolving network environment…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                vm.detectError != null -> Text(vm.detectError!!,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                else -> Text("Grant root to auto-detect your network.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ConfigRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}
