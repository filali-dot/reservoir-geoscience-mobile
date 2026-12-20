package com.reservoirgeoscience.mobile.electrofacies

import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.reservoirgeoscience.mobile.compute.LinkFormula
import com.reservoirgeoscience.mobile.compute.QuickPetro
import com.reservoirgeoscience.mobile.compute.StratFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

private fun argb(hex: String, fb: Int = android.graphics.Color.GRAY): Int = try { android.graphics.Color.parseColor(hex) } catch (e: Exception) { fb }
private fun cc(hex: String) = Color(argb(hex))

/** Number formatting of Windows f(v, d). */
private fun f(v: Double, d: Int): String = if (!v.isFinite()) "–" else "%.${d}f".format(java.util.Locale.US, v)

private fun lkTicks(a: Double, b: Double, m: Int): List<Double> {
    if (!(b > a)) return emptyList()
    var st = 10.0.pow(floor(log10((b - a) / m)))
    val q = (b - a) / m / st
    st *= if (q < 1.5) 1.0 else if (q < 3) 2.0 else if (q < 7) 5.0 else 10.0
    val t = ArrayList<Double>()
    var v = ceil(a / st) * st
    while (v <= b + st * 1e-9) { t += Math.round(v * 1e10) / 1e10; v += st }
    return t
}

private fun lim(r: Pair<Double, Double>, a: Double?, b: Double?): Pair<Double, Double> {
    val lo = a?.takeIf { it.isFinite() } ?: r.first; val hi = b?.takeIf { it.isFinite() } ?: r.second
    return if (hi > lo) lo to hi else r
}

