package com.reservoirgeoscience.mobile.petro

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reservoirgeoscience.mobile.compute.Electrofacies
import com.reservoirgeoscience.mobile.compute.PermeabilityModel
import com.reservoirgeoscience.mobile.compute.PetroParameters
import com.reservoirgeoscience.mobile.compute.PorosityMethod
import com.reservoirgeoscience.mobile.compute.SwModel
import com.reservoirgeoscience.mobile.compute.SwPorosity
import com.reservoirgeoscience.mobile.compute.VshMethod
import com.reservoirgeoscience.mobile.compute.VshSource
import com.reservoirgeoscience.mobile.welllog.CurveStyle
import com.reservoirgeoscience.mobile.welllog.DepthTrack
import com.reservoirgeoscience.mobile.welllog.DepthWindow
import com.reservoirgeoscience.mobile.welllog.LogTrack
import com.reservoirgeoscience.mobile.welllog.TopsTrack
import com.reservoirgeoscience.mobile.welllog.parseColor

/** Petrophysical Analysis: parameters, computed tracks and net-pay summary by zone. */
@Composable
fun PetroScreen(viewModel: PetroViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(state.output) { if (state.output != null) tab = 1 }

    if (state.loading) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    Column(modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab) {
            listOf("Parameters", "Logs", "Summary").forEachIndexed { i, t ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }, enabled = i == 0 || state.output != null)
            }
        }
        when (tab) {
            0 -> ParametersTab(state, viewModel)
            1 -> ResultsTab(state, viewModel)
            else -> SummaryTab(state)
        }
    }
}

