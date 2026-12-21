package com.jarrecky.mediaagent

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.video.VideoFrameDecoder
import com.jarrecky.mediaagent.work.WorkScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MediaAgentApp : Application(), SingletonImageLoader.Factory {

    val container by lazy { AppContainer(this) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        com.jarrecky.mediaagent.platform.CrashReport.install(this)
        container.notifier.createChannels()
        // Give back the undo of photos changed by a batch that was interrupted (crash, phone off).
        scope.launch(Dispatchers.IO) { runCatching { container.slimBatch.recoverOrphanedBackups() } }
        scope.launch {
            val s = container.settings.current()
            if (s.onboardingDone) {
                WorkScheduler.schedulePeriodic(this@MediaAgentApp, s.compressOnlyWhenIdle)
                WorkScheduler.scheduleAutoCleanup(this@MediaAgentApp, s.schedule)
                if (s.aiEnabled && !container.models.allReady()) WorkScheduler.downloadModels(this@MediaAgentApp)
            }
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(com.jarrecky.mediaagent.platform.MediaThumbnailFetcher.Factory())
                add(VideoFrameDecoder.Factory())
            }
            .build()

    companion object {
        fun container(context: Context): AppContainer = (context.applicationContext as MediaAgentApp).container
    }
}
