package com.reservoirgeoscience.mobile.maps

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reservoirgeoscience.mobile.compute.Intelligence
import com.reservoirgeoscience.mobile.compute.Intelligence.f
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val WARN = Color(0xFF8A2A00)

/**
 * GEOSCIENCE INTELLIGENCE, tabs 1–3 of the Windows page (lot A): data
 * readiness, reservoir properties from the plugs, indicative map.
 */
@Composable
fun IntelligenceScreen(vm: IntelligenceViewModel, modifier: Modifier = Modifier) {
    val s by vm.state.collectAsStateWithLifecycle()
    if (s.loading) {
        Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Text(s.progress, Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch {
            val r = runCatching {
                val text = vm.csv()
                withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use { it.write(text) } }
            }
            msg = r.fold({ "Summary saved (CSV)." }, { "Saving failed: ${it.message}" })
        }
    }
    Column(modifier.fillMaxSize()) {
        Text(
            "First look at the data loaded in the project. Nothing on this page writes into the project and nothing on it is validated.",
            Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall,
        )
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { save.launch("geoscience_intelligence_lotA_summary.csv") }) { Text("Export this summary (CSV)") }
            msg?.let { Text(it, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall) }
        }
        ScrollableTabRow(selectedTabIndex = s.tab.ordinal, edgePadding = 4.dp) {
            GiTab.entries.forEach { t -> Tab(selected = s.tab == t, onClick = { vm.setTab(t) }, text = { Text(t.label) }) }
        }
        when (s.tab) {
            GiTab.READY -> Ready(s.wells)
            GiTab.PROPS -> Props(s.wells)
            GiTab.MAP -> GiMap(s, vm)
        }
    }
}

private class Col(val title: String, val w: Dp, val left: Boolean = false)