@Composable
private fun ParametersTab(state: PetroState, vm: PetroViewModel) {
    val p = state.params
    val i = state.inputs
    val options = listOf("") + state.curveNames
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(state.wellName, style = MaterialTheme.typography.titleMedium)
        Section("Input curves")
        Picker("Gamma ray", i.gr, options, { it.ifEmpty { "(none)" } }) { vm.setInputs(i.copy(gr = it)) }
        Picker("Bulk density", i.rhob, options, { it.ifEmpty { "(none)" } }) { vm.setInputs(i.copy(rhob = it)) }
        Picker("Neutron porosity", i.nphi, options, { it.ifEmpty { "(none)" } }) { vm.setInputs(i.copy(nphi = it)) }
        Picker("Deep resistivity", i.rt, options, { it.ifEmpty { "(none)" } }) { vm.setInputs(i.copy(rt = it)) }

        Section("Shale volume")
        Picker("Vsh from", p.vshSource, VshSource.entries, { mapOf(VshSource.GR to "Gamma ray", VshSource.NEUTRON_DENSITY to "Neutron-density", VshSource.MINIMUM to "Minimum of GR and ND")[it]!! }) { vm.setParams(p.copy(vshSource = it)) }
        Picker("GR shape", p.vshMethod, VshMethod.entries, { mapOf(VshMethod.LINEAR to "Linear", VshMethod.LARIONOV_TERTIARY to "Larionov (Tertiary)", VshMethod.LARIONOV_OLDER to "Larionov (older rocks)", VshMethod.CLAVIER to "Clavier", VshMethod.STEIBER to "Steiber")[it]!! }) { vm.setParams(p.copy(vshMethod = it)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Num("GR clean (gAPI)", p.grClean, Modifier.weight(1f)) { vm.setParams(p.copy(grClean = it)) }
            Num("GR shale (gAPI)", p.grShale, Modifier.weight(1f)) { vm.setParams(p.copy(grShale = it)) }
        }
        OutlinedButton(onClick = vm::autoGr) { Text("GR clean / shale = P5 / P95") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Num("NPHI shale", p.neutronShale, Modifier.weight(1f)) { vm.setParams(p.copy(neutronShale = it)) }
            Num("RHOB shale (g/cc)", p.densityShale, Modifier.weight(1f)) { vm.setParams(p.copy(densityShale = it)) }
        }

        Section("Porosity")
        Picker("PHIT method", p.porosityMethod, PorosityMethod.entries, { mapOf(PorosityMethod.ND_AVERAGE to "Neutron-density average", PorosityMethod.ND_RMS to "Neutron-density RMS", PorosityMethod.DENSITY to "Density only", PorosityMethod.NEUTRON to "Neutron only")[it]!! }) { vm.setParams(p.copy(porosityMethod = it)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Num("Matrix ρ (g/cc)", p.matrixDensity, Modifier.weight(1f)) { vm.setParams(p.copy(matrixDensity = it)) }
            Num("Fluid ρ (g/cc)", p.fluidDensity, Modifier.weight(1f)) { vm.setParams(p.copy(fluidDensity = it)) }
        }
        Num("Shale porosity PHIT_sh", p.shalePorosity) { vm.setParams(p.copy(shalePorosity = it)) }

        Section("Water saturation")
        Picker("Sw model", p.swModel, SwModel.entries, { mapOf(SwModel.ARCHIE to "Archie (clean sand)", SwModel.SIMANDOUX to "Simandoux (shaly sand)", SwModel.INDONESIA to "Indonesia / Poupon-Leveaux")[it]!! }) { vm.setParams(p.copy(swModel = it)) }
        Picker("Porosity used", p.swPorosity, SwPorosity.entries, { it.name }) { vm.setParams(p.copy(swPorosity = it)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Num("a", p.a, Modifier.weight(1f)) { vm.setParams(p.copy(a = it)) }
            Num("m", p.m, Modifier.weight(1f)) { vm.setParams(p.copy(m = it)) }
            Num("n", p.n, Modifier.weight(1f)) { vm.setParams(p.copy(n = it)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Num("Rw (ohm.m)", p.rw, Modifier.weight(1f)) { vm.setParams(p.copy(rw = it)) }
            if (p.swModel != SwModel.ARCHIE) Num("Rsh (ohm.m)", p.rsh, Modifier.weight(1f)) { vm.setParams(p.copy(rsh = it)) }
        }

        Section("Permeability")
        Picker("Model", p.permeabilityModel, PermeabilityModel.entries, { mapOf(PermeabilityModel.TIMUR to "Timur", PermeabilityModel.COATES to "Coates", PermeabilityModel.WYLLIE_ROSE to "Wyllie-Rose")[it]!! }) { vm.setParams(p.copy(permeabilityModel = it)) }
        Num("Swi", p.swi) { vm.setParams(p.copy(swi = it)) }

        Section("Cut-offs and electrofacies")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Num("Vsh ≤", p.cutoffVsh, Modifier.weight(1f)) { vm.setParams(p.copy(cutoffVsh = it)) }
            Num("PHIE ≥", p.cutoffPorosity, Modifier.weight(1f)) { vm.setParams(p.copy(cutoffPorosity = it)) }
            Num("Sw ≤", p.cutoffSw, Modifier.weight(1f)) { vm.setParams(p.copy(cutoffSw = it)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Num("EF1 Vsh ≤", p.ef1MaxVsh, Modifier.weight(1f)) { vm.setParams(p.copy(ef1MaxVsh = it)) }
            Num("EF2 Vsh ≤", p.ef2MaxVsh, Modifier.weight(1f)) { vm.setParams(p.copy(ef2MaxVsh = it)) }
            Num("EF3 Vsh ≤", p.ef3MaxVsh, Modifier.weight(1f)) { vm.setParams(p.copy(ef3MaxVsh = it)) }
        }
        Text(
            "Same equations and defaults as the Windows software. NPHI in percent is converted to v/v automatically.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        state.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(onClick = vm::compute, enabled = !state.computing, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.computing) "Computing…" else "Compute")
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ResultsTab(state: PetroState, vm: PetroViewModel) {
    val out = state.output ?: return
    val w = state.window
    val c = out.curves
    Column(Modifier.fillMaxSize()) {
        Text("${state.wellName}   ${"%.1f".format(w.top)} – ${"%.1f".format(w.base)} m MD", Modifier.padding(8.dp), style = MaterialTheme.typography.titleSmall)
        Row(
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val s = vm.state.value.window
                    val h = size.height.toDouble().coerceAtLeast(1.0)
                    if (zoom != 1f) vm.zoom(1.0 / zoom, s.top + centroid.y / h * s.span)
                    if (pan.y != 0f) vm.scroll(-pan.y / h * s.span)
                }
            }
        ) {
            DepthTrack(w, Modifier.width(48.dp).fillMaxHeight())
            if (state.tops.isNotEmpty()) TopsTrack(state.tops, w)
            Row(Modifier.fillMaxHeight().horizontalScroll(rememberScrollState())) {
                c["GR"]?.let { LogTrack("GAMMA RAY", listOf(CurveStyle(it, state.params.grClean - 20, state.params.grShale + 20, false, parseColor("#2e8b57", Color.Green))), state.tops, w, 120.dp) }
                LogTrack("VSH", listOf(CurveStyle(c.getValue("VSH"), 0.0, 1.0, false, parseColor("#8d6e63", Color.Gray))), state.tops, w, 110.dp)
                LogTrack("POROSITY", listOf(
                    CurveStyle(c.getValue("PHIT"), 0.5, 0.0, false, Color(0xFF9E9E9E)),
                    CurveStyle(c.getValue("PHIE"), 0.5, 0.0, false, parseColor("#2c6fbb", Color.Blue)),
                ), state.tops, w, 120.dp)
                LogTrack("SW", listOf(CurveStyle(c.getValue("SW"), 1.0, 0.0, false, parseColor("#1565c0", Color.Blue))), state.tops, w, 110.dp)
                LogTrack("PERMEABILITY", listOf(CurveStyle(c.getValue("K"), 0.01, 10000.0, true, parseColor("#6a1b9a", Color.Magenta))), state.tops, w, 120.dp)
                FlagColumn("NET / PAY", out.result.depths, w) { j ->
                    when {
                        out.result.pay[j] -> Color(0xFFD32F2F)
                        out.result.net[j] -> Color(0xFFFBC02D)
                        else -> null
                    }
                }
                FlagColumn("EF", out.result.depths, w) { j ->
                    Electrofacies.entries.firstOrNull { it.code == out.result.electrofacies[j] }?.let { parseColor(it.color, Color.Gray) }
                }
            }
        }
    }
}

/** A column of coloured cells, one per sample (net/pay flags, electrofacies). */
@Composable
private fun FlagColumn(title: String, depths: DoubleArray, window: DepthWindow, color: (Int) -> Color?) {
    Column(Modifier.width(56.dp).fillMaxHeight()) {
        Text(title, Modifier.height(56.dp).padding(4.dp), style = MaterialTheme.typography.labelMedium)
        Canvas(Modifier.fillMaxSize()) {
            val h = size.height
            if (window.span <= 0) return@Canvas
            fun y(d: Double) = ((d - window.top) / window.span * h).toFloat()
            for (j in depths.indices) {
                val d = depths[j]
                if (d < window.top || d > window.base) continue
                val col = color(j) ?: continue
                val a = y(if (j > 0) (depths[j - 1] + d) / 2 else d)
                val b = y(if (j + 1 < depths.size) (depths[j + 1] + d) / 2 else d)
                drawRect(col, Offset(0f, a), Size(size.width, (b - a).coerceAtLeast(1f)))
            }
        }
    }
}

@Composable
private fun SummaryTab(state: PetroState) {
    val out = state.output ?: return
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp)) {
        Text("Net-pay summary by zone (thickness in m MD)", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            Column {
                val head = listOf("Zone", "Gross", "Net", "N/G", "Pay", "Vsh", "PHIE", "Sw pay")
                TableRow(head, bold = true)
                HorizontalDivider()
                out.summaries.forEach { s ->
                    TableRow(listOf(
                        s.zone.name, f1(s.gross), f1(s.net), pct(s.netToGross), f1(s.pay),
                        pct(s.avgVsh), pct(s.avgPhie), pct(s.avgSwPay),
                    ))
                    HorizontalDivider()
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Averages are weighted by thickness: Vsh and PHIE over net, Sw over pay.", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(12.dp))
        Text("Electrofacies", style = MaterialTheme.typography.titleSmall)
        val counts = out.result.electrofacies.groupBy { it }.mapValues { it.value.size }
        val total = out.result.electrofacies.size.coerceAtLeast(1)
        Electrofacies.entries.forEach { ef ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                Box(Modifier.size(14.dp).background(parseColor(ef.color, Color.Gray)))
                Text("  ${ef.label} ${ef.title}: ${"%.1f".format(100.0 * (counts[ef.code] ?: 0) / total)} % of samples")
            }
        }
    }
}

@Composable
private fun TableRow(cells: List<String>, bold: Boolean = false) {
    Row(Modifier.padding(vertical = 6.dp)) {
        cells.forEachIndexed { i, c ->
            Text(
                c, Modifier.width(if (i == 0) 150.dp else 64.dp),
                fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private fun f1(v: Double) = if (v.isNaN()) "–" else "%.1f".format(v)
private fun pct(v: Double) = if (v.isNaN()) "–" else "%.0f %%".format(100 * v)

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(6.dp))
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun <T> Picker(label: String, value: T, options: List<T>, text: (T) -> String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(140.dp), style = MaterialTheme.typography.bodyMedium)
        Box {
            OutlinedButton(onClick = { open = true }) { Text(text(value)) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { o -> DropdownMenuItem(text = { Text(text(o)) }, onClick = { open = false; onPick(o) }) }
            }
        }
    }
}

/** Numeric field that accepts a decimal point or comma and keeps the last valid value. */
@Composable
private fun Num(label: String, value: Double, modifier: Modifier = Modifier, onValue: (Double) -> Unit) {
    var text by remember { mutableStateOf(trim(value)) }
    var sent by remember { mutableStateOf(value) }
    // Follow outside changes (e.g. the P5/P95 button) without fighting the user's typing ("2." stays "2.").
    if (value != sent) { text = trim(value); sent = value }
    OutlinedTextField(
        value = text,
        onValueChange = { t ->
            text = t
            t.replace(',', '.').toDoubleOrNull()?.let { sent = it; onValue(it) }
        },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier,
    )
}

private fun trim(v: Double): String = if (v == v.toLong().toDouble()) v.toLong().toString() else v.toString()

