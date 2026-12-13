package com.safestore.app

import android.app.Application
import com.safestore.app.data.Vault
import com.safestore.app.reminders.Reminders

class SafeStoreApp : Application() {
    lateinit var vault: Vault
        private set

    override fun onCreate() {
        super.onCreate()
        vault = Vault(this)
        Reminders.schedule(this)
    }
}
