package com.bigos.evillimiter.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bigos.evillimiter.core.AnalyzeRow
import com.bigos.evillimiter.core.ByteValue
import com.bigos.evillimiter.core.EvilLimiterViewModel
import com.bigos.evillimiter.core.Host
import com.bigos.evillimiter.core.ScanIntensity
import java.io.File

/* ============================ HOSTS ============================ */

@Composable
fun HostsScreen(vm: EvilLimiterViewModel) {
    val selection = remember { mutableStateListOf<Host>() }
    var showScan by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var showLimit by remember { mutableStateOf(false) }
    var showBlock by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = { showScan = true }, enabled = !vm.scanning) {
                if (vm.scanning) {
                    CircularProgressIndicator(Modifier.padding(end = 8.dp), strokeWidth = 2.dp)
                    Text("Scanning…")
                } else Text("Scan")
            }
            OutlinedButton(onClick = { showAdd = true }) { Text("Add") }
            OutlinedButton(onClick = { showExport = true }) { Text("Export") }
            if (vm.hosts.isNotEmpty()) {
                OutlinedButton(onClick = {
                    if (selection.size == vm.hosts.size) selection.clear()
                    else { selection.clear(); selection.addAll(vm.hosts) }
                }) { Text(if (selection.size == vm.hosts.size) "Deselect all" else "Select all") }
            }
        }
        HorizontalDivider()

        if (vm.hosts.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No hosts. Run a scan to discover devices.",
                    style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(vm.hosts) { index, host ->
                    HostCard(
                        id = index, host = host, status = vm.statusOf(host),
                        selected = selection.contains(host),
                        onToggle = {
                            if (selection.contains(host)) selection.remove(host) else selection.add(host)
                        },
                    )
                }
            }

            if (selection.isNotEmpty()) {
                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${selection.size} selected", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.weight(1f))
                    FilledTonalButton(onClick = { showLimit = true }) { Text("Limit") }
                    Button(
                        onClick = { showBlock = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) { Text("Block") }
                    OutlinedButton(onClick = {
                        vm.free(selection.toList()); selection.clear()
                    }) { Text("Free") }
                }
            }
        }
    }

    if (showScan) ScanDialog(onDismiss = { showScan = false }) { range, intensity ->
        showScan = false; selection.clear(); vm.scan(range, intensity)
    }
    if (showAdd) AddHostDialog(onDismiss = { showAdd = false }) { ip, mac, name ->
        showAdd = false; vm.addHost(ip, mac, name)
    }
    if (showLimit) LimitDialog(onDismiss = { showLimit = false }) { rate, up, down ->
        showLimit = false; vm.limit(selection.toList(), rate, up, down); selection.clear()
    }
    if (showBlock) BlockDialog(onDismiss = { showBlock = false }) { up, down ->
        showBlock = false; vm.block(selection.toList(), up, down); selection.clear()
    }
    if (showExport) ExportImportDialog(vm, onDismiss = { showExport = false })
}