private fun numU(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

/**
 * Linked view, as the Windows "Linked view" (EasyTrace approach): crossplots,
 * histograms and log of the same samples; a selection made in one view is
 * shown in all of them.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LinkedPanel(state: EfState, vm: ElectrofaciesViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = state.settings
    val ls = state.link
    Warn("Linked view (EasyTrace approach): drag a rectangle on a crossplot, a range on a histogram or an interval on the log; the same samples are highlighted everywhere. Give them a colour with the palette: the colours stay on the samples in every view. Nothing is written into the wells. On the phone: press and hold, then drag (a simple swipe scrolls the page); a tap on a histogram bar selects that bar.")
    val avail = Source.entries.filter { state.result(it) != null }
    if (avail.isEmpty()) { Warn("No result to display. Create classes in the Density & modes or Clustering tab (or train a supervised model) first."); return }
    val src = if (s.source in avail) s.source else avail.first()
    if (src != s.source) LaunchedEffect(src) { vm.setSource(src) }
    val r = state.result(src)
    LaunchedEffect(r, state.link.extra, state.link.formulas, state.link.petro) { vm.ensureLink() }
    val d = state.linkData
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Picker("Result", src, avail, { it.label + " · " + state.result(it)!!.method }) { vm.setSource(it) }
    }
    if (d == null || d.r !== r || state.filter == null) { Hint("Preparing the samples…"); return }
    val flt = state.filter.flt
    val sel = state.selection?.takeIf { it.size == d.n } ?: BooleanArray(d.n)
    val mine = state.mine?.takeIf { it.size == d.n } ?: IntArray(d.n)
    val plates = remember { Chartbook.load(ctx) }
    var formulaEdit by remember { mutableStateOf<Int?>(null) }
    var saveFormula by remember { mutableStateOf<String?>(null) }
    var colorPick by remember { mutableStateOf<Pair<String, (String) -> Unit>?>(null) }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch {
            val res = runCatching {
                val text = vm.selectionCsv()
                withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use { it.write(text) } }
            }
            vm.say(res.fold({ "Selected samples saved (CSV)." }, { "Saving failed: ${it.message}" }))
        }
    }
    fun pickColor(cur: String, set: (String) -> Unit) { colorPick = cur to set }

    // ---------------------------------------------------------------- controls
    Box(Modifier.fillMaxWidth().border(1.dp, Color(0xFFCCCCCC)).padding(6.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Picker("Well (log)", state.wellName, listOf(state.wellName), { it }) {}
                Picker("Histogram", d.idx(ls.hv, 0), d.vn.indices.toList(), { d.vn[it] }) { j -> vm.updateLink { it.copy(hv = d.vn[j]) } }
                NumField("Bins", ls.bins.toString(), 70) { t -> t.toIntOrNull()?.let { b -> vm.updateLink { it.copy(bins = b.coerceIn(5, 100)) } } }
            }
            // extra logs
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Extra logs:", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                if (d.canAdd.isNotEmpty()) Picker("add a log from the well…", "", listOf("") + d.canAdd, { it }) { nm -> if (nm.isNotEmpty()) vm.updateLink { it.copy(extra = it.extra + nm) } }
                ls.extra.forEach { nm -> Chip("$nm ×") { vm.updateLink { it.copy(extra = it.extra - nm) } } }
            }
            Hint("Logs added here are read from the well at the sample depths and can be used in the crossplots, histogram and log.")
            // formulas
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Formulas:", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { formulaEdit = -1 }) { Text("New formula…") }
                ls.formulas.forEachIndexed { i, fo ->
                    val st = d.fst[fo.name]; val bad = fo.name !in d.vn
                    Row(Modifier.border(1.dp, if (bad) Color(0xFFB00020) else Color(0xFF999999)).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            fo.name + " = " + (if (fo.expr.length > 38) fo.expr.take(36) + "…" else fo.expr) + (st?.let { " [${it.n} values]" } ?: "") + if (bad) " (cannot be computed)" else "",
                            style = MaterialTheme.typography.bodySmall, color = if (bad) Color(0xFFB00020) else Color.Unspecified,
                        )
                        TextButton(onClick = { formulaEdit = i }) { Text("✎") }
                        TextButton(onClick = { saveFormula = fo.name }) { Text("💾 Save") }
                        TextButton(onClick = { vm.updateLink { l -> l.copy(formulas = l.formulas.filterIndexed { q, _ -> q != i }) } }) { Text("×") }
                    }
                }
            }
            Hint("Computed with IF / AND / OR on the logs; the result is a variable like the others (crossplots, histogram, log, CSV).")
            HorizontalDivider()
            // crossplots
            Text("Crossplots", fontWeight = FontWeight.Bold)
            Hint("Axis limits are optional; the library draws digitised chartbook plates when the two logs match a plate.")
            ls.xp.forEachIndexed { qi, xp -> XpRow(d, ls, xp, qi, plates, vm) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(enabled = ls.xp.size < 8, onClick = {
                    vm.updateLink { l ->
                        val nid = "ABCDEFGH".map { it.toString() }.first { c -> l.xp.none { it.id == c } }
                        val x = (l.xp.size * 2) % d.vn.size; val y = (x + 1) % d.vn.size
                        l.copy(xp = l.xp + Xp(nid, d.vn[x], d.vn[y]))
                    }
                }) { Text("Add a crossplot") }
                Text("Library display:", style = MaterialTheme.typography.bodySmall)
                Check("porosity ticks", ls.tk) { v -> vm.updateLink { it.copy(tk = v) } }
                Check("labels", ls.lab) { v -> vm.updateLink { it.copy(lab = v) } }
                Check("dashed field-observation curves", ls.fo) { v -> vm.updateLink { it.copy(fo = v) } }
            }
            HorizontalDivider()
            // log tracks
            FlowRow {
                Text("Log tracks  ", fontWeight = FontWeight.Bold)
                Check("scale grid, values and unit", ls.grid) { v -> vm.updateLink { it.copy(grid = v) } }
            }
            Hint("Up to 3 curves in one track, e.g. neutron + density, or several resistivities; scales are set below the log.")
            for (tt in 0..3) TrackRow(d, ls, tt, vm, ::pickColor)
            HorizontalDivider()
            // colours and palette
            val modes = listOf("class", "mine", "none") + ls.formulas.filter { it.name in d.vn }.map { "f:" + it.name }
            Picker("Colours", ls.mode, modes, { when (it) { "class" -> "by class"; "mine" -> "my colours"; "none" -> "neutral"; else -> "by formula: " + it.substring(2) } }) { m -> vm.updateLink { it.copy(mode = m) } }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Palette:", style = MaterialTheme.typography.bodySmall)
                ls.palette.forEachIndexed { i, c ->
                    Box(Modifier.size(30.dp).background(cc(c)).border(if (ls.cur == i + 1) 3.dp else 1.dp, if (ls.cur == i + 1) Color.Black else Color(0xFF666666)).clickable { vm.updateLink { it.copy(cur = i + 1) } })
                }
                TextButton(onClick = { pickColor(ls.brush(ls.cur)) { c -> vm.updateLink { l -> l.copy(palette = l.palette.mapIndexed { q, o -> if (q == l.cur - 1) c else o }) } } }) { Text("Change colour ${ls.cur}") }
                TextButton(onClick = { vm.updateLink { it.copy(palette = LKP0) } }) { Text("Reset palette") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = { vm.paint() }) { Text("Colour the selection") }
                OutlinedButton(onClick = { vm.clearSelection() }) { Text("Clear the selection") }
                OutlinedButton(onClick = { vm.clearMine() }) { Text("Clear my colours") }
                OutlinedButton(onClick = { if (sel.any { it }) csv.launch("selected_samples.csv") else vm.say("No sample selected.") }) { Text("Download the selected samples (CSV)") }
                FilterChip(ls.addMode, { vm.updateLink { it.copy(addMode = !it.addMode) } }, { Text("Add to the selection (Shift)") })
            }
        }
    }
    StratBox(d, ls, state.filter, vm)
    PetroBox(d, ls, vm)
    // legend, class colours and summary
    Box(Modifier.fillMaxWidth().border(1.dp, Color(0xFFCCCCCC)).padding(6.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Legend(d, ls, state.filter, vm)
            var open by remember { mutableStateOf(false) }
            Text((if (open) "▾ " else "▸ ") + "Class colours", Modifier.clickable { open = !open }, fontWeight = FontWeight.Bold)
            if (open) {
                Hint("Palette: choose the colour and name of each predicted class; used in the crossplots, histograms, log and legend (Linked view only; the result is not modified).")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (q in 0 until d.k) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(26.dp).background(cc(ls.pc(q))).border(1.dp, Color.Black).clickable {
                                pickColor(ls.pc(q)) { c -> vm.updateLink { l -> val a = (l.classColors + List(maxOf(0, q + 1 - l.classColors.size)) { "" }).toMutableList(); a[q] = c; l.copy(classColors = a) } }
                            })
                            Text(" UC${q + 1} ", style = MaterialTheme.typography.bodySmall)
                            TextIn(d.className(ls, q), "name of the class", 130) { t ->
                                vm.updateLink { l ->
                                    val cur = (l.classNames[d.source.name] ?: emptyList()).let { it + List(maxOf(0, d.k - it.size)) { "" } }.toMutableList()
                                    cur[q] = t; l.copy(classNames = l.classNames + (d.source.name to cur))
                                }
                            }
                        }
                    }
                    TextButton(onClick = { vm.updateLink { it.copy(classColors = emptyList()) } }) { Text("Reset class colours") }
                }
            }
            Summary(d, ls, sel, state.filter.nVis)
        }
    }
    // ---------------------------------------------------------------- views
    val colors = remember(state.linkVersion, ls.mode, ls.cur, ls.palette, ls.classColors, mine, sel) { IntArray(d.n) { i -> argb(colOf(d, ls, sel, mine, i)) } }
    ls.xp.forEach { xp ->
        Text("Crossplot ${xp.id}", fontWeight = FontWeight.Bold)
        XpCanvas(d, ls, xp, plates, flt, sel, colors) { pick -> vm.selectWhere(pick) }
    }
    Text("Histogram", fontWeight = FontWeight.Bold)
    HistCanvas(d, ls, d.idx(ls.hv, 0), flt, sel, null) { pick -> vm.selectWhere(pick) }
    val ph = listOf(Triple(d.iVsh, "VSH", "lt"), Triple(d.iPhie, "PHIE", "gt"), Triple(d.iSw, "SW", "lt")).filter { it.first >= 0 }
    if (ph.isNotEmpty()) {
        Text("Petrophysical histograms", fontWeight = FontWeight.Bold)
        Hint("Quick-look values; the green side of the dashed line meets the cut-off; drag a range to select.")
        OutlinedButton(onClick = { vm.petroSelect() }) { Text("Select the clean · porous · hydrocarbon-saturated samples") }
        ph.forEach { (j, nm, side) ->
            val cut = when (nm) { "VSH" -> ls.petro.cv; "PHIE" -> ls.petro.cp; else -> ls.petro.cs }
            HistCanvas(d, ls, j, flt, sel, HistOpt(nm + (if (side == "lt") " ≤ " else " ≥ ") + fmtPlain(cut), cut, side)) { pick -> vm.selectWhere(pick) }
        }
        QualTable(d, ls, flt)
    } else Hint("No GR, RHOB or resistivity curve found for this well: the VSH / PHIE / SW histograms are not available.")
    LogBox(d, ls, state, flt, sel, mine, vm, ::pickColor)

    // ---------------------------------------------------------------- dialogs
    formulaEdit?.let { idx -> FormulaDialog(d, ls, idx, vm) { formulaEdit = null } }
    saveFormula?.let { nm ->
        var cn by remember(nm) { mutableStateOf("EF_" + nm.uppercase()) }
        AlertDialog(
            onDismissRequest = { saveFormula = null },
            title = { Text("Save the formula result") },
            text = {
                Column {
                    OutlinedTextField(cn, { cn = it.uppercase().filter { c -> c.isLetterOrDigit() || c == '_' } }, label = { Text("Curve name") }, singleLine = true)
                    Hint("Saved as a discrete curve of class codes (1 = UC1, 2 = UC2…), visible in the Well Log Viewer and the Core sheet. The original result is not modified. The values must be whole numbers from 1 to 40.")
                }
            },
            confirmButton = { TextButton(enabled = cn.isNotBlank(), onClick = { saveFormula = null; vm.saveFormula(nm, cn) }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { saveFormula = null }) { Text("Cancel") } },
        )
    }
    colorPick?.let { (cur, set) -> ColorDialog(cur, { colorPick = null }) { set(it); colorPick = null } }
}

private fun fmtPlain(v: Double) = if (v == Math.rint(v)) v.toLong().toString() else v.toString()

/** Colour of a sample (lkCol). */
private fun colOf(d: LinkData, ls: LinkSettings, sel: BooleanArray, mine: IntArray, i: Int): String {
    if (sel[i]) return ls.brush(ls.cur)
    if (ls.mode == "mine" && mine[i] > 0) return ls.brush(mine[i])
    if (ls.mode == "none") return "#9aa4ad"
    if (ls.mode.startsWith("f:")) {
        val jf = d.vn.indexOf(ls.mode.substring(2))
        if (jf >= 0) { val v = d.v[jf][i]; return if (v.isFinite()) ls.pc(Math.round(v).toInt() - 1) else "#c8c8c8" }
    }
    return ls.pc(d.lab[i])
}

@Composable
private fun Chip(t: String, onClick: () -> Unit) = Text(t, Modifier.border(1.dp, Color(0xFF999999)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 3.dp), style = MaterialTheme.typography.bodySmall)

@Composable
private fun Check(t: String, v: Boolean, on: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { on(!v) }) {
    Checkbox(v, on); Text(t, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun TextIn(value: String, hint: String, width: Int, onDone: (String) -> Unit) {
    var t by remember(value) { mutableStateOf(value) }
    OutlinedTextField(t, { t = it; onDone(it) }, Modifier.width(width.dp), placeholder = { Text(hint, style = MaterialTheme.typography.bodySmall) }, singleLine = true, textStyle = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Swatch(hex: String, onClick: () -> Unit) = Box(Modifier.size(26.dp).background(cc(hex)).border(1.dp, Color(0xFF555555)).clickable(onClick = onClick))

// ---------------------------------------------------------------- crossplot rows

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun XpRow(d: LinkData, ls: LinkSettings, xp: Xp, qi: Int, all: List<Plate>, vm: ElectrofaciesViewModel) {
    val jx = d.idx(xp.x, 0); val jy = d.idx(xp.y, if (qi == 0) 1 else 2)
    fun upd(f: (Xp) -> Xp) = vm.updateLink { l -> l.copy(xp = l.xp.map { if (it.id == xp.id) f(it) else it }) }
    val pl = Chartbook.plates(all, d, jx, jy, ls.units)
    HorizontalDivider(color = Color(0xFFDDDDDD))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(xp.id, fontWeight = FontWeight.Bold)
        Picker("X", jx, d.vn.indices.toList(), { d.vn[it] }) { j -> upd { it.copy(x = d.vn[j], lib = if (Chartbook.plates(all, d, j, jy, ls.units).any { p -> p.id == it.lib }) it.lib else "") } }
        Check("reverse X", xp.rx) { v -> upd { it.copy(rx = v) } }
        Picker("Y", jy, d.vn.indices.toList(), { d.vn[it] }) { j -> upd { it.copy(y = d.vn[j], lib = if (Chartbook.plates(all, d, jx, j, ls.units).any { p -> p.id == it.lib }) it.lib else "") } }
        Check("reverse Y", xp.ry) { v -> upd { it.copy(ry = v) } }
        NumField("X min", xp.x0?.let(::fmtPlain) ?: "", 84, "auto") { t -> upd { it.copy(x0 = numU(t)) } }
        NumField("X max", xp.x1?.let(::fmtPlain) ?: "", 84, "auto") { t -> upd { it.copy(x1 = numU(t)) } }
        NumField("Y min", xp.y0?.let(::fmtPlain) ?: "", 84, "auto") { t -> upd { it.copy(y0 = numU(t)) } }
        NumField("Y max", xp.y1?.let(::fmtPlain) ?: "", 84, "auto") { t -> upd { it.copy(y1 = numU(t)) } }
        OutlinedButton(onClick = { upd { it.copy(x0 = null, x1 = null, y0 = null, y1 = null) } }) { Text("Auto limits") }
        for ((ax, j) in listOf("X" to jx, "Y" to jy)) {
            val inf = Chartbook.info(d, j, ls.units)
            Picker("$ax unit", inf.ov, Chartbook.UOPT.map { it.first }, { v ->
                if (v.isEmpty()) (if (inf.u.isNotEmpty()) "auto: ${inf.u}" + (if (inf.src.isNotEmpty() && inf.ov.isEmpty()) " (${inf.src})" else "") else "auto: no unit") else Chartbook.UOPT.first { it.first == v }.second
            }) { v -> vm.updateLink { l -> l.copy(units = if (v.isEmpty()) l.units - inf.n else l.units + (inf.n to v)) } }
        }
        Picker("Library", xp.lib, listOf("") + pl.map { it.id }, { id -> if (id.isEmpty()) "none" else pl.firstOrNull { it.id == id }?.short ?: id }) { id -> upd { it.copy(lib = id) } }
        if (xp.lib.isNotEmpty()) OutlinedButton(onClick = {
            val ch = pl.firstOrNull { it.id == xp.lib } ?: return@OutlinedButton
            val o = Chartbook.orient(d, jx, jy, ch, ls.units) ?: return@OutlinedButton
            Chartbook.fit(ch, o, ls.fo)?.let { b -> upd { it.copy(x0 = b[0], x1 = b[1], y0 = b[2], y1 = b[3]) } }
        }) { Text("Fit axes to the chart") }
        if (qi >= 2) TextButton(onClick = { vm.updateLink { l -> l.copy(xp = l.xp.filter { it.id != xp.id }) } }) { Text("Remove") }
    }
    if (pl.isEmpty()) {
        val ix = Chartbook.info(d, jx, ls.units); val iy = Chartbook.info(d, jy, ls.units)
        Hint("(no library chart for these two logs — X: ${ix.n} [${ix.u.ifEmpty { "no unit" }}], Y: ${iy.n} [${iy.u.ifEmpty { "no unit" }}]; the chart is chosen from the unit/name like in the Workspace crossplot)")
    }
}

// ---------------------------------------------------------------- track rows

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrackRow(d: LinkData, ls: LinkSettings, tt: Int, vm: ElectrofaciesViewModel, pickColor: (String, (String) -> Unit) -> Unit) {
    val c1 = trackCurve(d, ls, tt)
    val opts = listOf(-1) + d.vn.indices.toList()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Track ${tt + 1}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(52.dp))
        Picker("curve 1", c1 ?: -1, opts, { if (it < 0) "none" else d.vn[it] }) { j -> vm.updateLink { l -> l.copy(cv = l.cv.mapIndexed { q, o -> if (q == tt) (if (j < 0) "-" else d.vn[j]) else o }) } }
        FillCell(d, ls, c1, tt, 0, vm, pickColor)
        for (kk in 0..1) {
            val cur = ls.cx[tt].getOrNull(kk)?.let { d.vn.indexOf(it) }?.takeIf { it >= 0 } ?: -1
            Picker("+ curve ${kk + 2}", cur, opts, { if (it < 0) "none" else d.vn[it] }) { j ->
                vm.updateLink { l ->
                    val ar = l.cx[tt].toMutableList()
                    if (j < 0) { if (kk < ar.size) ar.removeAt(kk) } else if (kk < ar.size) ar[kk] = d.vn[j] else ar += d.vn[j]
                    l.copy(cx = l.cx.mapIndexed { q, o -> if (q == tt) ar.toList() else o })
                }
            }
            FillCell(d, ls, cur.takeIf { it >= 0 }, tt, kk + 1, vm, pickColor)
        }
        Check("shade between curve 1 and 2", ls.fill[tt]) { v -> vm.updateLink { l -> l.copy(fill = l.fill.mapIndexed { q, o -> if (q == tt) v else o }) } }
        for (z in 0..1) Swatch(ls.fcol[tt][z]) {
            pickColor(ls.fcol[tt][z]) { c -> vm.updateLink { l -> l.copy(fcol = l.fcol.mapIndexed { q, o -> if (q == tt) o.mapIndexed { w, x -> if (w == z) c else x } else o }) } }
        }
    }
}

private fun trackCurve(d: LinkData, ls: LinkSettings, t: Int): Int? = when (val nm = ls.cv[t]) {
    "-" -> null
    "" -> t.takeIf { it < d.vn.size }
    else -> d.vn.indexOf(nm).takeIf { it >= 0 }
}

@Composable
private fun FillCell(d: LinkData, ls: LinkSettings, j: Int?, tt: Int, kk: Int, vm: ElectrofaciesViewModel, pickColor: (String, (String) -> Unit) -> Unit) {
    if (j == null) return
    val nm = d.vn[j]; val ov = ls.cs[nm] ?: CScale()
    val col = ov.col.ifEmpty { if (kk == 0) LCOL[tt % 4] else XCOL[kk - 1] }
    fun upd(f: (CScale) -> CScale) = vm.updateLink { l -> val o = f(l.cs[nm] ?: CScale()); l.copy(cs = if (o.empty) l.cs - nm else l.cs + (nm to o)) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Picker("fill", ov.fill, listOf("", "L", "R", "V"), { mapOf("" to "none", "L" to "from the left border", "R" to "from the right border", "V" to "to a cut-off")[it]!! }) { v ->
            upd { if (v.isEmpty()) it.copy(fill = "") else it.copy(fill = v, fcol = it.fcol.ifEmpty { col }) }
        }
        if (ov.fill.isNotEmpty()) Swatch(ov.fcol.ifEmpty { col }) { pickColor(ov.fcol.ifEmpty { col }) { c -> upd { it.copy(fcol = c) } } }
        if (ov.fill == "V") {
            NumField("cut-off", ov.fval?.let(::fmtPlain) ?: "", 80) { t -> upd { it.copy(fval = numU(t)) } }
            Swatch(ov.fcol2.ifEmpty { "#bdbdbd" }) { pickColor(ov.fcol2.ifEmpty { "#bdbdbd" }) { c -> upd { it.copy(fcol2 = c) } } }
        }
    }
}

// ---------------------------------------------------------------- stratigraphic filter

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StratBox(d: LinkData, ls: LinkSettings, filter: Filter, vm: ElectrofaciesViewModel) {
    var open by remember { mutableStateOf(false) }
    val st = ls.strat
    fun upd(f: (StratFilter.Settings) -> StratFilter.Settings) = vm.updateLink { it.copy(strat = f(it.strat)) }
    val tn = d.tops.map { it.first }.distinct()
    Box(Modifier.fillMaxWidth().border(1.dp, Color(0xFFCCCCCC)).padding(6.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text((if (open) "▾ " else "▸ ") + "Stratigraphic filter — " + StratFilter.label(st), Modifier.clickable { open = !open }, fontWeight = FontWeight.Bold)
            if (!open) return@Column
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Picker("Interval", st.t, listOf("all", "unit", "between", "manual"), { mapOf("all" to "Whole interpreted section", "unit" to "A formation / member / unit", "between" to "Between two tops", "manual" to "Manual Top / Base (m)")[it]!! }) { v -> upd { it.copy(t = v) } }
                when (st.t) {
                    "unit" -> {
                        Picker("Level", st.lv, listOf("Formation", "Member", "Unit"), { it }) { v -> upd { it.copy(lv = v) } }
                        Picker("Top", st.top, listOf("") + tn.filter { (StratFilter.RANK[StratFilter.level(st, it)] ?: 1.0) >= 1 }, { it.ifEmpty { "choose a top" } }) { v -> upd { it.copy(top = v) } }
                    }
                    "between" -> {
                        Picker("From", st.from, listOf("") + tn, { it.ifEmpty { "top" } }) { v -> upd { it.copy(from = v) } }
                        Picker("to", st.to, listOf("") + tn, { it.ifEmpty { "top" } }) { v -> upd { it.copy(to = v) } }
                    }
                    "manual" -> {
                        NumField("Top (m)", st.a, 100) { t -> upd { it.copy(a = t) } }
                        NumField("Base (m)", st.b, 100) { t -> upd { it.copy(b = t) } }
                    }
                }
            }
            if (tn.isNotEmpty()) {
                Hint("Level of each top (used by “formation / member / unit”: the interval runs from the chosen top to the next top of the same or a higher level; a top with no level counts as a Formation). Choose “Unconformity” or “Other limit” for a surface that is not a rock unit (for example a discordance): it ends the interval above it but is never shown as a formation, member or unit itself.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    tn.forEach { q ->
                        Picker(q, StratFilter.level(st, q), StratFilter.LEVELS.map { it.first }, { v -> StratFilter.LEVELS.first { it.first == v }.second }) { v -> upd { it.copy(levels = it.levels + (q to v)) } }
                    }
                }
            } else Hint("No stratigraphic top found in this well (add them in the Well Log Viewer or import them with the wells).")
            filter.msg?.let { Text(it, color = Color(0xFFA05A00), style = MaterialTheme.typography.bodySmall) }
            Hint("An interval that crosses a limit counts only for the part inside the chosen interval.")
        }
    }
}

