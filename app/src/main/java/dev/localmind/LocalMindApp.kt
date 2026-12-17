package dev.localmind

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class LocalMindApp : Application() {

    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        appScope.launch {
            // Housekeeping only: nothing here touches the model.
            runCatching { container.trash.purgeOlderThan(30) }
            runCatching { container.models.cleanPartials() }
        }
    }

    override fun onTerminate() {
        container.engine.shutdown()
        super.onTerminate()
    }
}
