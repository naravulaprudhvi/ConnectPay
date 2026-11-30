package com.connectpay.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.connectpay.app.feature.notifications.data.ActiveChatTracker
import com.connectpay.app.feature.notifications.data.NotificationChannels

class ConnectPayApp : Application() {

    lateinit var container: AppContainer
        private set

    private var startedActivities = 0

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        NotificationChannels.create(this)
        container.oneSignalManager.initialize(this)
        registerActivityLifecycleCallbacks(
            object : ActivityLifecycleCallbacks {
                override fun onActivityStarted(activity: Activity) {
                    startedActivities += 1
                    ActiveChatTracker.isAppInForeground = startedActivities > 0
                }

                override fun onActivityStopped(activity: Activity) {
                    startedActivities = (startedActivities - 1).coerceAtLeast(0)
                    ActiveChatTracker.isAppInForeground = startedActivities > 0
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityResumed(activity: Activity) {
                    ActiveChatTracker.isAppInForeground = true
                }
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
    }
}
