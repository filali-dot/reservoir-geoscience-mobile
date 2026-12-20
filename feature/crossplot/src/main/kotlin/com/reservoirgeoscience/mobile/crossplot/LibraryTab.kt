package com.reservoirgeoscience.mobile.crossplot

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.reservoirgeoscience.mobile.compute.CrossplotLibrary
import com.reservoirgeoscience.mobile.compute.CrossplotLibrary.Pole
import com.reservoirgeoscience.mobile.compute.CrossplotLibrary.Settings

/**
 * Crossplot library: the E-01, D-01 and ND-01 calculated lines of the Windows
 * software. The application supplies no value; entries are saved for the project.
 */
@Composable
internal fun LibraryTab(lib: Settings, onChange: (Settings) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Calculated lines drawn on the crossplot from your own parameters. The application supplies no matrix, " +
                "fluid or pole value, and nothing here is scientifically validated. No unit conversion is applied. " +
                "Your entries are saved for all wells.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Section(
            "E-01 Density–Sonic (Wyllie, Raymer–Hunt–Gardner)",
            "Axes: DT (µs/ft) and RHOB (g/cm³). RHOB = (1−φ)·RHOma + φ·RHOf. Raymer–Hunt–Gardner: consolidated branch only, φ ≤ 0.37.",
            lib.e01On, { onChange(lib.copy(e01On = it)) }, if (lib.e01On) CrossplotLibrary.e01Error(lib) else null,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Field("DTma µs/ft", lib.dtma, Modifier.weight(1f)) { onChange(lib.copy(dtma = it)) }
                Field("DTf µs/ft", lib.dtf, Modifier.weight(1f)) { onChange(lib.copy(dtf = it)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Field("RHOma g/cm³", lib.rhoma, Modifier.weight(1f)) { onChange(lib.copy(rhoma = it)) }
                Field("RHOf g/cm³", lib.rhof, Modifier.weight(1f)) { onChange(lib.copy(rhof = it)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(lib.wyllie, { onChange(lib.copy(wyllie = !lib.wyllie)) }, { Text("E-01A Wyllie") })
                FilterChip(lib.rhg, { onChange(lib.copy(rhg = !lib.rhg)) }, { Text("E-01B Raymer–Hunt–Gardner") })
            }
        }

        Section(
            "D-01 PEF–Density porosity lines",
            "Axes: PEF (b/e) and RHOB (g/cm³). U = Pe·RHOB mixed by volume; Pe = U/RHOB. Gas, clay, barite mud not modelled.",
            lib.d01On, { onChange(lib.copy(d01On = it)) }, if (lib.d01On) CrossplotLibrary.d01Error(lib) else null,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Field("Fluid RHOf g/cm³", lib.d01RhoF, Modifier.weight(1f)) { onChange(lib.copy(d01RhoF = it)) }
                Field("Fluid Pef b/e", lib.d01PeF, Modifier.weight(1f)) { onChange(lib.copy(d01PeF = it)) }
            }
            PoleRows(lib.d01Rows, "Pema b/e", KeyboardType.Decimal) { onChange(lib.copy(d01Rows = it)) }
        }

        Section(
            "ND-01 Neutron–Density exploratory lines",
            "Axes: NPHI and RHOB (g/cm³). Linear mixing of NPHI and RHOB between your matrix and fluid poles. " +
                "Not the response of any neutron tool.",
            lib.ndOn, { onChange(lib.copy(ndOn = it)) }, if (lib.ndOn) CrossplotLibrary.ndError(lib) else null,
        ) {
            val u = if (lib.ndPercent) "%" else "v/v"
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(!lib.ndPercent, { onChange(lib.copy(ndPercent = false)) }, { Text("NPHI in v/v") })
                FilterChip(lib.ndPercent, { onChange(lib.copy(ndPercent = true)) }, { Text("NPHI in % (p.u.)") })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Field("Fluid RHOf g/cm³", lib.ndRhoF, Modifier.weight(1f)) { onChange(lib.copy(ndRhoF = it)) }
                Field("Fluid NPHIf $u", lib.ndNF, Modifier.weight(1f), KeyboardType.Text) { onChange(lib.copy(ndNF = it)) }
            }
            PoleRows(lib.ndRows, "NPHIma $u", KeyboardType.Text) { onChange(lib.copy(ndRows = it)) }
        }
    }
}

@Composable
private fun Section(
    title: String,
    help: String,
    on: Boolean,
    onToggle: (Boolean) -> Unit,
    error: String?,
    content: @Composable () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                Switch(checked = on, onCheckedChange = onToggle)
            }
            Text(
                (if (on) "Shown on the crossplot. " else "Hidden. ") + "Status: calculated, unvalidated. $help",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            content()
            if (error != null) Text(error, style = MaterialTheme.typography.bodySmall, color = Color(0xFFB3261E))
        }
    }
}

@Composable
private fun PoleRows(rows: List<Pole>, valueLabel: String, valueKeyboard: KeyboardType, onChange: (List<Pole>) -> Unit) {
    rows.forEachIndexed { i, r ->
        fun set(p: Pole) = onChange(rows.toMutableList().also { it[i] = p })
        Text("Matrix line ${i + 1}", style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Field("Label", r.label, Modifier.width(110.dp), KeyboardType.Text) { set(r.copy(label = it.take(24))) }
            Field("RHOma g/cm³", r.rho, Modifier.weight(1f)) { set(r.copy(rho = it)) }
            Field(valueLabel, r.value, Modifier.weight(1f), valueKeyboard) { set(r.copy(value = it)) }
        }
    }
}

@Composable
private fun Field(label: String, value: String, modifier: Modifier, keyboard: KeyboardType = KeyboardType.Decimal, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, modifier = modifier, singleLine = true,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        textStyle = MaterialTheme.typography.bodyMedium,
    )
}