@Composable
private fun Table(cols: List<Col>, rows: List<List<String>>, note: String) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(Modifier.horizontalScroll(rememberScrollState()).padding(8.dp)) {
            Row(Modifier.background(Color(0xFFE6E6E6))) {
                cols.forEach { c -> Cell(c.title, c, bold = true) }
            }
            rows.forEach { r ->
                Row {
                    r.forEachIndexed { i, v -> Cell(v, cols[i], bold = i == 0) }
                }
            }
        }
        Text(note, Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Cell(text: String, c: Col, bold: Boolean) {
    Box(Modifier.width(c.w).border(0.5.dp, Color(0xFFBBBBBB)).padding(4.dp), contentAlignment = if (c.left) Alignment.CenterStart else Alignment.CenterEnd) {
        Text(text, style = MaterialTheme.typography.bodySmall, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
private fun Ready(m: List<Intelligence.WellSum>) {
    val cols = listOf(
        Col("Well", 110.dp, true), Col("X (m)", 90.dp), Col("Y (m)", 90.dp), Col("KB", 60.dp), Col("TD MD", 60.dp), Col("Curves", 56.dp),
        Col("Logged interval (m)", 120.dp), Col("Plugs (n)", 64.dp), Col("Plug interval (m)", 110.dp), Col("Core beds", 64.dp), Col("…with facies", 74.dp),
        Col("Points to check", 300.dp, true),
    )
    val rows = m.map { w ->
        val lg = w.logged
        listOf(
            w.name,
            if (w.x != null) f(w.x, 8) else if (w.lon != null) "(lon ${f(w.lon, 7)})" else "—",
            if (w.y != null) f(w.y, 8) else if (w.lat != null) "(lat ${f(w.lat, 7)})" else "—",
            f(w.kb), f(w.tdmd), w.curves.size.toString(),
            if (lg != null) "${f(lg.first)} – ${f(lg.second)}" else "—",
            w.n.toString(),
            if (w.d0 != null) "${f(w.d0)} – ${f(w.d1)}" else "—",
            w.nb.toString(), w.nf.toString(),
            if (w.flags.isEmpty()) "none detected" else w.flags.joinToString("\n") { "• $it" },
        )
    }
    Table(cols, rows, Intelligence.READY_NOTE + "\n\nTD MD is not stored on the phone: “no TD MD” appears for every well.")
}

@Composable
private fun Props(m: List<Intelligence.WellSum>) {
    val cols = listOf(
        Col("Well", 110.dp, true), Col("Plug points", 70.dp), Col("Source", 150.dp, true), Col("PHIE mean (%)", 80.dp),
        Col("PHIE min – max (%)", 120.dp), Col("K geometric mean (mD)", 110.dp), Col("K values", 64.dp),
    )
    val rows = m.map { w ->
        listOf(w.name, w.nplug.toString(), if (w.nplug > 0) w.src else "—", f(w.phi), if (w.n > 0) "${f(w.phiMin)} – ${f(w.phiMax)}" else "—", f(w.k), w.nk.toString())
    }
    val none = m.none { it.nplug > 0 }
    Table(cols, rows, (if (none) "No well has plug data yet. Plugs come from the core analysis loaded in the Windows software (plug file or imported table), carried in the core JSON.\n\n" else "") + Intelligence.PROP_NOTE)
}

@Composable
private fun GiMap(s: GiState, vm: IntelligenceViewModel) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Picker("Property", s.prop, GiProp.entries, { it.label }, vm::setProp)
            if (!s.prop.categorical) {
                Text("IDW power ${"%.1f".format(s.power)}")
                TextButton(onClick = { vm.setPower(s.power - 0.5) }) { Text("−") }
                TextButton(onClick = { vm.setPower(s.power + 0.5) }) { Text("+") }
            }
        }
        val r = s.map ?: return@Column
        val ok = r.wells.count { it.p != null && it.value != null }
        if (s.prop.categorical) {
            val label = if (s.prop == GiProp.FAC) "Facies" else "Lithology"
            Text(
                "$label as described in the project, shown per well. NOT interpolated and NOT interpreted. A facies or a lithology is a category: it cannot be averaged between wells, so no surface is drawn. Proportions are weighted by bed thickness. The project does not record whether the description is real or comes from a test file.",
                Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = WARN,
            )
            if (ok == 0 || r.frame == null) {
                Text("No well has both coordinates and described beds with ${if (s.prop == GiProp.FAC) "a facies code" else "a lithology"}. Describe the cores (Cores, in a well) or import the core descriptions from Windows.", Modifier.padding(16.dp))
                return@Column
            }
            MapCanvas(r, false, Modifier.fillMaxWidth().height(480.dp), s.pies)
            Column(Modifier.padding(8.dp)) {
                s.keys.forEach { (k, c) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).background(Color(c)).border(1.dp, Color(0xFF111111)))
                        Spacer(Modifier.width(6.dp))
                        Text(k, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            val fac = s.prop == GiProp.FAC
            val wells = s.wells.filter { !it.ex }
            Table0(
                listOf(Col("Well", 110.dp, true), Col("Described thickness (m)", 100.dp)) + s.keys.map { Col("${it.first} (%)", 80.dp) },
                wells.map { w ->
                    val tot = if (fac) w.facT else w.lithT
                    val mm = if (fac) w.fac else w.lith
                    listOf(w.name, f(tot)) + s.keys.map { (k, _) -> if (tot > 0) f(100 * (mm[k] ?: 0.0) / tot, 3) else "—" }
                },
            )
            return@Column
        }
        Text(
            "INDICATIVE ONLY — $ok well(s) with a value. This is an inverse-distance interpolation: it only draws a smooth surface between the wells, it has no geological model and gives no uncertainty. It must not be used to rank exploration areas.",
            Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = WARN,
        )
        if (r.mixed) Text("Some wells have X/Y and others only latitude/longitude: the map places them in different systems and is not reliable.", Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = WARN)
        if (ok < 1 || r.frame == null) {
            Text("No well has both coordinates and a value for this property. Plug data come from the core analysis loaded in the Windows software.", Modifier.padding(16.dp))
            return@Column
        }
        MapCanvas(r, true, Modifier.fillMaxWidth().height(480.dp))
        val l = r.loo
        Text(
            if (l != null) "Leave-one-out check (each well is hidden in turn and predicted from the others): IDW error ${f(l.rmseIdw, 3)}${if (s.prop == GiProp.K) " (log10 units)" else ""} vs ${f(l.rmseMean, 3)} when simply predicting the mean of the other wells → skill ${f(l.skill, 2)}. " +
                (if (l.skill > 0.3) "The interpolation does better than the mean, but with so few wells this is not proof of a spatial trend." else "The interpolation does not beat the simple mean: there is no usable spatial trend in these wells for this property.")
            else "Leave-one-out check needs at least 4 wells with a value.",
            Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall,
        )
        HorizontalDivider()
        r.wells.sortedBy { it.name }.forEach { w ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)) {
                Text(w.name, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                Text(if (w.p == null) "no coordinates" else w.value?.let { f(it, 3) } ?: (w.why ?: "no value"), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Table without its own vertical scroll (inside a scrolled column). */
@Composable
private fun Table0(cols: List<Col>, rows: List<List<String>>) {
    Column(Modifier.horizontalScroll(rememberScrollState()).padding(8.dp)) {
        Row(Modifier.background(Color(0xFFE6E6E6))) { cols.forEach { c -> Cell(c.title, c, bold = true) } }
        rows.forEach { r -> Row { r.forEachIndexed { i, v -> Cell(v, cols[i], bold = i == 0) } } }
    }
}