// ---------------------------------------------------------------- quick-look petrophysics

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PetroBox(d: LinkData, ls: LinkSettings, vm: ElectrofaciesViewModel) {
    var open by remember { mutableStateOf(false) }
    val p = ls.petro
    fun upd(f: (QuickPetro.Params) -> QuickPetro.Params) = vm.updateLink { it.copy(petro = f(it.petro)) }
    val (g, rb, rt) = d.pFound
    val info = "— " + listOf(
        if (g) "VSH from GR" else "no GR curve: VSH not available",
        if (rb) "PHIE from RHOB" else "no RHOB: PHIE not available",
        if (rt) "SW from resistivity" else "no resistivity curve: SW not available",
    ).joinToString(" · ")
    Box(Modifier.fillMaxWidth().border(1.dp, Color(0xFFCCCCCC)).padding(6.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text((if (open) "▾ " else "▸ ") + "Quick-look petrophysics (VSH · PHIE · SW histograms)", Modifier.clickable { open = !open }, fontWeight = FontWeight.Bold)
            Hint("$info  (${d.pinfo})")
            if (!open) return@Column
            Hint("Values computed here from the logs of the well, for display only (they are not the results of the Petrophysics module and are not validated). The cut-offs below define the clean, porous and hydrocarbon-saturated samples.")
            @Composable
            fun nf(lbl: String, v: Double, w: Int = 92, set: (QuickPetro.Params, Double) -> QuickPetro.Params) = NumField(lbl, fmtPlain(v), w) { t -> numU(t)?.let { x -> upd { set(it, x) } } }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                nf("GR clean", p.grmin) { a, x -> a.copy(grmin = x) }
                nf("GR shale", p.grmax) { a, x -> a.copy(grmax = x) }
                Picker("VSH method", p.vm, listOf("lin", "lar", "lat"), { mapOf("lin" to "Linear", "lar" to "Larionov (older rocks)", "lat" to "Larionov (Tertiary)")[it]!! }) { v -> upd { it.copy(vm = v) } }
                nf("Matrix density", p.rma, 110) { a, x -> a.copy(rma = x) }
                nf("Fluid density", p.rfl, 110) { a, x -> a.copy(rfl = x) }
                nf("Shale porosity (v/v)", p.phish, 150) { a, x -> a.copy(phish = x) }
                nf("Archie a", p.a, 80) { a, x -> a.copy(a = x) }
                nf("m", p.m, 64) { a, x -> a.copy(m = x) }
                nf("n", p.n, 64) { a, x -> a.copy(n = x) }
                nf("Rw (Ω·m)", p.rw, 92) { a, x -> a.copy(rw = x) }
            }
            Hint("Curves are found automatically (GR, RHOB, resistivity); type a curve name to force it:")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextIn(p.gr, "GR", 100) { t -> upd { it.copy(gr = t.trim()) } }
                TextIn(p.rhob, "RHOB", 100) { t -> upd { it.copy(rhob = t.trim()) } }
                TextIn(p.rt, "RT", 100) { t -> upd { it.copy(rt = t.trim()) } }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Cut-offs:", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                nf("clean: VSH ≤", p.cv, 110) { a, x -> a.copy(cv = x) }
                nf("porous: PHIE ≥", p.cp, 120) { a, x -> a.copy(cp = x) }
                nf("hydrocarbon: SW ≤", p.cs, 140) { a, x -> a.copy(cs = x) }
            }
        }
    }
}

