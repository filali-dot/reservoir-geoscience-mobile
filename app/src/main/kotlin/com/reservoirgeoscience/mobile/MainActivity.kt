package com.reservoirgeoscience.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.reservoirgeoscience.mobile.correlation.CorrelationScreen
import com.reservoirgeoscience.mobile.correlation.CorrelationViewModel
import com.reservoirgeoscience.mobile.maps.MapsScreen
import com.reservoirgeoscience.mobile.maps.MapsViewModel
import com.reservoirgeoscience.mobile.maps.IntelligenceScreen
import com.reservoirgeoscience.mobile.maps.IntelligenceViewModel
import com.reservoirgeoscience.mobile.corefacies.CoreScreen
import com.reservoirgeoscience.mobile.corefacies.CoreViewModel
import com.reservoirgeoscience.mobile.crossplot.CrossplotScreen
import com.reservoirgeoscience.mobile.electrofacies.ElectrofaciesScreen
import com.reservoirgeoscience.mobile.electrofacies.ElectrofaciesViewModel
import com.reservoirgeoscience.mobile.crossplot.CrossplotViewModel
import com.reservoirgeoscience.mobile.petro.PetroScreen
import com.reservoirgeoscience.mobile.petro.PetroViewModel
import com.reservoirgeoscience.mobile.welllog.WellLogScreen
import com.reservoirgeoscience.mobile.welllog.WellLogViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repo = (application as GeoscienceApp).repository
        val prefs = getSharedPreferences("display", MODE_PRIVATE)
        setContent {
            // Display: follow the phone, or always Light / always Dark (chosen on the well list)
            var theme by remember { mutableStateOf(prefs.getString("theme", "system") ?: "system") }
            val dark = when (theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
            DisposableEffect(dark) {
                val bars = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                onDispose {}
            }
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                AppNavigation(repo, theme) { t -> theme = t; prefs.edit().putString("theme", t).apply() }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppNavigation(repo: com.reservoirgeoscience.mobile.data.WellRepository, theme: String, onTheme: (String) -> Unit) {
    val nav = rememberNavController()
    NavHost(nav, startDestination = "wells") {
        composable("wells") {
            WellListScreen(repo, onOpenWell = { id -> nav.navigate("log/$id") }, onCorrelation = { nav.navigate("correlation") }, onMaps = { nav.navigate("maps") }, onIntelligence = { nav.navigate("intelligence") }, theme = theme, onTheme = onTheme)
        }
        composable("maps") { entry ->
            val vm: MapsViewModel = keptViewModel(entry, "maps", "maps", MapsViewModel.factory(repo))
            Scaffold(topBar = {
                TopAppBar(
                    title = { Text("Geological Maps") },
                    navigationIcon = { TextButton(onClick = { nav.popBackStack() }) { Text("Back") } },
                    actions = { KeepBox("maps") },
                )
            }) { padding -> MapsScreen(vm, Modifier.padding(padding)) }
        }
        composable("intelligence") { entry ->
            val vm: IntelligenceViewModel = keptViewModel(entry, "intelligence", "intelligence", IntelligenceViewModel.factory(repo))
            Scaffold(topBar = {
                TopAppBar(
                    title = { Text("Geoscience Intelligence") },
                    navigationIcon = { TextButton(onClick = { nav.popBackStack() }) { Text("Back") } },
                    actions = { KeepBox("intelligence") },
                )
            }) { padding -> IntelligenceScreen(vm, Modifier.padding(padding)) }
        }
        composable("correlation") { entry ->
            val vm: CorrelationViewModel = keptViewModel(entry, "correlation", "correlation", CorrelationViewModel.factory(repo))
            Scaffold(topBar = {
                TopAppBar(
                    title = { Text("Well Correlation") },
                    navigationIcon = { TextButton(onClick = { nav.popBackStack() }) { Text("Back") } },
                    actions = { KeepBox("correlation") },
                )
            }) { padding -> CorrelationScreen(vm, Modifier.padding(padding)) }
        }
        composable("log/{wellId}", arguments = listOf(navArgument("wellId") { type = NavType.LongType })) { entry ->
            val id = entry.arguments?.getLong("wellId") ?: 0L
            val vm: WellLogViewModel = keptViewModel(entry, "log", "log$id", WellLogViewModel.factory(repo, id))
            Scaffold(topBar = {
                TopAppBar(
                    title = { Text("Well Log Viewer") },
                    navigationIcon = { TextButton(onClick = { nav.popBackStack() }) { Text("Back") } },
                    actions = {
                        KeepBox("log")
                        TextButton(onClick = { nav.navigate("petro/$id") }) { Text("Petro") }
                        TextButton(onClick = { nav.navigate("xplot/$id") }) { Text("Xplots") }
                        TextButton(onClick = { nav.navigate("ef/$id") }) { Text("EF") }
                        TextButton(onClick = { nav.navigate("core/$id") }) { Text("Cores") }
                    },
                )
            }) { padding -> WellLogScreen(vm, Modifier.padding(padding)) }
        }
        composable("petro/{wellId}", arguments = listOf(navArgument("wellId") { type = NavType.LongType })) { entry ->
            val id = entry.arguments?.getLong("wellId") ?: 0L
            val vm: PetroViewModel = keptViewModel(entry, "petro", "petro$id", PetroViewModel.factory(repo, id))
            Scaffold(topBar = {
                TopAppBar(
                    title = { Text("Petrophysical Analysis") },
                    navigationIcon = { TextButton(onClick = { nav.popBackStack() }) { Text("Back") } },
                    actions = { KeepBox("petro") },
                )
            }) { padding -> PetroScreen(vm, Modifier.padding(padding)) }
        }
        composable("xplot/{wellId}", arguments = listOf(navArgument("wellId") { type = NavType.LongType })) { entry ->
            val id = entry.arguments?.getLong("wellId") ?: 0L
            val vm: CrossplotViewModel = keptViewModel(entry, "xplot", "xplot$id", CrossplotViewModel.factory(repo, id))
            Scaffold(topBar = {
                TopAppBar(
                    title = { Text("Crossplot Analysis") },
                    navigationIcon = { TextButton(onClick = { nav.popBackStack() }) { Text("Back") } },
                    actions = { KeepBox("xplot") },
                )
            }) { padding -> CrossplotScreen(vm, Modifier.padding(padding)) }
        }
        composable("ef/{wellId}", arguments = listOf(navArgument("wellId") { type = NavType.LongType })) { entry ->
            val id = entry.arguments?.getLong("wellId") ?: 0L
            val vm: ElectrofaciesViewModel = keptViewModel(entry, "ef", "ef$id", ElectrofaciesViewModel.factory(repo, id))
            Scaffold(topBar = {
                TopAppBar(
                    title = { Text("Electrofacies") },
                    navigationIcon = { TextButton(onClick = { nav.popBackStack() }) { Text("Back") } },
                    actions = { KeepBox("ef") },
                )
            }) { padding -> ElectrofaciesScreen(vm, Modifier.padding(padding)) }
        }
        composable("core/{wellId}", arguments = listOf(navArgument("wellId") { type = NavType.LongType })) { entry ->
            val id = entry.arguments?.getLong("wellId") ?: 0L
            val vm: CoreViewModel = keptViewModel(entry, "core", "core$id", CoreViewModel.factory(repo, id))
            Scaffold(topBar = {
                TopAppBar(
                    title = { Text("Core & Facies") },
                    navigationIcon = { TextButton(onClick = { nav.popBackStack() }) { Text("Back") } },
                    actions = { KeepBox("core") },
                )
            }) { padding -> CoreScreen(vm, Modifier.padding(padding)) }
        }
    }
}
