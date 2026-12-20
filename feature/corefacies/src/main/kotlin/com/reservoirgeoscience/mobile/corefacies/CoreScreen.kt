package com.reservoirgeoscience.mobile.corefacies

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reservoirgeoscience.mobile.model.CoreCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Core & Facies: cores of a well, sedimentological log, bed descriptions and photos. */
@Composable
fun CoreScreen(viewModel: CoreViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    LaunchedEffect(state.message) {
        state.message?.let { Toast.makeText(ctx, it, Toast.LENGTH_LONG).show(); viewModel.consumeMessage() }
    }
    when {
        state.loading -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        state.core == null -> CoreList(viewModel, state, modifier)
        state.editing -> {
            BackHandler { viewModel.closeEditor() }
            BedEditor(viewModel, state, modifier)
        }
        else -> {
            BackHandler { viewModel.closeCore() }
            CoreView(viewModel, state, modifier)
        }
    }
}

@Composable
private fun CoreList(vm: CoreViewModel, state: CoreState, modifier: Modifier) {
    val ctx = LocalContext.current
    var newCore by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<Long?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = runCatching { ctx.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() } }
            text.onSuccess { vm.importCore(it) }.onFailure { vm.say("File not read: ${it.message}") }
        }
    }
    Column(modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Cores of ${state.wellName}", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { newCore = true }) { Text("New core") }
            OutlinedButton(onClick = { pick.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) { Text("Import core JSON") }
        }
        Text(
            "Describe a core bed by bed, with the code lists of the Windows software. " +
                "\"Export JSON\" makes a file that the Windows Import button opens. Cores changed on the phone are kept when you import \"all wells\" again.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.cores.isEmpty()) Text("No core yet for this well.", style = MaterialTheme.typography.bodyMedium)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(state.cores, key = { it.id }) { c ->
                Card(Modifier.fillMaxWidth().clickable { vm.open(c.id) }) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Core ${c.number}", fontWeight = FontWeight.Bold)
                            Text(
                                (c.top?.let { "Top %.2f m · ".format(it) } ?: "") + "${c.bedCount} bed${if (c.bedCount == 1) "" else "s"}" +
                                    if (c.editedOnPhone) " · described on the phone" else "",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        TextButton(onClick = { confirmDelete = c.id }) { Text("Delete") }
                    }
                }
            }
        }
    }
    if (newCore) NewCoreDialog(onDismiss = { newCore = false }) { no, top -> newCore = false; vm.create(no, top) }
    confirmDelete?.let { id ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete this core?") },
            text = { Text("Its description and photos are removed from the phone. Export it first if you need it.") },
            confirmButton = { TextButton(onClick = { confirmDelete = null; vm.deleteCore(id) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun NewCoreDialog(onDismiss: () -> Unit, onCreate: (String, Double) -> Unit) {
    var no by remember { mutableStateOf("1") }
    var top by remember { mutableStateOf("") }
    val t = top.trim().replace(',', '.').toDoubleOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New core") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(no, { no = it }, label = { Text("Core number") }, singleLine = true)
                OutlinedTextField(top, { top = it }, label = { Text("Top depth (m)") }, singleLine = true, isError = top.isNotBlank() && t == null)
            }
        },
        confirmButton = { TextButton(enabled = t != null, onClick = { onCreate(no.trim(), t ?: 0.0) }) { Text("Create") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun CoreView(vm: CoreViewModel, state: CoreState, modifier: Modifier) {
    val core = state.core ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var zoom by rememberSaveable { mutableFloatStateOf(3f) }
    var header by remember { mutableStateOf(false) }
    var sheet by rememberSaveable { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val r = runCatching {
                val text = vm.exportText()
                withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use { it.write(text) } }
            }
            vm.say(r.fold({ "Core exported. In Windows: open the well, then Import this file." }, { "Export failed: ${it.message}" }))
        }
    }
    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { vm.closeCore() }) { Text("‹ Cores") }
            Text("Core ${core.core} · %.2f–%.2f m".format(core.top, core.base), fontWeight = FontWeight.Bold)
            OutlinedButton(onClick = { header = true }) { Text("Core info") }
            OutlinedButton(onClick = { zoom = (zoom / 1.5f).coerceAtLeast(0.3f) }) { Text("−") }
            OutlinedButton(onClick = { zoom = (zoom * 1.5f).coerceAtMost(30f) }) { Text("+") }
            FilterChip(sheet, { sheet = !sheet }, { Text("Core sheet") })
            Button(onClick = { save.launch("${core.well.ifEmpty { "well" }}_core${core.core}.json".replace(Regex("[^A-Za-z0-9._-]"), "_")) }) { Text("Export JSON") }
        }
        if (sheet) {
            Text(
                "Same sheet as the Windows software (drawn by its own engine). Pinch to zoom. Tap \"Core sheet\" again to edit the beds.",
                Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            androidx.compose.runtime.key(core) { CoreSheetView(vm::sheetDocument, Modifier.fillMaxSize()) }
            return@Column
        }
        val sel = state.selected
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(enabled = sel >= 0, onClick = { vm.edit(sel) }) { Text("Describe bed") }
            OutlinedButton(onClick = { vm.addBelow(sel) }) { Text("Add bed below") }
            OutlinedButton(enabled = sel >= 0, onClick = { vm.split(sel) }) { Text("Split") }
            OutlinedButton(enabled = sel > 0, onClick = { vm.move(sel, -1) }) { Text("Up") }
            OutlinedButton(enabled = sel >= 0 && sel < core.beds.size - 1, onClick = { vm.move(sel, 1) }) { Text("Down") }
        }
        if (sel >= 0) core.beds.getOrNull(sel)?.let { b ->
            val (a, z) = core.intervals()[sel]
            Text(
                "Bed ${sel + 1}: %.2f–%.2f m (%s cm) · %s".format(a, z, fmtCm(b.t), b.lithText()) +
                    (if (b.fac.isNotBlank()) " · ${b.fac}" else "") + (if (b.photo.isNotEmpty()) " · photo" else ""),
                Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall,
            )
        }
        HorizontalDivider(Modifier.padding(top = 4.dp))
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
            CoreLog(core, sel, zoom, state.tops, onTap = { i -> if (i == sel) vm.edit(i) else vm.select(i) }, modifier = Modifier.fillMaxWidth())
            Text(
                "Tap a bed to select it, tap it again to describe it.",
                Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (header) CoreInfoDialog(core.core, core.top, onDismiss = { header = false }) { no, top ->
        header = false
        vm.updateCore { it.copy(core = no, top = top) }
    }
}

@Composable
private fun CoreInfoDialog(no0: String, top0: Double, onDismiss: () -> Unit, onSave: (String, Double) -> Unit) {
    var no by remember { mutableStateOf(no0) }
    var top by remember { mutableStateOf("%.2f".format(top0)) }
    val t = top.trim().replace(',', '.').toDoubleOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Core info") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(no, { no = it }, label = { Text("Core number") }, singleLine = true)
                OutlinedTextField(top, { top = it }, label = { Text("Top depth (m)") }, singleLine = true, isError = t == null)
                Text("Bed depths follow from the top depth and the bed thicknesses, as in Windows.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = t != null && no.isNotBlank(), onClick = { onSave(no.trim(), t ?: top0) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

internal fun fmtCm(v: Double): String = if (v == Math.rint(v)) v.toLong().toString() else "%.1f".format(v)

internal fun lithChoices() = listOf(CoreCatalog.Opt("", "(none)")) + CoreCatalog.LITH