// ---------------------------------------------------------------- legend and summary

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(d: LinkData, ls: LinkSettings, filter: Filter, vm: ElectrofaciesViewModel) {
    val fm = ls.mode.takeIf { it.startsWith("f:") }?.substring(2)
    val jf = fm?.let { d.vn.indexOf(it) } ?: -1
    if (jf >= 0) {
        val fk: String = fm!!
        val cnt = HashMap<String, Int>()
        for (i in 0 until d.n) { if (!filter.fpre[i]) continue; val v = d.v[jf][i]; val k = if (v.isFinite()) Math.round(v).toString() else "—"; cnt[k] = (cnt[k] ?: 0) + 1 }
        val keys = cnt.keys.sortedWith(compareBy<String> { it == "—" }.thenBy { it.toLongOrNull() ?: 0L }).take(40)
        val hidden = ls.hideF[fk].orEmpty()
        Hint("Colours by formula $fm — tap a value to select its samples (“Add to the selection” on: add):")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            keys.forEach { k ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(k !in hidden, { on -> vm.updateLink { l -> val h = l.hideF[fk].orEmpty(); l.copy(hideF = l.hideF + (fk to if (on) h - k else h + k)) } })
                    val code = k.toIntOrNull()
                    Row(Modifier.border(1.dp, Color(0xFF999999)).clickable {
                        vm.selectWhere { i -> val v = d.v[jf][i]; (if (v.isFinite()) Math.round(v).toString() else "—") == k }
                    }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).background(cc(if (k == "—") "#c8c8c8" else ls.pc((code ?: 1) - 1))).border(1.dp, Color(0xFF333333)))
                        Text(" " + (if (k == "—") "no value" else if (code != null && code in 1..d.k) "UC$k" else "value $k") + " (${cnt[k]})", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { vm.updateLink { l -> l.copy(hideF = l.hideF + (fk to keys.filter { it != k })) } }) { Text("only") }
                }
            }
            TextButton(onClick = { vm.updateLink { l -> l.copy(hideF = l.hideF - fk) } }) { Text("Show all") }
        }
        return
    }
    Hint("Tap a class to select all its samples (“Add to the selection” on: add):")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (q in 0 until d.k) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(q !in ls.hide, { on -> vm.updateLink { l -> l.copy(hide = if (on) l.hide - q else (l.hide + q).distinct()) } })
                Row(Modifier.border(1.dp, Color(0xFF999999)).clickable { vm.selectWhere { i -> d.lab[i] == q } }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).background(cc(ls.pc(q))).border(1.dp, Color(0xFF333333)))
                    Text(" " + d.classLabel(ls, q) + " (${d.r.classes[q].n})", style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { vm.updateLink { l -> l.copy(hide = (0 until d.k).filter { it != q }) } }) { Text("only") }
            }
        }
        TextButton(onClick = { vm.updateLink { it.copy(hide = emptyList()) } }) { Text("Show all") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Summary(d: LinkData, ls: LinkSettings, sel: BooleanArray, nVis: Int) {
    val cnt = IntArray(d.k); var ns = 0
    for (i in 0 until d.n) if (sel[i]) { cnt[d.lab[i]]++; ns++ }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("$ns sample(s) selected (${f(ns * 100.0 / max(1, nVis), 2)} % of $nVis visible" + (if (nVis < d.n) " / ${d.n} in total" else "") + ")" + if (ns > 0) " —" else "", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
        if (ns > 0) for (q in 0 until d.k) if (cnt[q] > 0) Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(cc(ls.pc(q))).border(1.dp, Color(0xFF333333)))
            Text(" UC${q + 1}: ${cnt[q]} (${f(cnt[q] * 100.0 / ns, 0)} %)", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Per-class quick-look table (lkQual). */
@Composable
private fun QualTable(d: LinkData, ls: LinkSettings, flt: BooleanArray) {
    val p = ls.petro
    val n = IntArray(d.k); val cl = IntArray(d.k); val po = IntArray(d.k); val hc = IntArray(d.k); val all = IntArray(d.k)
    for (i in 0 until d.n) {
        if (!flt[i]) continue
        val q = d.lab[i]; n[q]++
        var ok = true; var any = false
        if (d.iVsh >= 0 && d.v[d.iVsh][i].isFinite()) { if (d.v[d.iVsh][i] <= p.cv) cl[q]++ else ok = false; any = true }
        if (d.iPhie >= 0 && d.v[d.iPhie][i].isFinite()) { if (d.v[d.iPhie][i] >= p.cp) po[q]++ else ok = false; any = true }
        if (d.iSw >= 0 && d.v[d.iSw][i].isFinite()) { if (d.v[d.iSw][i] <= p.cs) hc[q]++ else ok = false; any = true }
        if (any && ok) all[q]++
    }
    fun pc(a: Int, nn: Int) = if (nn > 0) f(a * 100.0 / nn, 0) + " %" else "—"
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        Row {
            Cell("Class", 130); Cell("Samples (visible)", 90)
            if (d.iVsh >= 0) Cell("Clean (VSH ≤ ${fmtPlain(p.cv)})", 100)
            if (d.iPhie >= 0) Cell("Porous (PHIE ≥ ${fmtPlain(p.cp)})", 100)
            if (d.iSw >= 0) Cell("Hydrocarbon (SW ≤ ${fmtPlain(p.cs)})", 110)
            Cell("All criteria available", 100)
        }
        for (q in 0 until d.k) Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.width(130.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(cc(ls.pc(q))).border(1.dp, Color(0xFF333333)))
                Text(" " + d.classLabel(ls, q), style = MaterialTheme.typography.bodySmall)
            }
            Cell("${n[q]}", 90)
            if (d.iVsh >= 0) Cell(pc(cl[q], n[q]), 100)
            if (d.iPhie >= 0) Cell(pc(po[q], n[q]), 100)
            if (d.iSw >= 0) Cell(pc(hc[q], n[q]), 110)
            Text(pc(all[q], n[q]), Modifier.width(100.dp).padding(2.dp), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
        }
    }
}

// ---------------------------------------------------------------- drawing helpers

private class Pens(s: Float) {
    val txt = Paint().apply { isAntiAlias = true; color = android.graphics.Color.rgb(0x11, 0x11, 0x11) }
    val line = Paint().apply { isAntiAlias = true; style = Paint.Style.STROKE; strokeWidth = 1f }
    val fill = Paint().apply { isAntiAlias = true; style = Paint.Style.FILL }
    fun text(c: android.graphics.Canvas, t: String, x: Float, y: Float, size: Float, color: Int = android.graphics.Color.rgb(0x11, 0x11, 0x11), align: Paint.Align = Paint.Align.LEFT, bold: Boolean = false, halo: Float = 0f) {
        txt.textSize = size; txt.textAlign = align; txt.isFakeBoldText = bold
        if (halo > 0) { txt.style = Paint.Style.STROKE; txt.strokeWidth = halo; txt.color = android.graphics.Color.WHITE; c.drawText(t, x, y, txt); txt.style = Paint.Style.FILL }
        txt.color = color; c.drawText(t, x, y, txt)
    }
    fun stroke(c: Int, w: Float, dash: FloatArray? = null): Paint { line.color = c; line.strokeWidth = w; line.pathEffect = dash?.let { DashPathEffect(it, 0f) }; return line }
    fun paint(c: Int, alpha: Float = 1f): Paint { fill.color = c; fill.alpha = (alpha * 255).toInt().coerceIn(0, 255); return fill }
}

private val SELR = android.graphics.Color.argb(38, 230, 25, 75)
private val SELS = android.graphics.Color.rgb(0xe6, 0x19, 0x4b)

/** Rectangle drag in design units; [onEnd] gets the start and end points and whether it moved. */
private fun Modifier.dragSel(key: Any, scaleOf: () -> Float, onMove: (Offset?, Offset?) -> Unit, onEnd: (Offset, Offset) -> Unit): Modifier = pointerInput(key) {
    var a = Offset.Zero; var b = Offset.Zero
    detectDragGesturesAfterLongPress(
        onDragStart = { val s = scaleOf(); a = it / s; b = a; onMove(a, b) },
        onDrag = { ch, _ -> b = ch.position / scaleOf(); onMove(a, b) },
        onDragEnd = { onMove(null, null); onEnd(a, b) },
        onDragCancel = { onMove(null, null) },
    )
}

// ---------------------------------------------------------------- crossplot (lkXY)

@Composable
private fun XpCanvas(d: LinkData, ls: LinkSettings, xp: Xp, all: List<Plate>, flt: BooleanArray, sel: BooleanArray, colors: IntArray, onSelect: ((Int) -> Boolean) -> Unit) {
    val qi = ls.xp.indexOf(xp)
    val jx = d.idx(xp.x, 0); val jy = d.idx(xp.y, if (qi == 0) 1 else 2)
    val W = 430f; val H = 330f; val L = 46f; val T = 10f; val pw = W - L - 12; val ph = H - T - 38
    val rx = lim(d.range(jx), xp.x0, xp.x1); val ry = lim(d.range(jy), xp.y0, xp.y1)
    val plate = if (xp.lib.isEmpty()) null else Chartbook.plates(all, d, jx, jy, ls.units).firstOrNull { it.id == xp.lib }
    val orient = plate?.let { Chartbook.orient(d, jx, jy, it, ls.units) }
    var sc by remember { mutableStateOf(1f) }
    var drag by remember { mutableStateOf<Pair<Offset, Offset>?>(null) }
    fun X(v: Double): Float { var f0 = (v - rx.first) / (rx.second - rx.first); if (xp.rx) f0 = 1 - f0; return (L + f0 * pw).toFloat() }
    fun Y(v: Double): Float { var f0 = (v - ry.first) / (ry.second - ry.first); if (xp.ry) f0 = 1 - f0; return (T + ph - f0 * ph).toFloat() }
    fun valOf(o: Offset): Pair<Double, Double> {
        var fx = ((o.x - L) / pw).toDouble(); var fy = ((T + ph - o.y) / ph).toDouble()
        if (xp.rx) fx = 1 - fx; if (xp.ry) fy = 1 - fy
        return rx.first + fx * (rx.second - rx.first) to ry.first + fy * (ry.second - ry.first)
    }
    Canvas(
        Modifier.fillMaxWidth().aspectRatio(W / H).background(Color.White).dragSel(listOf(jx, jy, rx, ry, xp.rx, xp.ry), { sc }, { a, b -> drag = if (a != null && b != null) a to b else null }) { a, b ->
            if (abs(b.x - a.x) + abs(b.y - a.y) <= 3) return@dragSel
            val (x0, y0) = valOf(a); val (x1, y1) = valOf(b)
            val xa = min(x0, x1); val xb = max(x0, x1); val ya = min(y0, y1); val yb = max(y0, y1)
            val A = d.v[jx]; val B = d.v[jy]
            onSelect { i -> A[i] >= xa && A[i] <= xb && B[i] >= ya && B[i] <= yb }
        },
    ) {
        sc = size.width / W
        val c = drawContext.canvas.nativeCanvas
        val P = Pens(sc)
        c.save(); c.scale(sc, sc)
        c.drawRect(L, T, L + pw, T + ph, P.paint(android.graphics.Color.WHITE))
        for (v in lkTicks(rx.first, rx.second, 5)) { c.drawLine(X(v), T, X(v), T + ph, P.stroke(0xFFEEEEEE.toInt(), 1f)); P.text(c, f(v, 2), X(v), T + ph + 12, 9f, align = Paint.Align.CENTER) }
        for (v in lkTicks(ry.first, ry.second, 5)) { c.drawLine(L, Y(v), L + pw, Y(v), P.stroke(0xFFEEEEEE.toInt(), 1f)); P.text(c, f(v, 2), L - 3, Y(v) + 3, 9f, align = Paint.Align.RIGHT) }
        val A = d.v[jx]; val B = d.v[jy]
        for (ps in 0..1) for (i in d.vis) {
            if (!flt[i] || (if (sel[i]) 1 else 0) != ps) continue
            val xv = A[i]; val yv = B[i]
            if (!(xv >= rx.first && xv <= rx.second && yv >= ry.first && yv <= ry.second)) continue
            c.drawCircle(X(xv), Y(yv), if (ps == 1) 2.6f else 1.9f, P.paint(colors[i], if (ps == 1) 0.95f else 0.6f))
        }
        if (plate != null && orient != null) drawPlate(c, P, plate, orient, ls, ::X, ::Y, L, T, pw, ph)
        c.drawRect(L, T, L + pw, T + ph, P.stroke(0xFF1A1A1A.toInt(), 1f))
        P.text(c, d.vn[jx] + if (xp.rx) " (reversed)" else "", L + pw / 2, H - 4, 11f, align = Paint.Align.CENTER)
        c.save(); c.rotate(-90f, 11f, T + ph / 2); P.text(c, d.vn[jy] + if (xp.ry) " (reversed)" else "", 11f, T + ph / 2, 11f, align = Paint.Align.CENTER); c.restore()
        drag?.let { (a, b) ->
            val r = RectF(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
            c.drawRect(r, P.paint(SELR)); c.drawRect(r, P.stroke(SELS, 1f, floatArrayOf(4f, 3f)))
        }
        c.restore()
    }
}

/** Library overlay (lkLibSvg). */
private fun drawPlate(c: android.graphics.Canvas, P: Pens, ch: Plate, o: Chartbook.Orient, ls: LinkSettings, X: (Double) -> Float, Y: (Double) -> Float, L: Float, T: Float, pw: Float, ph: Float) {
    val m = Chartbook.mapper(o)
    fun fx(cx: Double, cy: Double): Pair<Float, Float> { val (a, b) = m(cx, cy); return X(a) to Y(b) }
    c.save(); c.clipRect(L, T, L + pw, T + ph)
    for (cv in ch.curves) {
        if (cv.d && !ls.fo) continue
        val col = argb(cv.c, android.graphics.Color.DKGRAY)
        if (cv.pts.size > 1) {
            val path = Path()
            cv.pts.forEachIndexed { i, p -> val (x, y) = fx(p[0], p[1]); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
            c.drawPath(path, P.stroke(col, if (cv.d) 1.6f else 2f, if (cv.d) floatArrayOf(6f, 4f) else null))
        }
        if (ls.tk) for (t in cv.tk) {
            val (x, y) = fx(t[1], t[2])
            c.drawCircle(x, y, 2.6f, P.paint(android.graphics.Color.WHITE)); c.drawCircle(x, y, 2.6f, P.stroke(col, 1.2f))
            if (ls.lab && t[0] % 10 == 0.0) P.text(c, fmtPlain(t[0]), x + 5, y - 4, 9f, col, halo = 2f)
        }
        if (ls.lab && cv.n.isNotEmpty() && cv.pts.isNotEmpty()) { val e = cv.pts.last(); val (x, y) = fx(e[0], e[1]); P.text(c, cv.n, x - 4, y - 6, 10f, col, Paint.Align.RIGHT, bold = true, halo = 2.5f) }
    }
    ch.boxes?.forEach { b ->
        val (ax, ay) = fx(b.x0, b.y0); val (ex, ey) = fx(b.x1, b.y1)
        val x = min(ax, ex); val y = min(ay, ey); val w = max(abs(ex - ax), 1.5f); val h = max(abs(ey - ay), 1.5f)
        c.drawRect(x, y, x + w, y + h, P.paint(if (b.g) android.graphics.Color.argb(71, 140, 140, 140) else android.graphics.Color.argb(56, 31, 95, 168)))
        c.drawRect(x, y, x + w, y + h, P.stroke(0xFF1F5FA8.toInt(), 1.2f))
        if (ls.lab) P.text(c, b.n, x + 2, y - 3, 9.5f, 0xFF12304F.toInt(), halo = 2.5f)
    }
    for (p in ch.pts) {
        val (x, y) = fx(p.x, p.y); val r = if (ch.boxes != null) 3f else 4f
        c.drawCircle(x, y, r, P.paint(if (p.f) 0xFF1F5FA8.toInt() else android.graphics.Color.WHITE)); c.drawCircle(x, y, r, P.stroke(0xFF1F5FA8.toInt(), 1.6f))
        if (ls.lab && p.n.isNotEmpty()) P.text(c, p.n, x + 7, y + 4, 9.5f, 0xFF12304F.toInt(), halo = 2.5f)
    }
    c.restore()
    P.text(c, "Library: ${ch.short} · digitised, unvalidated · plate rights declared by the user", L + 6, T + ph - 6, 8.5f, 0xFF7A4A00.toInt())
}

// ---------------------------------------------------------------- histograms (lkHist / lkHistCodes)

private class HistOpt(val title: String, val cut: Double, val side: String)

@Composable
private fun HistCanvas(d: LinkData, ls: LinkSettings, jv: Int, flt: BooleanArray, sel: BooleanArray, o: HistOpt?, onSelect: ((Int) -> Boolean) -> Unit) {
    val cr = if (o == null) d.codes(jv, flt) else null
    val small = o != null
    val W = if (small) 300f else 430f; val H = if (small) 250f else 330f
    val L = 46f; val T = if (o != null) 22f else 10f; val pw = W - L - 12
    val brush = argb(ls.brush(ls.cur))
    var sc by remember { mutableStateOf(1f) }
    var drag by remember { mutableStateOf<Pair<Offset, Offset>?>(null) }
    val A = d.v[jv]
    if (cr != null) {
        val hasN = (0 until d.k).any { d.className(ls, it).isNotEmpty() }
        val ph = H - T - if (hasN) 84 else 38
        val lo = cr.first; val hi = cr.second; val nb = hi - lo + 1
        val r0 = lo - 0.5; val r1 = hi + 0.5
        val cnt = IntArray(nb); val sl = IntArray(nb)
        for (i in 0 until d.n) { if (!flt[i]) continue; val v = A[i]; if (!v.isFinite()) continue; val b = Math.round(v).toInt() - lo; cnt[b]++; if (sel[i]) sl[b]++ }
        val tot = max(1, cnt.sum()); val mx = max(1, cnt.max())
        fun X(v: Double) = (L + (v - r0) / (r1 - r0) * pw).toFloat()
        fun Y(v: Double) = (T + ph - v / mx * ph).toFloat()
        val bw = pw / nb
        Canvas(
            Modifier.fillMaxWidth().aspectRatio(W / H).background(Color.White)
                .pointerInput(jv, cr) { detectTapGestures { p -> val x = p.x / sc; val code = Math.round(r0 + (x - L) / pw * (r1 - r0)); if (x >= L && x <= L + pw) onSelect { i -> A[i].isFinite() && Math.round(A[i]) == code } } }
                .dragSel(listOf(jv, cr), { sc }, { a, b -> drag = if (a != null && b != null) a to b else null }) { a, b ->
                    if (abs(b.x - a.x) <= 3) return@dragSel
                    val va = r0 + (min(a.x, b.x) - L) / pw * (r1 - r0); val vb = r0 + (max(a.x, b.x) - L) / pw * (r1 - r0)
                    onSelect { i -> A[i] >= va && A[i] <= vb }
                },
        ) {
            sc = size.width / W
            val c = drawContext.canvas.nativeCanvas; val P = Pens(sc)
            c.save(); c.scale(sc, sc)
            c.drawRect(L, T, L + pw, T + ph, P.stroke(0xFF1A1A1A.toInt(), 1f))
            for (v in lkTicks(0.0, mx.toDouble() / tot * 100, 5)) { val yy = Y(v / 100 * tot); c.drawLine(L, yy, L + pw, yy, P.stroke(0xFFE4E4E4.toInt(), 1f, floatArrayOf(1f, 2f))); P.text(c, f(v, if (v < 10) 1 else 0), L - 3, yy + 3, 9f, align = Paint.Align.RIGHT) }
            val every = max(1, ceil(nb / (pw / 26.0)).toInt())
            for (b in 0 until nb) {
                val code = lo + b; val x0 = X(code - 0.5)
                val col = if (ls.mode == "none") argb("#9aa4ad") else argb(ls.pc(code - 1))
                if (cnt[b] > 0) { c.drawRect(x0, Y(cnt[b].toDouble()), x0 + bw, T + ph, P.paint(col)); c.drawRect(x0, Y(cnt[b].toDouble()), x0 + bw, T + ph, P.stroke(0xFF2C7A2C.toInt(), 0.8f)) }
                if (sl[b] > 0) { c.drawRect(x0 + bw * 0.25f, Y(sl[b].toDouble()), x0 + bw * 0.75f, T + ph, P.paint(brush)); c.drawRect(x0 + bw * 0.25f, Y(sl[b].toDouble()), x0 + bw * 0.75f, T + ph, P.stroke(0xFF222222.toInt(), 0.8f)) }
                if (b % every == 0) P.text(c, "$code", x0 + bw / 2, T + ph + 13, 10f, align = Paint.Align.CENTER)
                val cn = d.className(ls, code - 1)
                if (cn.isNotEmpty() && code - 1 in 0 until d.k && (cnt[b] > 0 || nb <= 12)) {
                    c.save(); c.rotate(-35f, x0 + bw / 2, T + ph + 22); P.text(c, "UC$code " + cn.take(18), x0 + bw / 2, T + ph + 22, 9f, align = Paint.Align.RIGHT); c.restore()
                }
            }
            P.text(c, d.vn[jv] + " : codes", L + pw / 2, H - 4, 11f, align = Paint.Align.CENTER, bold = true)
            c.save(); c.rotate(-90f, 11f, T + ph / 2); P.text(c, "Frequency (%)", 11f, T + ph / 2, 11f, align = Paint.Align.CENTER, bold = true); c.restore()
            drag?.let { (a, b) -> val rr = RectF(min(a.x, b.x), T, max(a.x, b.x), T + ph); c.drawRect(rr, P.paint(SELR)); c.drawRect(rr, P.stroke(SELS, 1f, floatArrayOf(4f, 3f))) }
            c.restore()
        }
        return
    }
    val ph = H - T - 38
    val (r0, r1) = d.range(jv)
    val nb = ls.bins; val k = d.k
    val bwv = (r1 - r0) / nb
    val cnt = Array(nb) { IntArray(k) }; val sl = IntArray(nb)
    var nVis = 0
    for (i in 0 until d.n) {
        if (!flt[i]) continue
        nVis++
        val v = A[i]; if (!(v >= r0 && v < r1 + 1e-12)) continue
        val b = min(nb - 1, floor((v - r0) / bwv).toInt()); cnt[b][d.lab[i]]++; if (sel[i]) sl[b]++
    }
    var mx = 1; for (b in 0 until nb) mx = max(mx, cnt[b].sum())
    val nv = max(1, nVis)
    fun X(v: Double) = (L + (v - r0) / (r1 - r0) * pw).toFloat()
    fun Y(v: Double) = (T + ph - v / mx * ph).toFloat()
    fun valAt(x: Float) = r0 + (x - L) / pw * (r1 - r0)
    Canvas(
        Modifier.fillMaxWidth().aspectRatio(W / H).background(Color.White)
            .pointerInput(jv, r0, r1, nb) {
                detectTapGestures { p -> val x = p.x / sc; if (x < L || x > L + pw) return@detectTapGestures; val bi = floor((valAt(x) - r0) / bwv); val a = r0 + bi * bwv; val b = a + bwv; onSelect { i -> A[i] >= a && A[i] <= b } }
            }
            .dragSel(listOf(jv, r0, r1), { sc }, { a, b -> drag = if (a != null && b != null) a to b else null }) { a, b ->
                if (abs(b.x - a.x) + abs(b.y - a.y) <= 3) return@dragSel
                val lo = min(valAt(a.x), valAt(b.x)); val hi = max(valAt(a.x), valAt(b.x))
                onSelect { i -> A[i] >= lo && A[i] <= hi }
            },
    ) {
        sc = size.width / W
        val c = drawContext.canvas.nativeCanvas; val P = Pens(sc)
        c.save(); c.scale(sc, sc)
        if (o != null) P.text(c, o.title, L + pw / 2, 14f, 11f, align = Paint.Align.CENTER, bold = true)
        if (o != null && o.cut.isFinite()) {
            val xc = X(o.cut).coerceIn(L, L + pw)
            if (o.side == "lt") c.drawRect(L, T, xc, T + ph, P.paint(0xFF2E7D32.toInt(), 0.10f)) else c.drawRect(xc, T, L + pw, T + ph, P.paint(0xFF2E7D32.toInt(), 0.10f))
        }
        for (v in lkTicks(0.0, mx.toDouble() / nv * 100, 4)) { val yy = Y(v / 100 * nv); c.drawLine(L, yy, L + pw, yy, P.stroke(0xFFEEEEEE.toInt(), 1f)); P.text(c, f(v, 1), L - 3, yy + 3, 9f, align = Paint.Align.RIGHT) }
        for (v in lkTicks(r0, r1, 5)) P.text(c, f(v, 2), X(v), T + ph + 12, 9f, align = Paint.Align.CENTER)
        for (b in 0 until nb) {
            var acc = 0; val x0 = X(r0 + b * bwv); val x1 = X(r0 + (b + 1) * bwv)
            for (q in 0 until k) {
                val n = cnt[b][q]; if (n == 0) continue
                val top = Y((acc + n).toDouble()); val bot = Y(acc.toDouble())
                c.drawRect(x0, top, x0 + max(1f, x1 - x0 - 0.6f), bot, P.paint(if (ls.mode == "none") argb("#9aa4ad") else argb(ls.pc(q))))
                c.drawRect(x0, top, x0 + max(1f, x1 - x0 - 0.6f), bot, P.stroke(0xFF444444.toInt(), 0.3f))
                acc += n
            }
            if (sl[b] > 0) {
                val xa = x0 + (x1 - x0) * 0.22f; val xb = xa + max(1f, (x1 - x0) * 0.56f)
                c.drawRect(xa, Y(sl[b].toDouble()), xb, T + ph, P.paint(brush)); c.drawRect(xa, Y(sl[b].toDouble()), xb, T + ph, P.stroke(0xFF222222.toInt(), 0.8f))
            }
        }
        if (o != null && o.cut.isFinite() && o.cut >= r0 && o.cut <= r1) c.drawLine(X(o.cut), T, X(o.cut), T + ph, P.stroke(0xFF1B5E20.toInt(), 1.4f, floatArrayOf(5f, 3f)))
        c.drawRect(L, T, L + pw, T + ph, P.stroke(0xFF1A1A1A.toInt(), 1f))
        P.text(c, d.vn[jv], L + pw / 2, H - 4, 11f, align = Paint.Align.CENTER)
        c.save(); c.rotate(-90f, 11f, T + ph / 2)
        P.text(c, if (small) "% of samples" else "% of the samples (stacked by class; selected = inner bar)", 11f, T + ph / 2, if (small) 9f else 11f, align = Paint.Align.CENTER)
        c.restore()
        drag?.let { (a, b) -> val rr = RectF(min(a.x, b.x), T, max(a.x, b.x), T + ph); c.drawRect(rr, P.paint(SELR)); c.drawRect(rr, P.stroke(SELS, 1f, floatArrayOf(4f, 3f))) }
        c.restore()
    }
}

// ---------------------------------------------------------------- log (lkLog)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LogBox(d: LinkData, ls: LinkSettings, state: EfState, flt: BooleanArray, sel: BooleanArray, mine: IntArray, vm: ElectrofaciesViewModel, pickColor: (String, (String) -> Unit) -> Unit) {
    val zf0 = d.depth.first(); val zf1 = d.depth.last()
    val zz = state.zoom
    var z0 = zf0; var z1 = zf1
    if (zz != null) { z0 = max(zf0, zz.first); z1 = min(zf1, zz.second); if (!(z1 > z0)) { z0 = zf0; z1 = zf1 } }
    fun zoomSet(a0: Double, b0: Double) {
        var a = a0; var b = b0
        val span = max(b - a, max(1.0, (zf1 - zf0) / 2000))
        if (span >= zf1 - zf0 - 1e-9) { vm.setZoom(null); return }
        if (a < zf0) { b += zf0 - a; a = zf0 }
        if (b > zf1) { a -= b - zf1; b = zf1 }
        a = max(zf0, a)
        vm.setZoom(a to min(zf1, a + span))
    }
    val span = z1 - z0; val mid = (z0 + z1) / 2
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Log of ${state.wellName}", fontWeight = FontWeight.Bold)
        OutlinedButton(onClick = { zoomSet(mid - span / 4, mid + span / 4) }) { Text("Zoom +") }
        OutlinedButton(onClick = { zoomSet(mid - span, mid + span) }) { Text("Zoom −") }
        OutlinedButton(onClick = { zoomSet(z0 - span * 0.4, z1 - span * 0.4) }) { Text("▲ Up") }
        OutlinedButton(onClick = { zoomSet(z0 + span * 0.4, z1 + span * 0.4) }) { Text("▼ Down") }
        OutlinedButton(onClick = { vm.setZoom(null) }) { Text("Fit") }
        NumField("Top (m)", f(z0, 2), 100) { t -> numU(t)?.let { a -> if (z1 > a) zoomSet(a, z1) } }
        NumField("Base (m)", f(z1, 2), 100) { t -> numU(t)?.let { b -> if (b > z0) zoomSet(z0, b) } }
    }
    Hint("Press and hold on the log, then drag along the depth axis = select an interval.")
    ScaleTable(d, ls, vm, pickColor)
    LogCanvas(d, ls, flt, sel, mine, z0, z1) { a, b -> vm.selectWhere { i -> d.depth[i] >= a && d.depth[i] <= b } }
}

private class TrackDef(val t: Int, val cur: List<Int>)

private fun tracks(d: LinkData, ls: LinkSettings): List<TrackDef> = (0..3).mapNotNull { t ->
    val a = trackCurve(d, ls, t) ?: return@mapNotNull null
    val ex = ls.cx[t].mapNotNull { nm -> d.vn.indexOf(nm).takeIf { it >= 0 && it != a } }
    TrackDef(t, listOf(a) + ex.take(2))
}

@Composable
private fun ScaleTable(d: LinkData, ls: LinkSettings, vm: ElectrofaciesViewModel, pickColor: (String, (String) -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val names = tracks(d, ls).flatMap { it.cur }.distinct()
    if (names.isEmpty()) return
    Text((if (open) "▾ " else "▸ ") + "Curve scales, reverse, log and colours", Modifier.clickable { open = !open }, fontWeight = FontWeight.Bold)
    if (!open) return
    Hint("Per curve; empty = automatic scale of the well.")
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Cell("", 90); Cell("Min", 90); Cell("Max", 90); Cell("reverse", 60); Cell("log", 50); Cell("colour", 50); Cell("fill", 150); Cell("fill colour", 60); Cell("other side", 60); Cell("cut-off", 90); Cell("", 70)
        }
        for (j in names) {
            val nm = d.vn[j]; val S = d.scale(j, ls.cs); val ov = ls.cs[nm] ?: CScale()
            fun upd(f: (CScale) -> CScale) = vm.updateLink { l -> val o = f(l.cs[nm] ?: CScale()); l.copy(cs = if (o.empty) l.cs - nm else l.cs + (nm to o)) }
            fun fm(v: Double) = if (abs(v) >= 100) "%.1f".format(java.util.Locale.US, v) else if (abs(v) >= 1) "%.2f".format(java.util.Locale.US, v) else "%.3g".format(java.util.Locale.US, v)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(nm, Modifier.width(90.dp), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                Box(Modifier.width(90.dp)) { NumField("", ov.lo?.let(::fmtPlain) ?: "", 86, fm(S.alo)) { t -> upd { it.copy(lo = numU(t)) } } }
                Box(Modifier.width(90.dp)) { NumField("", ov.hi?.let(::fmtPlain) ?: "", 86, fm(S.ahi)) { t -> upd { it.copy(hi = numU(t)) } } }
                Box(Modifier.width(60.dp)) { Checkbox(ov.rev, { v -> upd { it.copy(rev = v) } }) }
                Box(Modifier.width(50.dp)) { Checkbox(ov.log, { v -> upd { it.copy(log = v) } }) }
                Box(Modifier.width(50.dp)) { Swatch(ov.col.ifEmpty { "#444444" }) { pickColor(ov.col.ifEmpty { "#444444" }) { c -> upd { it.copy(col = c) } } } }
                Box(Modifier.width(150.dp)) {
                    Picker("", ov.fill, listOf("", "L", "R", "V"), { mapOf("" to "none", "L" to "to the left border", "R" to "to the right border", "V" to "to a cut-off value")[it]!! }) { v -> upd { it.copy(fill = v) } }
                }
                Box(Modifier.width(60.dp)) { Swatch(ov.fcol.ifEmpty { S.col.ifEmpty { "#1a7a3a" } }) { pickColor(ov.fcol.ifEmpty { "#1a7a3a" }) { c -> upd { it.copy(fcol = c) } } } }
                Box(Modifier.width(60.dp)) { Swatch(ov.fcol2.ifEmpty { "#bdbdbd" }) { pickColor(ov.fcol2.ifEmpty { "#bdbdbd" }) { c -> upd { it.copy(fcol2 = c) } } } }
                Box(Modifier.width(90.dp)) { NumField("", ov.fval?.let(::fmtPlain) ?: "", 86, "value") { t -> upd { it.copy(fval = numU(t)) } } }
                TextButton(onClick = { vm.updateLink { l -> l.copy(cs = l.cs - nm) } }) { Text("Auto") }
            }
        }
    }
    Hint("Classic scales: RHOB 1.95 → 2.95 and NPHI 0.45 → −0.15 (both reversed) · resistivities 0.2 → 2000 in log.")
}

