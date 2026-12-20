package com.reservoirgeoscience.mobile

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.reservoirgeoscience.mobile.data.WellRepository
import kotlinx.coroutines.launch

/** Project screen: well list and imports from the Windows software. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WellListScreen(repo: WellRepository, onOpenWell: (Long) -> Unit, onCorrelation: () -> Unit, onMaps: () -> Unit, onIntelligence: () -> Unit = {}, theme: String = "system", onTheme: (String) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val wells by repo.observeWells().collectAsState(initial = emptyList())
    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    fun displayName(uri: Uri): String = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: uri.lastPathSegment ?: "file"

    fun import(uri: Uri?, las: Boolean) {
        if (uri == null) return
        val name = displayName(uri)
        scope.launch {
            busy = "Importing $name…"
            message = try {
                val report = context.contentResolver.openInputStream(uri)!!.bufferedReader().use { r ->
                    if (las) repo.importLas(r, name.substringBeforeLast('.'))
                    else repo.importAllWells(r, name) { well -> busy = "Importing $name: $well" }
                }
                "Imported ${report.wells} well(s), ${report.curves} curves, ${report.tops} tops, ${report.cores} cores."
            } catch (e: Exception) {
                "Import failed: ${e.message ?: e}"
            }
            busy = null
        }
    }

    val pickJson = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { import(it, las = false) }
    val pickLas = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { import(it, las = true) }

    // ---- project: save / open / new
    val activity = context as android.app.Activity
    var projectName by remember { mutableStateOf(ProjectFiles.name(context)) }
    var projectMenu by remember { mutableStateOf(false) }
    /** "open" or "new", waiting for the answer to "Save the current project first?" or for that save. */
    var pending by remember { mutableStateOf<String?>(null) }
    var ask by remember { mutableStateOf(false) }
    var afterSave by remember { mutableStateOf<String?>(null) }
    val pickProject = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = "Opening ${displayName(uri)}…"
            val r = runCatching { ProjectFiles.open(context, uri, displayName(uri)) }
            if (r.isSuccess) ProjectFiles.restart(activity)
            else { busy = null; message = "Open failed: ${r.exceptionOrNull()?.message}. The current project is unchanged." }
        }
    }
    fun go(action: String) {
        if (action == "open") pickProject.launch(arrayOf("*/*"))
        else scope.launch { busy = "Starting a new project…"; ProjectFiles.newProject(context); ProjectFiles.restart(activity) }
    }
    val saveProject = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val next = afterSave; afterSave = null
        if (uri != null) scope.launch {
            busy = "Saving the project…"
            val r = runCatching { ProjectFiles.save(context, uri, displayName(uri)) }
            busy = null
            projectName = ProjectFiles.name(context)
            message = r.fold({ "Project saved: ${displayName(uri)}" }, { "Saving failed: ${it.message}" })
            if (r.isSuccess && next != null) go(next)
        }
    }
    if (ask) androidx.compose.material3.AlertDialog(
        onDismissRequest = { ask = false; pending = null },
        title = { Text(if (pending == "open") "Open another project" else "New project") },
        text = { Text("The current project ($projectName) will be closed. Save it first?") },
        confirmButton = { TextButton(onClick = { ask = false; afterSave = pending; pending = null; saveProject.launch(ProjectFiles.fileName(context)) }) { Text("Save first") } },
        dismissButton = {
            Row {
                TextButton(onClick = { ask = false; pending = null }) { Text("Cancel") }
                TextButton(onClick = { val a = pending; ask = false; pending = null; a?.let(::go) }) { Text("Don't save") }
            }
        },
    )

    var themeMenu by remember { mutableStateOf(false) }
    val themes = listOf("system" to "Same as the phone", "light" to "Light", "dark" to "Dark")
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Reservoir Geoscience Mobile") },
            actions = {
                androidx.compose.foundation.layout.Box {
                    TextButton(onClick = { projectMenu = true }, enabled = busy == null) { Text("Project") }
                    androidx.compose.material3.DropdownMenu(expanded = projectMenu, onDismissRequest = { projectMenu = false }) {
                        androidx.compose.material3.DropdownMenuItem(text = { Text("Save project…") }, onClick = { projectMenu = false; saveProject.launch(ProjectFiles.fileName(context)) })
                        androidx.compose.material3.DropdownMenuItem(text = { Text("Open project…") }, onClick = { projectMenu = false; pending = "open"; ask = true })
                        androidx.compose.material3.DropdownMenuItem(text = { Text("New project") }, onClick = { projectMenu = false; pending = "new"; ask = true })
                    }
                }
                androidx.compose.foundation.layout.Box {
                    TextButton(onClick = { themeMenu = true }) { Text("Display: " + (if (theme == "system") "Auto" else themes.first { it.first == theme }.second)) }
                    androidx.compose.material3.DropdownMenu(expanded = themeMenu, onDismissRequest = { themeMenu = false }) {
                        themes.forEach { (k, l) ->
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text((if (k == theme) "✓ " else "") + l) },
                                onClick = { themeMenu = false; onTheme(k) },
                            )
                        }
                    }
                }
            },
        )
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Text("Project: $projectName", Modifier.padding(start = 12.dp, top = 8.dp), style = MaterialTheme.typography.titleSmall)
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { pickJson.launch(arrayOf("application/json", "text/plain", "*/*")) }, enabled = busy == null) {
                    Text("Import all wells (JSON)")
                }
                OutlinedButton(onClick = { pickLas.launch(arrayOf("*/*")) }, enabled = busy == null) { Text("Import LAS") }
            }
            if (wells.size >= 1) {
                Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onCorrelation, enabled = busy == null) { Text("Well Correlation") }
                    Button(onClick = onMaps, enabled = busy == null) { Text("Geological Maps") }
                }
                Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Button(onClick = onIntelligence, enabled = busy == null) { Text("Geoscience Intelligence") }
                }
            }
            busy?.let {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 12.dp))
                Text(it, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
            }
            message?.let { Text(it, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall) }
            if (wells.isEmpty() && busy == null) {
                Text(
                    "No wells yet. In the Windows software, use \"Export all wells\", copy the .json file to the phone, then import it here.",
                    Modifier.padding(16.dp),
                )
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(wells, key = { it.id }) { w ->
                    Column(Modifier.fillMaxWidth().clickable { onOpenWell(w.id) }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(w.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${w.curveCount} curves · ${w.topCount} tops · ${w.coreCount} cores" +
                                (if (w.x != null && w.y != null) " · X ${"%.0f".format(w.x)} Y ${"%.0f".format(w.y)}" else ""),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}
