package com.aether.home.assistant

import android.content.Context
import com.aether.home.core.routines.Routine
import com.aether.home.core.routines.RoutineBook
import com.aether.home.core.routines.Routines
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** Routinen in filesDir/routines.json (App-privat). Änderungen gelten sofort – kein Neustart. */
class RoutineRepository(context: Context, private val scope: CoroutineScope) {

    private val file = File(context.filesDir, "routines.json")
    private val _routines = MutableStateFlow(RoutineBook.decode(runCatching { file.readText() }.getOrNull()).routines)
    val routines: StateFlow<List<Routine>> = _routines.asStateFlow()

    fun match(input: String): Routine? = Routines.match(input, _routines.value)

    fun save(r: Routine) = update { list -> if (list.any { it.id == r.id }) list.map { if (it.id == r.id) r else it } else list + r }

    fun setEnabled(id: String, on: Boolean) = update { list -> list.map { if (it.id == id) it.copy(enabled = on) else it } }

    /** Eigene Routinen löschen; mitgelieferte werden auf den Auslieferungszustand zurückgesetzt. */
    fun delete(id: String) = update { list ->
        val default = Routines.defaults().firstOrNull { it.id == id }
        if (default != null) list.map { if (it.id == id) default else it } else list.filterNot { it.id == id }
    }

    private fun update(block: (List<Routine>) -> List<Routine>) {
        val next = block(_routines.value).take(30)
        _routines.value = next
        scope.launch(Dispatchers.IO) { runCatching { file.writeText(RoutineBook(routines = next).encode()) } }
    }
}
