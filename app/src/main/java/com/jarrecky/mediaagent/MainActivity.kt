package com.jarrecky.mediaagent

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.jarrecky.mediaagent.ui.categories.CategoriesScreen
import com.jarrecky.mediaagent.ui.cleanup.CleanupScreen
import com.jarrecky.mediaagent.ui.events.EventsScreen
import com.jarrecky.mediaagent.ui.history.HistoryScreen
import com.jarrecky.mediaagent.ui.storage.StorageScreen
import com.jarrecky.mediaagent.ui.storage.StorageTool
import com.jarrecky.mediaagent.ui.storage.StorageTools
import com.jarrecky.mediaagent.ui.apps.AppsScreen
import com.jarrecky.mediaagent.ui.caches.CachesScreen
import com.jarrecky.mediaagent.ui.leftovers.LeftoversScreen
import com.jarrecky.mediaagent.ui.duplicates.DuplicateFilesScreen
import com.jarrecky.mediaagent.ui.cleanuprule.CleanupRuleScreen
import com.jarrecky.mediaagent.domain.cleanup.CleanupRule
import com.jarrecky.mediaagent.ui.oldvideos.OldVideosScreen
import com.jarrecky.mediaagent.ui.onboarding.OnboardingScreen
import com.jarrecky.mediaagent.ui.review.ReviewScreen
import com.jarrecky.mediaagent.ui.settings.SettingsScreen
import com.jarrecky.mediaagent.ui.theme.MediaAgentTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable

@Serializable object OnboardingRoute
@Serializable object EventsRoute
@Serializable data class ReviewRoute(val eventId: Long)
@Serializable object SettingsRoute
@Serializable object CleanupRoute
@Serializable object CategoriesRoute
@Serializable object OldVideosRoute
@Serializable object HistoryRoute
@Serializable object StorageRoute
@Serializable object AppsRoute
@Serializable object CachesRoute
@Serializable object LeftoversRoute
@Serializable object DuplicateFilesRoute
@Serializable data class CleanupRuleRoute(val rule: String)

class MainActivity : ComponentActivity() {

