package dev.openollee.app

import android.app.Application
import android.content.Context
import dev.openollee.app.ble.OlleeBleManager
import dev.openollee.app.data.AppDatabase
import dev.openollee.app.data.AppPreferences
import dev.openollee.app.integrations.HealthConnectManager

class OpenOlleeApp : Application() {
    lateinit var preferences: AppPreferences
        private set
    lateinit var database: AppDatabase
        private set
    lateinit var healthConnect: HealthConnectManager
        private set
    lateinit var bleManager: OlleeBleManager
        private set

    override fun onCreate() {
        super.onCreate()
        preferences = AppPreferences(this)
        database = AppDatabase.getInstance(this)
        healthConnect = HealthConnectManager(this)
        bleManager = OlleeBleManager(this, preferences, database, healthConnect)
    }

    companion object {
        fun from(context: Context): OpenOlleeApp =
            context.applicationContext as OpenOlleeApp
    }
}
