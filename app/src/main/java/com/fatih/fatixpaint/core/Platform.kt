package com.fatih.fatixpaint.core

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Writes the last uncaught exception to disk so the next launch can offer a crash report. */
object CrashReporter {
    private var file: File? = null

    fun install(ctx: Context) {
        val f = File(ctx.filesDir, "last_crash.txt")
        file = f
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                f.writeText(
                    "Fati-X Paint crash report\nTime: ${java.util.Date()}\nThread: ${t.name}\n" +
                        "Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})\n\n" +
                        Log.getStackTraceString(e)
                )
            } catch (_: Throwable) {
            }
            prev?.uncaughtException(t, e)
        }
    }

    fun pending(): String? = file?.takeIf { it.exists() }?.readText()
    fun clear() { file?.delete() }
}

/** Fan-out of Android onTrimMemory events to open editors. */
object MemoryPressure {
    private val listeners = CopyOnWriteArrayList<(Int) -> Unit>()
    fun add(l: (Int) -> Unit) { listeners.add(l) }
    fun remove(l: (Int) -> Unit) { listeners.remove(l) }
    fun notify(level: Int) { listeners.forEach { it(level) } }
}

/** Marks a running export so an interruption (crash, kill) can be reported on the next launch. */
object ExportGuard {
    private fun marker(ctx: Context) = File(ctx.filesDir, "export_pending")

    fun begin(ctx: Context) { try { marker(ctx).writeText(System.currentTimeMillis().toString()) } catch (_: Throwable) {} }
    fun end(ctx: Context) { marker(ctx).delete() }

    /** True if the previous run died during an export; leftovers are cleaned up. */
    fun interruptedOnLaunch(ctx: Context): Boolean {
        val m = marker(ctx)
        val had = m.exists()
        if (had) {
            m.delete()
            ctx.cacheDir.listFiles()?.filter { it.name.startsWith("export_tmp") }?.forEach { it.delete() }
        }
        return had
    }
}

/** Capability tiers: limits canvas sizes and undo depth so low-memory phones stay stable. */
object DeviceProfile {
    enum class Tier(val label: String) { LOW("Low memory"), MID("Standard"), HIGH("High memory") }

    fun tier(memoryClassMb: Int, lowRam: Boolean): Tier = when {
        lowRam || memoryClassMb <= 128 -> Tier.LOW
        memoryClassMb <= 256 -> Tier.MID
        else -> Tier.HIGH
    }

    fun detect(ctx: Context): Tier {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return tier(am.memoryClass, am.isLowRamDevice)
    }

    fun memoryClass(ctx: Context): Int = (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).memoryClass

    fun maxDrawingPixels(t: Tier): Long = if (t == Tier.LOW) 2_200_000L else 4_194_304L
    fun maxAnimPixels(t: Tier): Long = if (t == Tier.LOW) 520_000L else 1_000_000L
    fun undoSteps(t: Tier): Int = when (t) { Tier.LOW -> 4; Tier.MID -> 8; Tier.HIGH -> 12 }
}