    /** Set when a notification is tapped; consumed by the navigation host. */
    private val deepLink = MutableStateFlow<Any?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        val settings = MediaAgentApp.container(this).settings
        setContent {
            MediaAgentTheme {
                val s by settings.settings.collectAsState(initial = null)
                val current = s
                if (current == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                } else {
                    // Decided once: finishing onboarding navigates away itself.
                    val startOnboarding = remember { !current.onboardingDone }
                    AppNavigation(startOnboarding)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val eventId = intent?.getLongExtra(EXTRA_EVENT_ID, -1) ?: -1
        when {
            eventId > 0 -> deepLink.value = ReviewRoute(eventId)
            intent?.hasExtra(EXTRA_OPEN_CLEANUP) == true -> deepLink.value = CleanupRoute
            intent?.hasExtra(EXTRA_OPEN_OLD_VIDEOS) == true -> deepLink.value = OldVideosRoute
            intent?.hasExtra(EXTRA_OPEN_HISTORY) == true -> deepLink.value = HistoryRoute
            intent?.hasExtra(EXTRA_OPEN_SETTINGS) == true -> deepLink.value = SettingsRoute
            intent?.getStringExtra(EXTRA_OPEN_CLEANUP_RULE) != null -> deepLink.value = CleanupRuleRoute(intent.getStringExtra(EXTRA_OPEN_CLEANUP_RULE)!!)
        }
    }

    @Composable
    private fun AppNavigation(startOnboarding: Boolean) {
        val nav = rememberNavController()
        val link by deepLink.collectAsState()
        LaunchedEffect(link) {
            val target = link ?: return@LaunchedEffect
            if (!startOnboarding) nav.navigate(target) { launchSingleTop = true }
            deepLink.value = null
        }
        // Every "back" below goes through dropUnlessResumed: it only acts while that screen is the
        // active one, so a duplicate call during the exit animation can't pop the screen beneath.
        NavHost(nav, startDestination = if (startOnboarding) OnboardingRoute else EventsRoute) {
            composable<OnboardingRoute> {
                OnboardingScreen(onDone = { nav.navigate(EventsRoute) { popUpTo(OnboardingRoute) { inclusive = true } } })
            }
            composable<EventsRoute> {
                EventsScreen(
                    onOpenEvent = { nav.navigate(ReviewRoute(it)) },
                    onOpenSettings = { nav.navigate(SettingsRoute) },
                    onOpenCleanup = { nav.navigate(CleanupRoute) },
                    onOpenOldVideos = { nav.navigate(OldVideosRoute) },
                    onOpenHistory = { nav.navigate(HistoryRoute) },
                    onOpenStorage = { nav.navigate(StorageRoute) },
                    onOpenCleanupRule = { nav.navigate(CleanupRuleRoute(it.name)) },
                )
            }
            composable<ReviewRoute> { entry ->
                ReviewScreen(eventId = entry.toRoute<ReviewRoute>().eventId, onBack = dropUnlessResumed { nav.popBackStack() })
            }
            composable<SettingsRoute> {
                SettingsScreen(onBack = dropUnlessResumed { nav.popBackStack() }, onOpenCategories = { nav.navigate(CategoriesRoute) })
            }
            composable<CategoriesRoute> { CategoriesScreen(onBack = dropUnlessResumed { nav.popBackStack() }) }
            composable<CleanupRuleRoute> { entry ->
                val rule = runCatching { CleanupRule.valueOf(entry.toRoute<CleanupRuleRoute>().rule) }.getOrNull()
                if (rule != null) CleanupRuleScreen(rule, onBack = dropUnlessResumed { nav.popBackStack() })
            }
            composable<StorageRoute> {
                StorageScreen(onBack = dropUnlessResumed { nav.popBackStack() }) {
                    StorageTools(
                        listOf(
                            StorageTool("Apps", "Sizes, last use, uninstall unused apps") { nav.navigate(AppsRoute) },
                            StorageTool("App caches", "Temporary files apps can rebuild") { nav.navigate(CachesRoute) },
                            StorageTool("Leftovers of removed apps", "Folders apps left behind after uninstalling") { nav.navigate(LeftoversRoute) },
                            StorageTool("Duplicate files", "Identical documents, downloads, music and videos") { nav.navigate(DuplicateFilesRoute) },
                        ),
                    )
                }
            }
            composable<AppsRoute> { AppsScreen(onBack = dropUnlessResumed { nav.popBackStack() }) }
            composable<CachesRoute> { CachesScreen(onBack = dropUnlessResumed { nav.popBackStack() }) }
            composable<LeftoversRoute> { LeftoversScreen(onBack = dropUnlessResumed { nav.popBackStack() }) }
            composable<DuplicateFilesRoute> { DuplicateFilesScreen(onBack = dropUnlessResumed { nav.popBackStack() }) }
            composable<HistoryRoute> { HistoryScreen(onBack = dropUnlessResumed { nav.popBackStack() }) }
            composable<OldVideosRoute> { OldVideosScreen(onBack = dropUnlessResumed { nav.popBackStack() }) }
            composable<CleanupRoute> {
                CleanupScreen(onBack = dropUnlessResumed { nav.popBackStack() }, onOpenOldVideos = { nav.navigate(OldVideosRoute) })
            }
        }
    }

    companion object {
        const val EXTRA_EVENT_ID = "event_id"
        const val EXTRA_OPEN_CLEANUP = "open_cleanup"
        const val EXTRA_OPEN_OLD_VIDEOS = "open_old_videos"
        const val EXTRA_OPEN_HISTORY = "open_history"
        const val EXTRA_OPEN_SETTINGS = "open_settings"
        const val EXTRA_OPEN_CLEANUP_RULE = "open_cleanup_rule"
    }
}
