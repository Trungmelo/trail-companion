package com.trailcompanion.vn

import android.app.Application
import com.trailcompanion.vn.obd.VehicleTelemetryHub

class TrailCompanionApp : Application() {
    override fun onCreate() {
        super.onCreate()
        VehicleTelemetryHub.getOrCreateModule(this)
    }
}
