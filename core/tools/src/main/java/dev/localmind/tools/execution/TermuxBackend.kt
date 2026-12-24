package dev.localmind.tools.execution

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs a command in Termux and waits for the actual result.
 *
 * The old integration fired an intent and reported "command sent", which is not
 * a test result. Termux's RUN_COMMAND service can hand back a Bundle through a
 * PendingIntent; this waits for that broadcast, with the job's timeout, and
 * reports UNAVAILABLE when nothing comes back — never success.
 *
 * Termux must be installed with `allow-external-apps=true`, otherwise the
 * service refuses the intent. That refusal is surfaced, not swallowed.
 */
class TermuxBackend(
    private val context: Context,
    private val cancellations: CancellationRegistry,
) : ExecutionBackend {

    override val name: String = "termux"

    override fun available(): Boolean = runCatching {
        context.packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
        true
    }.getOrDefault(false)

    override suspend fun run(job: ExecutionJob): ExecutionResult = withContext(Dispatchers.IO) {
        if (!available()) {
            return@withContext ExecutionResult.unavailable(
                job,
                "Termux is not installed. Install Termux and enable allow-external-apps to run builds.",
                name,
            )
        }

        val started = System.currentTimeMillis()
        val deferred = CompletableDeferred<Bundle?>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val bundle = if (Build.VERSION.SDK_INT >= 33) {
                    intent?.getBundleExtra(RESULT_BUNDLE)
                } else {
                    @Suppress("DEPRECATION")
                    intent?.getBundleExtra(RESULT_BUNDLE)
                }
                if (!deferred.isCompleted) deferred.complete(bundle)
            }
        }

        val filter = IntentFilter(ACTION_RESULT).apply { addCategory(context.packageName) }
        val registered = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
        }.isSuccess

        try {
            val pending = android.app.PendingIntent.getBroadcast(
                context,
                job.id.hashCode(),
                Intent(ACTION_RESULT)
                    .setPackage(context.packageName)
                    .addCategory(context.packageName),
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                    android.app.PendingIntent.FLAG_MUTABLE,
            )

            val intent = Intent().apply {
                setClassName(TERMUX_PACKAGE, "$TERMUX_PACKAGE.app.RunCommandService")
                action = ACTION_RUN
                putExtra("com.termux.RUN_COMMAND_PATH", job.command.first())
                putExtra("com.termux.RUN_COMMAND_ARGUMENTS", job.command.drop(1).toTypedArray())
                putExtra("com.termux.RUN_COMMAND_WORKDIR", job.workingDirectory)
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
                putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pending)
            }

            val launched = runCatching { context.startService(intent) }.isSuccess
            if (!launched) {
                return@withContext ExecutionResult.unavailable(
                    job,
                    "Termux refused the command. Enable allow-external-apps in termux.properties.",
                    name,
                )
            }

            // Wait in slices so a cancel is noticed promptly instead of after
            // the whole timeout.
            val deadline = System.currentTimeMillis() + job.timeoutMs
            var bundle: Bundle? = null
            while (System.currentTimeMillis() < deadline) {
                if (cancellations.isCancelled(job.id)) {
                    return@withContext ExecutionResult(
                        jobId = job.id,
                        state = JobState.CANCELLED,
                        exitCode = null,
                        stdout = "",
                        stderr = "Cancelled by the user. Termux owns the process, so it may keep " +
                            "running there; check the Termux session.",
                        timedOut = false,
                        cancelled = true,
                        backend = name,
                        durationMs = System.currentTimeMillis() - started,
                        command = job.command,
                        terminated = false,
                    )
                }
                bundle = withTimeoutOrNull(250) { deferred.await() }
                if (bundle != null) break
            }
            bundle ?: return@withContext ExecutionResult(
                    jobId = job.id,
                    state = JobState.TIMED_OUT,
                    exitCode = null,
                    stdout = "",
                    stderr = "No result from Termux within ${job.timeoutMs / 1000}s.",
                    timedOut = true,
                    cancelled = false,
                    backend = name,
                    durationMs = System.currentTimeMillis() - started,
                    command = job.command,
                )

            val exitCode = bundle?.getInt("exitCode", Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }
            val stdout = bundle?.getString("stdout").orEmpty()
            val stderr = bundle?.getString("stderr").orEmpty()

            if (exitCode == null && stdout.isBlank() && stderr.isBlank()) {
                return@withContext ExecutionResult.unavailable(
                    job,
                    "Termux accepted the command but returned no output. Check that allow-external-apps is enabled.",
                    name,
                )
            }

            ExecutionResult(
                jobId = job.id,
                state = if (exitCode == 0) JobState.SUCCEEDED else JobState.FAILED,
                exitCode = exitCode,
                stdout = stdout.take(40_000),
                stderr = stderr.take(40_000),
                timedOut = false,
                cancelled = false,
                backend = name,
                durationMs = System.currentTimeMillis() - started,
                command = job.command,
            )
        } finally {
            if (registered) runCatching { context.unregisterReceiver(receiver) }
        }
    }

    private companion object {
        const val TERMUX_PACKAGE = "com.termux"
        const val ACTION_RUN = "com.termux.RUN_COMMAND"
        const val ACTION_RESULT = "dev.localmind.TERMUX_RESULT"
        const val RESULT_BUNDLE = "result"
    }
}