@Composable
private fun LogCanvas(d: LinkData, ls: LinkSettings, flt: BooleanArray, sel: BooleanArray, mine: IntArray, z0: Double, z1: Double, onInterval: (Double, Double) -> Unit) {
    val trk = tracks(d, ls)
    val Ht = 520f; val L = 48f; val tw = 104f; val gap = 6f
    val T = 22f + 12f * max(1, trk.maxOfOrNull { it.cur.size } ?: 1)
    val W = L + trk.size * (tw + gap) + 3 * 34 + 14; val H = T + Ht + 10
    val nw = d.n
    var i0 = 0; var i1 = nw - 1
    while (i0 < nw - 1 && d.depth[i0 + 1] < z0) i0++
    while (i1 > 0 && d.depth[i1 - 1] > z1) i1--
    fun Y(z: Double) = (T + (z - z0) / (if (z1 - z0 != 0.0) z1 - z0 else 1.0) * Ht).toFloat()
    var sc by remember { mutableStateOf(1f) }
    var drag by remember { mutableStateOf<Pair<Offset, Offset>?>(null) }
    val brush = argb(ls.brush(ls.cur))
    Canvas(
        Modifier.fillMaxWidth().aspectRatio(W / H).background(Color.White).dragSel(listOf(z0, z1, W), { sc }, { a, b -> drag = if (a != null && b != null) a to b else null }) { a, b ->
            if (abs(b.y - a.y) + abs(b.x - a.x) <= 3) return@dragSel
            fun z(y: Float) = z0 + ((y - T) / Ht).coerceIn(0f, 1f) * (z1 - z0)
            onInterval(min(z(a.y), z(b.y)), max(z(a.y), z(b.y)))
        },
    ) {
        sc = size.width / W
        val c = drawContext.canvas.nativeCanvas; val P = Pens(sc)
        c.save(); c.scale(sc, sc)
        c.drawRect(L, T, W - 8, T + Ht, P.stroke(0xFF1A1A1A.toInt(), 1f))
        for (z in lkTicks(z0, z1, 10)) { c.drawLine(L - 4, Y(z), W - 8, Y(z), P.stroke(0xFFEEEEEE.toInt(), 1f)); P.text(c, f(z, if (z1 - z0 < 20) 1 else 0), L - 6, Y(z) + 3, 9f, align = Paint.Align.RIGHT) }
        val step = max(1, ceil((i1 - i0 + 1) / 1500.0).toInt())
        c.save(); c.clipRect(L, T, W - 8, T + Ht)
        val heads = ArrayList<() -> Unit>()
        trk.forEachIndexed { ti, tk ->
            val x0 = L + ti * (tw + gap)
            c.drawRect(x0, T, x0 + tw, T + Ht, P.stroke(0xFF555555.toInt(), 1f))
            if (ls.grid && tk.cur.isNotEmpty()) {
                val S0 = d.scale(tk.cur[0], ls.cs); val c0 = argb(S0.col.ifEmpty { LCOL[ti % 4] })
                val u0 = if (S0.log) log10(S0.lo) else S0.lo; val h0 = if (S0.log) log10(S0.hi) else S0.hi
                fun gx(v: Double): Float { val q = if (S0.log) (if (v > 0) log10(v) else Double.NaN) else v; if (!q.isFinite()) return Float.NaN; var fr = (q - u0) / (h0 - u0); if (S0.rev) fr = 1 - fr; return (x0 + fr * tw).toFloat() }
                val gl = ArrayList<Pair<Double, Boolean>>()
                if (S0.log) { val e0 = floor(log10(S0.lo)).toInt(); val e1 = ceil(log10(S0.hi)).toInt(); var ee = e0; while (ee <= e1 && gl.size < 80) { for (mm in 1..9) { val vv = mm * 10.0.pow(ee); if (vv > S0.lo * (1 + 1e-9) && vv < S0.hi * (1 - 1e-9)) gl += vv to (mm == 1) }; ee++ } }
                else for (gq in 1..3) gl += (S0.lo + (S0.hi - S0.lo) * gq / 4) to true
                for ((gv, major) in gl) {
                    val gxx = gx(gv); if (!gxx.isFinite()) continue
                    c.drawLine(gxx, T, gxx, T + Ht, P.stroke(if (major) 0xFFC9C9C9.toInt() else 0xFFE6E6E6.toInt(), if (major) 0.8f else 0.5f, if (major && !S0.log) floatArrayOf(2f, 2f) else null))
                    if (major) {
                        val lab = if (S0.log) (if (gv >= 1000 || gv < 0.01) "%.0e".format(java.util.Locale.US, gv).replace("e+0", "E").replace("e+", "E") else f(gv, if (gv < 1) (if (gv < 0.1) 2 else 1) else 0)) else f(gv, if (abs(gv) < 10) 2 else if (abs(gv) < 1000) 1 else 0)
                        P.text(c, lab, gxx, T + 8, 7f, 0xFF666666.toInt(), Paint.Align.CENTER)
                    }
                }
                val un = d.vk.getOrNull(tk.cur[0])?.unit.orEmpty()
                if (un.isNotEmpty()) P.text(c, un, x0 + tw / 2, T + Ht - 3, 8f, c0, Paint.Align.CENTER)
            }
            val xs = ArrayList<FloatArray>()
            tk.cur.forEachIndexed { k, j ->
                val A = d.v[j]; val S = d.scale(j, ls.cs)
                val col = argb(S.col.ifEmpty { if (k == 0) LCOL[ti % 4] else XCOL[k - 1] })
                val ul = if (S.log) log10(S.lo) else S.lo; val uh = if (S.log) log10(S.hi) else S.hi
                val cnt = (i1 - i0) / step + 1
                val arr = FloatArray(max(0, cnt)) { Float.NaN }
                var q = 0; var i = i0
                while (i <= i1) {
                    var vv = A[i]; if (S.log) vv = if (vv > 0) log10(vv) else Double.NaN
                    if (vv.isFinite()) { var fr = ((vv - ul) / (uh - ul)).coerceIn(0.0, 1.0); if (S.rev) fr = 1 - fr; arr[q] = (x0 + fr * tw).toFloat() }
                    q++; i += step
                }
                xs += arr
                // fill to a border or a cut-off
                if (S.fill.isNotEmpty()) {
                    var xb: Float? = null
                    if (S.fill == "L") xb = x0 else if (S.fill == "R") xb = x0 + tw else if (S.fval != null) {
                        val fv = if (S.log) (if (S.fval > 0) log10(S.fval) else Double.NaN) else S.fval
                        if (fv.isFinite()) { var fr0 = ((fv - ul) / (uh - ul)).coerceIn(0.0, 1.0); if (S.rev) fr0 = 1 - fr0; xb = (x0 + fr0 * tw).toFloat() }
                    }
                    if (xb != null) {
                        val path = Path(); val run = ArrayList<Pair<Float, Float>>()
                        fun flush() { if (run.size > 1) { path.moveTo(xb, run[0].second); run.forEach { path.lineTo(it.first, it.second) }; path.lineTo(xb, run.last().second); path.close() }; run.clear() }
                        q = 0; i = i0
                        while (i <= i1) { val x2 = arr[q++]; if (!x2.isFinite()) flush() else run += x2 to Y(d.depth[i]); i += step }
                        flush()
                        val c1 = argb(S.fcol.ifEmpty { S.col.ifEmpty { if (k == 0) LCOL[ti % 4] else XCOL[k - 1] } })
                        if (S.fill == "V") {
                            c.save(); c.clipRect(x0, T, xb, T + Ht); c.drawPath(path, P.paint(c1, 0.6f)); c.restore()
                            c.save(); c.clipRect(xb, T, x0 + tw, T + Ht); c.drawPath(path, P.paint(argb(S.fcol2.ifEmpty { "#bdbdbd" }), 0.6f)); c.restore()
                            c.drawLine(xb, T, xb, T + Ht, P.stroke(0xFF555555.toInt(), 0.6f, floatArrayOf(3f, 2f)))
                        } else c.drawPath(path, P.paint(c1, 0.55f))
                    }
                }
                val fm = { v: Double -> f(v, if (abs(v) < 10) 2 else if (abs(v) < 1000) 1 else 0) }
                val yb = T - 4 - 12 * k
                heads += {
                    P.text(c, fm(if (S.rev) S.hi else S.lo), x0, yb, 8f, col)
                    P.text(c, d.vn[j] + if (S.log) " (log)" else "", x0 + tw / 2, yb, if (tk.cur.size > 1) 9f else 10f, col, Paint.Align.CENTER, bold = true)
                    P.text(c, fm(if (S.rev) S.lo else S.hi), x0 + tw, yb, 8f, col, Paint.Align.RIGHT)
                }
            }
            // shade between curve 1 and 2
            if (ls.fill[tk.t] && xs.size > 1) {
                val fa = Path(); val fb = Path()
                var pu1 = Float.NaN; var pu2 = Float.NaN; var py = 0f; var prev = false
                var q = 0; var i = i0
                while (i <= i1) {
                    val u1 = xs[0][q]; val u2 = xs[1][q]; val yy = Y(d.depth[i]); q++
                    if (!u1.isFinite() || !u2.isFinite()) { prev = false; i += step; continue }
                    if (prev && (u2 - u1) * (pu2 - pu1) >= 0) {
                        val p = if (u2 + pu2 >= u1 + pu1) fa else fb
                        p.moveTo(pu1, py); p.lineTo(u1, yy); p.lineTo(u2, yy); p.lineTo(pu2, py); p.close()
                    }
                    pu1 = u1; pu2 = u2; py = yy; prev = true
                    i += step
                }
                c.drawPath(fa, P.paint(argb(ls.fcol[tk.t][0]), 0.65f)); c.drawPath(fb, P.paint(argb(ls.fcol[tk.t][1]), 0.55f))
            }
            tk.cur.forEachIndexed { k, _ ->
                val S = d.scale(tk.cur[k], ls.cs)
                val col = argb(S.col.ifEmpty { if (k == 0) LCOL[ti % 4] else XCOL[k - 1] })
                val path = Path(); var pen = false; var q = 0; var i = i0
                while (i <= i1) { val xx = xs[k][q++]; if (!xx.isFinite()) pen = false else { if (pen) path.lineTo(xx, Y(d.depth[i])) else path.moveTo(xx, Y(d.depth[i])); pen = true }; i += step }
                c.drawPath(path, P.stroke(col, 0.9f))
            }
        }
        c.restore()
        heads.forEach { it() }
        // samples outside the filter
        run {
            var r0 = -1
            for (q in i0..i1 + 1) {
                val bad = q <= i1 && !flt[q]
                if (bad && r0 < 0) r0 = q
                if (!bad && r0 >= 0) {
                    val za = Y(max(z0, d.depth[r0])); var zb = Y(min(z1, d.depth[min(q, nw - 1)]))
                    if (zb < za + 0.6f) zb = za + 0.6f
                    c.drawRect(L, za, W - 8, zb, P.paint(0xFF777777.toInt(), 0.35f)); r0 = -1
                }
            }
        }
        for ((n, z) in d.tops) {
            if (z < z0 || z > z1) continue
            c.drawLine(L, Y(z), W - 8, Y(z), P.stroke(0xFF7A3B00.toInt(), 0.8f, floatArrayOf(5f, 3f)))
            P.text(c, n, L + 2, Y(z) - 2, 8f, 0xFF7A3B00.toInt())
        }
        val sx = L + trk.size * (tw + gap) + 4
        P.text(c, "class", sx + 15, T - 16, 9f, align = Paint.Align.CENTER); P.text(c, "mine", sx + 49, T - 16, 9f, align = Paint.Align.CENTER); P.text(c, "sel.", sx + 83, T - 16, 9f, align = Paint.Align.CENTER)
        fun key(q: Int) = if (flt[q]) d.lab[q] * 100 + mine[q] * 10 + (if (sel[q]) 1 else 0) else -1
        var run = i0
        while (run <= i1) {
            var e = run; val kk = key(run)
            while (e + 1 <= i1 && key(e + 1) == kk) e++
            var za = if (run == 0) zf(d, 0) else (d.depth[run - 1] + d.depth[run]) / 2
            var zb = if (e == nw - 1) d.depth[nw - 1] else (d.depth[e] + d.depth[e + 1]) / 2
            za = max(za, z0); zb = min(zb, z1)
            val hh = max(0.6f, Y(zb) - Y(za))
            if (kk >= 0) {
                c.drawRect(sx, Y(za), sx + 30, Y(za) + hh, P.paint(argb(ls.pc(d.lab[run]))))
                if (mine[run] > 0) c.drawRect(sx + 34, Y(za), sx + 64, Y(za) + hh, P.paint(argb(ls.brush(mine[run]))))
                if (sel[run]) c.drawRect(sx + 68, Y(za), sx + 98, Y(za) + hh, P.paint(brush))
            }
            run = e + 1
        }
        for (o in listOf(0f, 34f, 68f)) c.drawRect(sx + o, T, sx + o + 30, T + Ht, P.stroke(0xFF555555.toInt(), 1f))
        drag?.let { (a, b) -> val rr = RectF(L, min(a.y, b.y), W - 8, max(a.y, b.y)); c.drawRect(rr, P.paint(SELR)); c.drawRect(rr, P.stroke(SELS, 1f, floatArrayOf(4f, 3f))) }
        c.restore()
    }
}

