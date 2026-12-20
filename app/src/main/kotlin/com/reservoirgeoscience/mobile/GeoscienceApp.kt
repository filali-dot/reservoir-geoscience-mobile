package com.reservoirgeoscience.mobile

import android.app.Application
import com.reservoirgeoscience.mobile.data.GeoscienceDatabase
import com.reservoirgeoscience.mobile.data.WellRepository

class GeoscienceApp : Application() {
    val repository: WellRepository by lazy { WellRepository(GeoscienceDatabase.get(this), java.io.File(filesDir, "core-photos")) }
}
