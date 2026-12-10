package com.aether.home.ai

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.aether.home.core.ai.HardwareInfo
import java.io.File

/** Liest echten Arbeitsspeicher (ohne „RAM Plus“) und CPU-Kerne. */
object Hardware {
    @Volatile private var cached: HardwareInfo? = null

    fun info(context: Context): HardwareInfo = cached ?: run {
        val am = context.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        HardwareInfo(totalRamMb = mi.totalMem / (1024 * 1024), cpuCores = Runtime.getRuntime().availableProcessors()).also { cached = it }
    }

    /** Gerade freier Arbeitsspeicher in MB und ob Android Speichernot meldet. */
    fun availableMb(context: Context): Pair<Long, Boolean> {
        val am = context.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return mi.availMem / (1024 * 1024) to mi.lowMemory
    }
}

/**
 * JNI-Brücke zu llama.cpp (siehe src/main/cpp/aether_llama.cpp).
 * Die Bibliothek ist für ARMv8.2 (dotprod + fp16) optimiert; [supported] prüft das vor dem Laden,
 * damit ältere CPUs eine Meldung statt eines Absturzes bekommen.
 */
object LlamaNative {

    fun interface TokenListener {
        /** Ein vollständiges UTF-8-Stück der Antwort. */
        fun onBytes(bytes: ByteArray)
    }

    /** null = verfügbar, sonst der Grund. */
    val unavailableReason: String? by lazy {
        when {
            Build.SUPPORTED_64_BIT_ABIS.none { it == "arm64-v8a" } -> "Die lokale KI braucht ein 64-Bit-ARM-Gerät."
            !cpuHasDotProd() -> "Der Prozessor dieses Geräts ist für die lokale KI zu alt (ARMv8.2 mit Dotprod nötig)."
            else -> runCatching { System.loadLibrary("aether_llama"); null }
                .getOrElse { "KI-Bibliothek fehlt in dieser App-Version (${it.message})." }
        }
    }

    val supported: Boolean get() = unavailableReason == null

    private fun cpuHasDotProd(): Boolean = runCatching {
        val features = File("/proc/cpuinfo").readLines()
            .filter { it.startsWith("Features", ignoreCase = true) }
            .flatMap { it.substringAfter(':').trim().split(Regex("\\s+")) }
            .toSet()
        // Ohne lesbare Feature-Liste nicht blockieren (manche ROMs verbergen sie).
        features.isEmpty() || ("asimddp" in features && ("fphp" in features || "asimdhp" in features))
    }.getOrDefault(true)

    external fun nativeLoad(path: String, nCtx: Int, nThreads: Int, nBatch: Int): Long
    external fun nativeGenerate(handle: Long, prompt: ByteArray, maxTokens: Int, temperature: Float, topK: Int, topP: Float, listener: TokenListener): Int
    external fun nativeCancel(handle: Long)
    external fun nativeFree(handle: Long)
    external fun nativeLastError(): String
}