private fun zf(d: LinkData, i: Int) = d.depth[i]

// ---------------------------------------------------------------- formula window

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormulaDialog(d: LinkData, ls: LinkSettings, idx: Int, vm: ElectrofaciesViewModel, onClose: () -> Unit) {
    val cur = if (idx >= 0) ls.formulas[idx] else LinkFormula.Def(name = "F${ls.formulas.size + 1}")
    var name by remember { mutableStateOf(cur.name) }
    var unit by remember { mutableStateOf(cur.unit) }
    var expr by remember { mutableStateOf(cur.expr) }
    var vars by remember { mutableStateOf((cur.vars + List(16) { "" }).take(16)) }
    var mode by remember { mutableStateOf(cur.mode) }
    var top by remember { mutableStateOf(cur.top) }
    var bottom by remember { mutableStateOf(cur.bottom) }
    var keep by remember { mutableStateOf(cur.keep) }
    var help by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(vars.drop(4).any { it.isNotEmpty() }) }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    // traces available: all variables except this formula and the formulas after it
    val later = if (idx >= 0) ls.formulas.drop(idx).map { it.name }.toSet() else emptySet()
    val base = d.vn.filter { it !in later }
    fun read() = LinkFormula.Def(name.trim().replace(Regex("[^A-Za-z0-9_]"), "_"), unit.trim(), expr, vars, mode, top.trim(), bottom.trim(), keep)
    fun check(): LinkFormula.Def? {
        val o = read()
        val vals = base.map { d.v[d.vn.indexOf(it)] }
        val r = LinkFormula.run(o, d.depth, base, vals, DoubleArray(d.n) { d.lab[it] + 1.0 })
        if (r.error != null) { msg = "✖ " + r.error to true; return null }
        val s = r.stats!!
        msg = if (s.n > 0) (
            "✔ Formula valid · ${s.n} values · min ${f(s.min, 3)} · max ${f(s.max, 3)} · mean ${f(s.mean, 3)}" + (if (s.flag) " · flag: ${s.ones} samples = 1" else "") +
                (if (s.kept > 0) " · ${s.kept} samples keep their predicted class" else "") +
                if ((s.zero > 0 && Regex("CLASS|UC", RegexOption.IGNORE_CASE).containsMatchIn(o.expr)) || (s.zero > 0 && o.keep)) "\n⚠ ${s.zero} samples have the value 0: there is no class 0 (UC1 = 1). Use CLASS instead of 0 in the “else” part, or tick “Keep the predicted class…” and return NAN." else ""
            ) to false else "✔ Formula valid but it gives no value (no sample satisfies the inputs / interval)." to true
        return o
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("FORMULA") },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Input traces", fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (q in 0 until if (more) 16 else 4) {
                        Picker("V${q + 1}", vars[q], listOf("") + base, { it.ifEmpty { "<Select trace…>" } }) { v -> vars = vars.mapIndexed { i, o -> if (i == q) v else o } }
                    }
                }
                if (!more) TextButton(onClick = { more = true }) { Text("V5 … V16") }
                Text("Computing interval", fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(mode == "in", { mode = "in" }); Text("From input trace(s)", style = MaterialTheme.typography.bodySmall) }
                Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(mode == "user", { mode = "user" }); Text("User-defined", style = MaterialTheme.typography.bodySmall) }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NumField("Top (m)", top, 110) { top = it }
                    NumField("Bottom (m)", bottom, 110) { bottom = it }
                }
                Hint("Statistics functions (VMIN, VMAX, VMEAN, VSTD, VPCT) are computed on the samples of this well inside the interval.")
                Text("Parameters", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Picker("Formula", -1, listOf(-1) + LinkFormula.TEMPLATES.indices.toList(), { if (it < 0) "(choose a template)" else LinkFormula.TEMPLATES[it].first }) { t ->
                        if (t < 0) return@Picker
                        val (lbl, e, v3) = LinkFormula.TEMPLATES[t]
                        expr = e
                        vars = vars.mapIndexed { i, o -> val nm = v3.getOrNull(i).orEmpty(); if (nm.isNotEmpty() && nm in base) nm else if (i < 3) "" else o }
                        if (Regex("flag|Classes", RegexOption.IGNORE_CASE).containsMatchIn(lbl)) unit = "" else if (Regex("RHOB|Density", RegexOption.IGNORE_CASE).containsMatchIn(lbl)) unit = "v/v"
                    }
                    TextButton(onClick = { help = !help }) { Text("Help") }
                }
                OutlinedTextField(expr, { expr = it }, Modifier.fillMaxWidth().heightIn(min = 110.dp), textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace), placeholder = { Text("e.g.  IF(V1 < 0.35 AND V2 > 0.08, 1, 0)") })
                if (help) Hint(LinkFormula.HELP)
                Text("Resulting values", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(unit, { unit = it }, Modifier.width(130.dp), label = { Text("Unit") }, placeholder = { Text("Anonymous") }, singleLine = true)
                    Picker("", unit, listOf("", "v/v", "%", "g/cc", "µs/ft", "µs/m", "b/e", "API", "ohm.m", "m"), { it.ifEmpty { "—" } }) { unit = it }
                }
                Hint("The unit decides which library chart is proposed (g/cc, v/v, µs/ft, b/e…).")
                Text("Output trace", fontWeight = FontWeight.Bold)
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                Hint("A new variable for the crossplots, histogram and log; nothing is written into the well.")
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { keep = !keep }) {
                    Checkbox(keep, { keep = it }); Text("Keep the predicted class where the formula gives no value (the other classes stay in the result)", style = MaterialTheme.typography.bodySmall)
                }
                msg?.let { (t, bad) -> Text(t, Modifier.fillMaxWidth().border(1.dp, Color(0xFFCCCCCC)).padding(6.dp), color = if (bad) Color(0xFFB00020) else Color(0xFF14532D), style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { check() }) { Text("Check") }
                TextButton(onClick = {
                    val o = check() ?: return@TextButton
                    if (o.name.isEmpty()) { msg = "✖ The output trace needs a name." to true; return@TextButton }
                    val own = if (idx >= 0) ls.formulas[idx].name else null
                    val clash = d.vn.any { it.equals(o.name, true) && it != own } || ls.formulas.withIndex().any { (zi, z) -> zi != idx && z.name.equals(o.name, true) }
                    if (clash) { msg = "✖ The name \"${o.name}\" is already used by another trace." to true; return@TextButton }
                    vm.updateLink { l ->
                        val fl = if (idx >= 0) l.formulas.mapIndexed { i, x -> if (i == idx) o else x } else l.formulas + o
                        if (own != null && own != o.name) {
                            fun rn(s: String) = if (s == own) o.name else s
                            l.copy(formulas = fl, xp = l.xp.map { it.copy(x = rn(it.x), y = rn(it.y)) }, hv = rn(l.hv), cv = l.cv.map(::rn), cx = l.cx.map { a -> a.map(::rn) }, mode = if (l.mode == "f:$own") "f:${o.name}" else l.mode)
                        } else l.copy(formulas = fl)
                    }
                    onClose()
                }) { Text("✔ OK") }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("✖ Cancel") } },
    )
}

