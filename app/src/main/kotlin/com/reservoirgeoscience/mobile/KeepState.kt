package com.reservoirgeoscience.mobile

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry

/**
 * "Keep" check box of each window: when it is ticked, the window keeps its
 * selections and results after Back, until the app is closed or another
 * project is opened. Each window's state lives in its own store, held at
 * the activity level; when the window is closed with Keep unticked, the
 * store is cleared and the window starts fresh next time.
 */
class KeepHolder : ViewModel() {
    val stores = HashMap<String, ViewModelStore>()
    /** Data version when the store was created, and the screen (back-stack entry) using it. */
    val versions = HashMap<String, Long>()
    val entries = HashMap<String, String>()
    fun clearAll() { stores.values.forEach { it.clear() }; stores.clear(); versions.clear(); entries.clear() }
    override fun onCleared() = clearAll()
}

private fun prefs(c: Context) = c.getSharedPreferences("display", Context.MODE_PRIVATE)
fun isKept(c: Context, kind: String) = prefs(c).getBoolean("keep_$kind", true)

@Composable
inline fun <reified VM : ViewModel> keptViewModel(entry: NavBackStackEntry, kind: String, key: String, factory: ViewModelProvider.Factory): VM {
    val act = LocalContext.current as ComponentActivity
    val holder: KeepHolder = viewModel(viewModelStoreOwner = act)
    val owner = remember(key) {
        // a window opened again after wells or curves changed starts fresh, so it shows the new data
        val ver = (act.application as GeoscienceApp).repository.dataVersion.value
        if (holder.entries[key] != entry.id && holder.versions[key] != ver) holder.stores.remove(key)?.clear()
        holder.entries[key] = entry.id
        if (key !in holder.stores) holder.versions[key] = ver
        val store = holder.stores.getOrPut(key) { ViewModelStore() }
        object : ViewModelStoreOwner { override val viewModelStore: ViewModelStore = store }
    }
    remember(entry) {
        entry.lifecycle.addObserver(LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_DESTROY && !act.isChangingConfigurations && !isKept(act, kind)) { holder.stores.remove(key)?.clear(); holder.entries.remove(key) }
        })
        Unit
    }
    return viewModel(viewModelStoreOwner = owner, key = key, factory = factory)
}

/** The check box shown in the top bar of a window. */
@Composable
fun KeepBox(kind: String) {
    val c = LocalContext.current
    var on by remember(kind) { mutableStateOf(isKept(c, kind)) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = on, onCheckedChange = { on = it; prefs(c).edit().putBoolean("keep_$kind", it).apply() })
        Text("Keep")
    }
}
