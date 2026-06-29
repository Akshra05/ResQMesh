package com.example.resqmesh

import android.app.Application
import android.util.Log
import org.maplibre.android.MapLibre

class MeshApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        try {
            // Required for MapLibre native libraries to load correctly
            MapLibre.getInstance(this)
        } catch (e: Exception) {
            Log.e("MeshApp", "MapLibre Init Failed", e)
        }
    }
}