// ---------------------------------------------------------------- colour picker

private val SWATCHES = listOf(
    "#e6194b", "#f58231", "#ffe119", "#bcf60c", "#3cb44b", "#008080", "#46f0f0", "#4363d8", "#000075", "#911eb4", "#f032e6", "#fabebe",
    "#9a6324", "#808000", "#800000", "#aaffc3", "#ffd8b1", "#e6beff", "#808080", "#000000", "#ffffff", "#ffd966", "#9ec5f4", "#bdbdbd",
    "#1a7a3a", "#2f6db5", "#c2417a", "#a05a00", "#d62728", "#1f5fa8", "#444444", "#2e7d32",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorDialog(cur: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var hex by remember { mutableStateOf(cur) }
    val ok = Regex("^#[0-9a-fA-F]{6}$").matches(hex)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Colour") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SWATCHES.forEach { c -> Box(Modifier.size(34.dp).background(cc(c)).border(if (c.equals(hex, true)) 3.dp else 1.dp, Color.Black).clickable { hex = c }) }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(hex, { hex = it.trim() }, Modifier.width(140.dp), label = { Text("#RRGGBB") }, singleLine = true)
                    if (ok) Box(Modifier.size(34.dp).background(cc(hex)).border(1.dp, Color.Black))
                }
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onPick(hex.lowercase()) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
