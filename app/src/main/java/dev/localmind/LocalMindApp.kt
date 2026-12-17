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
            runCatching { container.jobRegistry.reconcileOnStart() }
        }
    }

    override fun onTerminate() {
        // onTerminate is not called on real devices; this is the emulator path.
        // The real release happens when the process dies, which is safe because
        // native memory is owned by the process.
        super.onTerminate()
    }
}
