package com.connectpay.app

import android.app.Application
import com.connectpay.app.feature.notifications.data.NotificationChannels

class ConnectPayApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        NotificationChannels.create(this)
        container.oneSignalManager.initialize(this)
    }
}
