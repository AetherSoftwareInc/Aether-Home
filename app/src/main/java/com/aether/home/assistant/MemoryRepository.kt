package com.aether.home.assistant

import android.content.Context
import android.util.AtomicFile
import com.aether.home.core.tools.MemoryFact
import com.aether.home.core.tools.MiniMemory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** Mini-Memory in filesDir/mini-memory.json (App-privat, kein Backup). Geheimnisse werden abgelehnt. */
class MemoryRepository(context: Context, private val scope: CoroutineScope) {

    private val file = AtomicFile(File(context.filesDir, "mini-memory.json"))
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(MemoryFact.serializer())
    private val _facts = MutableStateFlow(
        runCatching { json.decodeFromString(serializer, file.readFully().decodeToString()) }.getOrDefault(emptyList()),
    )
    val facts: StateFlow<List<MemoryFact>> = _facts.asStateFlow()

    private val writes = Channel<List<MemoryFact>>(Channel.CONFLATED)

    init {
        scope.launch(Dispatchers.IO) {
            for (list in writes) {
                runCatching {
                    val bytes = json.encodeToString(serializer, list).encodeToByteArray()
                    val stream = file.startWrite()
                    try {
                        stream.write(bytes)
                        file.finishWrite(stream)
                    } catch (e: Exception) {
                        file.failWrite(stream)
                        throw e
                    }
                }
            }
        }
    }

    /** null = abgelehnt (Zugangsdaten o. Ä.). */
    @Synchronized
    fun remember(label: String, value: String): MemoryFact? {
        val (next, fact) = MiniMemory.upsert(_facts.value, label, value, System.currentTimeMillis()) ?: return null
        save(next)
        return fact
    }

    fun find(query: String): MemoryFact? = MiniMemory.find(_facts.value, query)

    @Synchronized
    fun forget(query: String): MemoryFact? {
        val f = find(query) ?: return null
        save(_facts.value.filterNot { it.key == f.key })
        return f
    }

    @Synchronized
    fun delete(key: String) = save(_facts.value.filterNot { it.key == key })

    @Synchronized
    fun clear() = save(emptyList())

    fun context(request: String): String = MiniMemory.context(_facts.value, request)

    private fun save(list: List<MemoryFact>) {
        _facts.value = list
        writes.trySend(list)
    }
}
