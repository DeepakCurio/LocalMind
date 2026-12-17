package dev.localmind.inference

import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * Decides how many threads the engine gets, and which cores they may run on.
 *
 * Why this exists: on a Dimensity 8350 llama.cpp's own auto-detect counts all
 * eight cores, so half the pool sits on Cortex-A510 little cores running at
 * 2.2 GHz while the batch waits for them. Every decode step is gated by the
 * slowest thread, so the big cores finish early and wait. Restricting the pool
 * to the A715 cluster is the single largest speed win available on this class
 * of SoC.
 *
 * We read `cpuinfo_max_freq` from sysfs rather than assuming a cluster layout,
 * so the same code is right on a Snapdragon or an Exynos.
 */
object ThreadPinner {

    data class Plan(
        /** Bitmask of the cores to allow. 0 means "do not pin". */
        val coreMask: Long,
        /** Threads to give llama.cpp. */
        val threads: Int,
        /** Human-readable summary for the Settings screen. */
        val summary: String,
    )

    private const val CPU_ROOT = "/sys/devices/system/cpu"

    fun plan(): Plan {
        val freqs = readCoreFrequencies()
        if (freqs.isEmpty()) {
            return Plan(coreMask = 0L, threads = defaultThreads(), summary = "Could not read CPU layout, using ${defaultThreads()} threads")
        }

        val fastest = freqs.maxOf { it.second }
        // A core counts as "big" if it can reach 75% of the top clock. On the
        // GT 30 Pro that splits 4x A715 (3.35 GHz) from 4x A510 (2.2 GHz).
        val big = freqs.filter { it.second >= fastest * 0.75 }
        if (big.size < 2 || big.size == freqs.size) {
            // Homogeneous or unreadable: pinning would not help, so do not.
            return Plan(
                coreMask = 0L,
                threads = min(defaultThreads(), freqs.size),
                summary = "CPU layout looks uniform, using ${min(defaultThreads(), freqs.size)} threads",
            )
        }

        var mask = 0L
        for ((cpu, _) in big) mask = mask or (1L shl cpu)
        val threads = min(big.size, 6)
        return Plan(
            coreMask = mask,
            threads = threads,
            summary = "${big.size} big cores pinned (${big.joinToString(",") { it.first.toString() }}), $threads threads",
        )
    }

    private fun readCoreFrequencies(): List<Pair<Int, Long>> {
        val present = runCatching {
            File("$CPU_ROOT/present").readText().trim()
        }.getOrNull() ?: return emptyList()

        val cpus = parseCpuList(present)
        val out = mutableListOf<Pair<Int, Long>>()
        for (cpu in cpus) {
            val path = "$CPU_ROOT/cpu$cpu/cpufreq/cpuinfo_max_freq"
            val freq = runCatching { File(path).readText().trim().toLong() }.getOrNull() ?: continue
            out += cpu to freq
        }
        return out
    }

    /** Parses "0-3,6-7" into [0,1,2,3,6,7]. */
    internal fun parseCpuList(spec: String): List<Int> {
        val out = mutableListOf<Int>()
        for (part in spec.split(',')) {
            val piece = part.trim()
            if (piece.isEmpty()) continue
            val dash = piece.indexOf('-')
            if (dash < 0) {
                piece.toIntOrNull()?.let { out += it }
            } else {
                val start = piece.substring(0, dash).toIntOrNull() ?: continue
                val end = piece.substring(dash + 1).toIntOrNull() ?: continue
                if (end >= start) for (i in start..min(end, 63)) out += i
            }
        }
        return out
    }

    private fun defaultThreads(): Int = max(2, min(Runtime.getRuntime().availableProcessors() - 1, 6))
}
