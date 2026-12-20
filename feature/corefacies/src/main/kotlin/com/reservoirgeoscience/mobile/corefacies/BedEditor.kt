package com.reservoirgeoscience.mobile.corefacies

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.reservoirgeoscience.mobile.model.Bed
import com.reservoirgeoscience.mobile.model.CoreCatalog
import com.reservoirgeoscience.mobile.model.CoreCatalog.Opt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/** Description form of one bed, with the fields and code lists of the Windows software. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BedEditor(vm: CoreViewModel, state: CoreState, modifier: Modifier) {
    val core = state.core ?: return
    val i = state.selected
    val b = core.beds.getOrNull(i) ?: return
    val (top, base) = core.intervals()[i]
    fun set(f: (Bed) -> Bed) = vm.updateBed(i, f)
    var confirmDelete by remember { mutableStateOf(false) }
    var featOpen by remember { mutableStateOf(false) }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.closeEditor() }) { Text("‹ Log") }
            Text("Bed ${i + 1} of ${core.beds.size} · %.2f–%.2f m".format(top, base), Modifier.weight(1f), fontWeight = FontWeight.Bold)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(enabled = i > 0, onClick = { vm.edit(i - 1) }) { Text("‹ Bed above") }
            OutlinedButton(enabled = i < core.beds.size - 1, onClick = { vm.edit(i + 1) }) { Text("Bed below ›") }
        }

        Section("Thickness and contact")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            NumField("Thickness (cm)", b.t, i, Modifier.width(150.dp)) { v -> if (v > 0) set { it.copy(t = v) } }
            Picker("Base contact", b.base, CoreCatalog.BASES) { k -> set { it.copy(base = k) } }
        }

        Section("Lithology")
        b.lith.forEachIndexed { j, l ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Picker("Lith ${j + 1}", l.key, lithChoices()) { k -> set { it.copy(lith = it.lith.toMutableList().also { x -> x[j] = x[j].copy(key = k) }) } }
                if (l.key.isNotEmpty()) NumField("%", l.pct.toDouble(), i * 10 + j, Modifier.width(90.dp)) { v ->
                    set { it.copy(lith = it.lith.toMutableList().also { x -> x[j] = x[j].copy(pct = v.toInt().coerceIn(0, 100)) }) }
                }
            }
        }
        val pctSum = b.lith.filter { it.key.isNotEmpty() }.sumOf { it.pct }
        if (b.lith.count { it.key.isNotEmpty() } > 1 && pctSum != 100) Hint("Percentages add up to $pctSum %.")

        Section("Grain size / texture")
        val gs = listOf(Opt("", "(none)")) + CoreCatalog.GRAIN.map { Opt(it.key, it.label + if (it.carbonate) " (carbonate)" else "") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Picker("Base", b.gb, gs) { k -> set { it.copy(gb = k) } }
            Picker("Top", b.gt, gs) { k -> set { it.copy(gt = k) } }
        }
        Picker("Trend", b.tr, CoreCatalog.TREND) { k -> set { it.copy(tr = k) } }

        Section("Colour, shows, bioturbation")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Picker("Colour", b.col, listOf(Opt("", "(none)")) + CoreCatalog.COLORS.keys.map { Opt(it, it) } +
                (if (b.col.isNotEmpty() && b.col !in CoreCatalog.COLORS) listOf(Opt(b.col, b.col)) else emptyList())) { k -> set { it.copy(col = k) } }
            Picker("Hydrocarbons", b.hc, CoreCatalog.HC) { k -> set { it.copy(hc = k) } }
        }
        Text("Bioturbation index (BI)", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (0..6).forEach { n -> FilterChip(b.bi == n, { set { it.copy(bi = n) } }, { Text("$n") }) }
        }
        Picker("Visual porosity", b.por, CoreCatalog.POROSITY) { k -> set { it.copy(por = k) } }

        Section("Structures, fossils, trace fossils")
        Text(
            if (b.feat.isEmpty()) "None selected." else b.feat.joinToString(", ") { CoreCatalog.FEATURE_LABEL[it] ?: it },
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedButton(onClick = { featOpen = true }) { Text("Choose (${b.feat.size})") }

        Section("Facies and interpretation")
        TextF("Facies (e.g. F3)", b.fac) { v -> set { it.copy(fac = v) } }
        val used = core.faciesTable()
        if (used.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            used.forEach { f -> FilterChip(b.fac.trim() == f.label, { set { it.copy(fac = f.label) } }, { Text(f.label) }) }
        }
        if (core.assocs.isNotEmpty()) Picker("Facies association", b.assoc, listOf(Opt("", "(none)")) + core.assocs.map { Opt(it, it) } +
            (if (b.assoc.isNotEmpty() && b.assoc !in core.assocs) listOf(Opt(b.assoc, b.assoc)) else emptyList())) { k -> set { it.copy(assoc = k) } }
        else TextF("Facies association", b.assoc) { v -> set { it.copy(assoc = v) } }
        TextF("Interpretation", b.interp) { v -> set { it.copy(interp = v) } }
        Picker("Validation status", b.vs, CoreCatalog.VALIDATION) { k ->
            set { it.copy(vs = k, vsd = if (k.isNotEmpty()) java.time.LocalDate.now().toString() else "") }
        }
        if (b.vs.isNotEmpty()) TextF("Validation note", b.vsn) { v -> set { it.copy(vsn = v) } }

        Section("Stratigraphy")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextF("Formation", b.form, Modifier.weight(1f)) { v -> set { it.copy(form = v) } }
            TextF("Unit", b.unit, Modifier.weight(1f)) { v -> set { it.copy(unit = v) } }
        }
        TextF("Age", b.age) { v -> set { it.copy(age = v) } }

        Section("Core and samples")
        Picker("Core condition", b.cond, CoreCatalog.COND) { k -> set { it.copy(cond = k) } }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CoreCatalog.SAMPLES.forEach { s ->
                FilterChip(s.key in b.smp, { set { it.copy(smp = if (s.key in it.smp) it.smp - s.key else it.smp + s.key) } }, { Text(s.label) })
            }
        }

        Section("Description")
        OutlinedTextField(b.note, { v -> set { it.copy(note = v) } }, Modifier.fillMaxWidth().heightIn(min = 110.dp), label = { Text("Free description") })

        Section("Photo of the bed")
        BedPhoto(vm, i, b)

        HorizontalDivider()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.split(i) }) { Text("Split bed") }
            OutlinedButton(enabled = core.beds.size > 1, onClick = { confirmDelete = true }) { Text("Delete bed") }
        }
        Hint("Changes are saved automatically.")
    }

    if (featOpen) FeatureDialog(b.feat, onDismiss = { featOpen = false }) { k ->
        set { it.copy(feat = if (k in it.feat) it.feat - k else it.feat + k) }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete bed ${i + 1}?") },
        text = { Text("The beds below move up by ${fmtCm(b.t)} cm.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; vm.delete(i) }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

@Composable
private fun FeatureDialog(selected: List<String>, onDismiss: () -> Unit, onToggle: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        title = { Text("Structures and fossils") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                CoreCatalog.FEATURES.forEach { g ->
                    Text(g.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                    g.items.forEach { o ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(o.key in selected, { onToggle(o.key) })
                            Text(o.label)
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun BedPhoto(vm: CoreViewModel, i: Int, b: Bed) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(b.photo) {
        preview = withContext(Dispatchers.IO) {
            vm.photoFile(b.photo)?.takeIf { it.exists() }?.let { f ->
                val o = BitmapFactory.Options().apply { inSampleSize = 4 }
                BitmapFactory.decodeFile(f.path, o)?.asImageBitmap()
            }
        }
    }
    fun take(uri: Uri) = scope.launch {
        val jpeg = withContext(Dispatchers.IO) { runCatching { compress(ctx, uri) }.getOrNull() }
        if (jpeg == null) vm.say("Photo not read.") else vm.setPhoto(i, jpeg)
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) take(uri) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> val u = cameraUri; if (ok && u != null) take(u) }

    preview?.let { Image(it, "Bed photo", Modifier.fillMaxWidth().heightIn(max = 320.dp), contentScale = ContentScale.Fit) }
    if (preview == null && b.photo.isNotEmpty() && !b.photo.startsWith("rgphoto:")) Hint("This bed has a photo stored in the Windows format.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            val dir = File(ctx.cacheDir, "camera").apply { mkdirs() }
            val f = File(dir, "bed.jpg")
            val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".corephotos", f)
            cameraUri = u
            runCatching { camera.launch(u) }.onFailure { vm.say("No camera app found.") }
        }) { Text("Take photo") }
        OutlinedButton(onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text("From gallery") }
        if (b.photo.isNotEmpty()) TextButton(onClick = { vm.removePhoto(i) }) { Text("Remove") }
    }
    Hint("Photos are reduced to 1600 px and go into the exported JSON, as in Windows.")
}

/** Reads a picture (rotation applied), reduces it to 1600 px on the long side, JPEG 85 %. */
private fun compress(ctx: Context, uri: Uri): ByteArray {
    val max = 1600
    val bmp: Bitmap = if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
            val s = maxOf(info.size.width, info.size.height)
            if (s > max) d.setTargetSize(info.size.width * max / s, info.size.height * max / s)
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= max) sample *= 2
        val raw = ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }!!
        val s = maxOf(raw.width, raw.height)
        if (s > max) Bitmap.createScaledBitmap(raw, raw.width * max / s, raw.height * max / s, true) else raw
    }
    return ByteArrayOutputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it); it.toByteArray() }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun Hint(t: String) = Text(t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun TextF(label: String, value: String, modifier: Modifier = Modifier.fillMaxWidth(), onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, modifier, label = { Text(label) }, singleLine = true)
}

/** Number field that keeps what is typed (e.g. "2.") and sends only valid numbers. */
@Composable
private fun NumField(label: String, value: Double, key: Int, modifier: Modifier, onValue: (Double) -> Unit) {
    var text by remember(key) { mutableStateOf(fmtCm(value)) }
    var sent by remember(key) { mutableStateOf(value) }
    if (value != sent) { sent = value; text = fmtCm(value) }
    OutlinedTextField(
        text,
        { t ->
            text = t
            t.trim().replace(',', '.').toDoubleOrNull()?.let { v -> sent = v; onValue(v) }
        },
        modifier, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        isError = text.trim().replace(',', '.').toDoubleOrNull() == null,
    )
}

@Composable
private fun Picker(label: String, value: String, options: List<Opt>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) {
            Text("$label: ${options.firstOrNull { it.key == value }?.label ?: value.ifEmpty { "(none)" }}")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { o -> DropdownMenuItem(text = { Text(o.label) }, onClick = { open = false; onPick(o.key) }) }
        }
    }
}