@Composable
private fun HostCard(id: Int, host: Host, status: String, selected: Boolean, onToggle: () -> Unit) {
    val accent = when {
        host.blocked -> MaterialTheme.colorScheme.error
        host.limited -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Card(
        onClick = onToggle,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = selected, onCheckedChange = { onToggle() })
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(8.dp)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(accent),
                    )
                    Spacer(Modifier.size(8.dp))
                    Text("[$id]  ${host.ip}", style = MaterialTheme.typography.titleSmall,
                        fontFamily = FontFamily.Monospace)
                }
                Text(host.mac, style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!host.name.isNullOrBlank()) {
                    Text(host.name!!, style = MaterialTheme.typography.bodySmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                StatusBadge(text = if (host.blocked) "blocked" else status, accent = accent)
                Row(Modifier.padding(top = 4.dp)) {
                    if (host.spoofed) Tag("spoof")
                    if (host.watched) Tag("watch")
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(text: String, accent: androidx.compose.ui.graphics.Color) {
    Box(
        Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
            .background(accent.copy(alpha = 0.16f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(text, color = accent, style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun Tag(text: String) {
    Text(text, style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(start = 4.dp))
}

/* ============================ MONITOR ============================ */

@Composable
fun MonitorScreen(vm: EvilLimiterViewModel) {
    // Spoof + monitor every known host while this screen is visible.
    val temporarilyAdded = remember { mutableStateListOf<Host>() }
    DisposableEffect(Unit) {
        val added = vm.startMonitoring(vm.hosts.toList())
        temporarilyAdded.addAll(added)
        onDispose { vm.stopMonitoring(temporarilyAdded.toList()) }
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Live bandwidth", style = MaterialTheme.typography.titleMedium)
        Text("Values update ~2×/s for spoofed hosts.", style = MaterialTheme.typography.labelSmall)
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        if (vm.hosts.isEmpty()) {
            Text("No hosts to monitor.")
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(vm.hosts) { host ->
                val r = vm.monitorResult(host)
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text("${host.ip}  ${host.name ?: ""}",
                            style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace)
                        if (r == null) {
                            Text("not monitored", style = MaterialTheme.typography.bodySmall)
                        } else {
                            Text("↑ ${r.uploadRate}  (total ${r.uploadTotalSize}, ${r.uploadTotalCount} pkts)",
                                fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                            Text("↓ ${r.downloadRate}  (total ${r.downloadTotalSize}, ${r.downloadTotalCount} pkts)",
                                fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

/* ============================ ANALYZE ============================ */

@Composable
fun AnalyzeScreen(vm: EvilLimiterViewModel) {
    val selection = remember { mutableStateListOf<Host>() }
    var duration by remember { mutableStateOf("30") }
    var running by remember { mutableStateOf(false) }
    var rows by remember { mutableStateOf<List<AnalyzeRow>>(emptyList()) }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Analyze traffic", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(duration, { duration = it }, label = { Text("Duration (s)") },
                singleLine = true, modifier = Modifier.weight(1f))
            Button(
                enabled = !running && selection.isNotEmpty(),
                onClick = {
                    running = true; rows = emptyList()
                    vm.analyze(selection.toList(), duration.toIntOrNull() ?: 30) {
                        rows = it; running = false
                    }
                },
            ) { Text(if (running) "Running…" else "Run") }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))

        Text("Select hosts:", style = MaterialTheme.typography.labelLarge)
        HostPicker(vm.hosts, selection)

        if (rows.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            val maxUp = (rows.maxOfOrNull { it.uploadBytes } ?: 1L).coerceAtLeast(1)
            val maxDown = (rows.maxOfOrNull { it.downloadBytes } ?: 1L).coerceAtLeast(1)
            LazyColumn {
                items(rows) { row ->
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Text("[${row.id}] ${row.ip} ${row.name}",
                            fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        Text("↑ ${ByteValue(row.uploadBytes)}", style = MaterialTheme.typography.labelSmall)
                        LinearProgressIndicator(
                            progress = { (row.uploadBytes.toFloat() / maxUp) },
                            modifier = Modifier.fillMaxWidth())
                        Text("↓ ${ByteValue(row.downloadBytes)}", style = MaterialTheme.typography.labelSmall)
                        LinearProgressIndicator(
                            progress = { (row.downloadBytes.toFloat() / maxDown) },
                            modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

/* ============================ WATCH ============================ */

@Composable
fun WatchScreen(vm: EvilLimiterViewModel) {
    @Suppress("UNUSED_EXPRESSION") vm.watchTick // observe for recomposition
    val selection = remember { mutableStateListOf<Host>() }
    var showSet by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Reconnect watch", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistChip(onClick = {}, label = { Text("interval ${vm.watchInterval}s") })
            AssistChip(onClick = {}, label = { Text("intensity ${vm.watchIntensity}") })
            AssistChip(onClick = {}, label = {
                Text("range " + (vm.watchRange?.let { "${it.size}" } ?: "default"))
            })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = selection.isNotEmpty(), onClick = {
                vm.watchAdd(selection.toList()); selection.clear()
            }) { Text("Watch") }
            OutlinedButton(enabled = selection.isNotEmpty(), onClick = {
                vm.watchRemove(selection.toList()); selection.clear()
            }) { Text("Unwatch") }
            OutlinedButton(onClick = { showSet = true }) { Text("Settings") }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))

        Text("Hosts (tap to select):", style = MaterialTheme.typography.labelLarge)
        HostPicker(vm.hosts, selection, maxHeightItems = 4)

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text("Reconnection history", style = MaterialTheme.typography.labelLarge)
        val log = vm.watchLog
        if (log.isEmpty()) Text("none", style = MaterialTheme.typography.bodySmall)
        else LazyColumn {
            items(log) { e ->
                Text("${e.oldMac}  ${e.oldIp} → ${e.newIp}  (${e.time})",
                    fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 2.dp))
            }
        }
    }

    if (showSet) WatchSetDialog(vm, onDismiss = { showSet = false })
}

/* ============================ LOG ============================ */

@Composable
fun LogScreen(vm: EvilLimiterViewModel) {
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Activity log", style = MaterialTheme.typography.titleMedium)
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(vm.logLines) { line ->
                val color = when {
                    line.startsWith("ERROR") -> MaterialTheme.colorScheme.error
                    line.startsWith("WARN") -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.onSurface
                }
                Text(line, color = color, fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 1.dp))
            }
        }
    }
}

/* ============================ SHARED ============================ */

@Composable
private fun HostPicker(hosts: List<Host>, selection: MutableList<Host>, maxHeightItems: Int = 6) {
    LazyColumn(Modifier.fillMaxWidth()) {
        itemsIndexed(hosts) { index, host ->
            Row(
                Modifier.fillMaxWidth().clickable {
                    if (selection.contains(host)) selection.remove(host) else selection.add(host)
                }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = selection.contains(host),
                    onCheckedChange = {
                        if (selection.contains(host)) selection.remove(host) else selection.add(host)
                    })
                Text("[$index] ${host.ip}  ${host.name ?: ""}",
                    fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScanDialog(onDismiss: () -> Unit, onConfirm: (String?, Int) -> Unit) {
    var range by remember { mutableStateOf("") }
    var intensity by remember { mutableStateOf(ScanIntensity.NORMAL) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Scan network") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(range, { range = it }, singleLine = true,
                    label = { Text("Range (blank = whole subnet)") },
                    placeholder = { Text("192.168.1.1-192.168.1.50 or /24") })
                Text("Intensity")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(ScanIntensity.QUICK to "Quick", ScanIntensity.NORMAL to "Normal",
                        ScanIntensity.INTENSE to "Intense").forEach { (v, l) ->
                        FilterChip(selected = intensity == v, onClick = { intensity = v }, label = { Text(l) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(range.ifBlank { null }, intensity) }) { Text("Scan") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun AddHostDialog(onDismiss: () -> Unit, onConfirm: (String, String?, String?) -> Unit) {
    var ip by remember { mutableStateOf("") }
    var mac by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add host") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(ip, { ip = it }, label = { Text("IP address") }, singleLine = true)
                OutlinedTextField(mac, { mac = it }, label = { Text("MAC (blank = resolve)") }, singleLine = true)
                OutlinedTextField(name, { name = it }, label = { Text("Name (optional)") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(ip.trim(), mac.trim().ifBlank { null }, name.trim().ifBlank { null }) }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private val RATE_UNITS = listOf("kbit", "mbit", "gbit")

@Composable
private fun LimitDialog(onDismiss: () -> Unit, onConfirm: (String, Boolean, Boolean) -> Unit) {
    var amount by remember { mutableStateOf("1") }
    var unit by remember { mutableStateOf("mbit") }
    var up by remember { mutableStateOf(true) }
    var down by remember { mutableStateOf(true) }
    val isValid = amount.isNotBlank() && amount.toLongOrNull() != null && amount.toLong() > 0
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Limit bandwidth") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it.filter(Char::isDigit).take(6) },
                    singleLine = true,
                    label = { Text("Rate") },
                    placeholder = { Text("e.g. 200, 1, 2") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
                    ),
                    isError = amount.isNotBlank() && !isValid,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RATE_UNITS.forEach { u ->
                        FilterChip(selected = unit == u, onClick = { unit = u }, label = { Text(u) })
                    }
                }
                DirectionToggles(up, { up = it }, down, { down = it })
            }
        },
        confirmButton = {
            TextButton(enabled = isValid, onClick = { onConfirm("$amount$unit", up, down) }) { Text("Limit") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun BlockDialog(onDismiss: () -> Unit, onConfirm: (Boolean, Boolean) -> Unit) {
    var up by remember { mutableStateOf(true) }
    var down by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Block internet") },
        text = { DirectionToggles(up, { up = it }, down, { down = it }) },
        confirmButton = { TextButton(onClick = { onConfirm(up, down) }) { Text("Block") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun DirectionToggles(up: Boolean, onUp: (Boolean) -> Unit, down: Boolean, onDown: (Boolean) -> Unit) {
    Column {
        Text("Leave both off to affect both directions.", style = MaterialTheme.typography.labelSmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = up, onCheckedChange = onUp); Text("Upload", Modifier.padding(start = 8.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = down, onCheckedChange = onDown); Text("Download", Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun WatchSetDialog(vm: EvilLimiterViewModel, onDismiss: () -> Unit) {
    var attribute by remember { mutableStateOf("interval") }
    var value by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Watch settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("interval", "intensity", "range").forEach {
                        FilterChip(selected = attribute == it, onClick = { attribute = it }, label = { Text(it) })
                    }
                }
                OutlinedTextField(value, { value = it }, singleLine = true, label = { Text("Value") })
            }
        },
        confirmButton = { TextButton(onClick = { vm.watchSet(attribute, value.trim()); onDismiss() }) { Text("Set") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ExportImportDialog(vm: EvilLimiterViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var filename by remember { mutableStateOf("hosts.json") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export / Import hosts") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Stored in the app's files dir (base64-encoded).",
                    style = MaterialTheme.typography.labelSmall)
                OutlinedTextField(filename, { filename = it }, singleLine = true, label = { Text("Filename") })
                Text(context.filesDir.absolutePath + "/", style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace)
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.exportJson(File(context.filesDir, filename)); onDismiss() }) { Text("Export") }
        },
        dismissButton = {
            TextButton(onClick = { vm.importJson(File(context.filesDir, filename)); onDismiss() }) { Text("Import") }
        },
    )
}
