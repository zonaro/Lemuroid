package com.swordfish.lemuroid.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import androidx.startup.AppInitializer
import androidx.work.ListenableWorker
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.google.android.material.color.DynamicColors
import com.swordfish.lemuroid.app.shared.covers.CoverUtils
import com.swordfish.lemuroid.app.shared.game.BaseGameActivity
import com.swordfish.lemuroid.app.shared.startup.GameProcessInitializer
import com.swordfish.lemuroid.app.shared.startup.MainProcessInitializer
import com.swordfish.lemuroid.app.utils.android.isMainProcess
import com.swordfish.lemuroid.ext.feature.context.ContextHandler
import com.swordfish.lemuroid.lib.injection.HasWorkerInjector
import com.swordfish.lemuroid.lib.injection.WorkerInjectorMap
import com.swordfish.lemuroid.lib.savesync.SaveSyncManager
import dagger.android.AndroidInjector
import dagger.android.support.DaggerApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

class LemuroidApplication :
    DaggerApplication(),
    HasWorkerInjector,
    ImageLoaderFactory {
    @Inject
    @WorkerInjectorMap
    lateinit var workerInjector:
        Map<
            Class<out ListenableWorker>,
            @JvmSuppressWildcards AndroidInjector.Factory<out ListenableWorker>,
        >

    @Inject
    lateinit var saveSyncManager: SaveSyncManager

    private val uploadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @SuppressLint("CheckResult")
    override fun onCreate() {
        super.onCreate()

        val initializeComponent =
            if (isMainProcess()) {
                MainProcessInitializer::class.java
            } else {
                GameProcessInitializer::class.java
            }

        AppInitializer.getInstance(this).initializeComponent(initializeComponent)

        DynamicColors.applyToActivitiesIfAvailable(this)

        registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityStopped(activity: Activity) {
                    if (activity is BaseGameActivity && !activity.skipSrmSync && saveSyncManager.isSrmSyncEnabled()) {
                        uploadScope.launch { saveSyncManager.uploadSrmOnExit(emptySet()) }
                    }
                }

                override fun onActivityCreated(
                    activity: Activity,
                    savedInstanceState: android.os.Bundle?,
                ) = Unit

                override fun onActivityStarted(activity: Activity) = Unit

                override fun onActivityResumed(activity: Activity) = Unit

                override fun onActivityPaused(activity: Activity) = Unit

                override fun onActivitySaveInstanceState(
                    activity: Activity,
                    outState: android.os.Bundle,
                ) = Unit

                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        ContextHandler.attachBaseContext(base)
    }

    override fun applicationInjector(): AndroidInjector<out DaggerApplication> =
        DaggerLemuroidApplicationComponent.builder().create(this)

    override fun workerInjector(): Map<
        Class<out ListenableWorker>,
        @JvmSuppressWildcards AndroidInjector.Factory<out ListenableWorker>,
    > =
        workerInjector

    override fun newImageLoader(): ImageLoader = CoverUtils.buildImageLoader(applicationContext)
}
