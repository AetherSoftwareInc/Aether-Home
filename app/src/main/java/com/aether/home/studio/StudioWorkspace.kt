package com.aether.home.studio

import android.util.AtomicFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
data class RoomAssignment(val room: String = "", val role: String = "Display")

@Serializable
data class StudioSlide(val file: String, val title: String = "")

@Serializable
data class StudioJob(
    val id: String,
    val title: String,
    val slides: List<StudioSlide>,
    val revision: Int = 0,
    val status: String = "draft",
)

@Serializable
data class ScheduledBoard(val id: String, val hour: Int, val minute: Int, val theme: StudioTheme, val days: Set<Int> = (1..7).toSet())

@Serializable
data class StudioWorkspaceState(
    val room: RoomAssignment = RoomAssignment(),
    val jobs: List<StudioJob> = emptyList(),
    val schedules: List<ScheduledBoard> = emptyList(),
)

class StudioWorkspace(private val studio: StudioRepository) {
    private val file = AtomicFile(File(studio.directory, "workspace.json"))
    private val json = StudioRepository.codec
    @Volatile private var current = runCatching {
        json.decodeFromString(StudioWorkspaceState.serializer(), file.readFully().decodeToString())
    }.getOrDefault(StudioWorkspaceState())
    private val _presentation = MutableStateFlow<StudioJob?>(null)
    val presentation = _presentation.asStateFlow()

    fun read(): StudioWorkspaceState = current

    @Synchronized fun assign(room: RoomAssignment) {
        require(room.room.length <= 60 && room.role.length in 1..60)
        save(current.copy(room = room))
    }

    @Synchronized fun schedule(board: ScheduledBoard) {
        require(board.id.matches(Regex("[a-zA-Z0-9_-]{1,60}")))
        require(board.hour in 0..23 && board.minute in 0..59 && board.days.isNotEmpty() && board.days.all { it in 1..7 })
        StudioRepository.validate(board.theme)
        val next = current.schedules.filterNot { it.id == board.id } + board
        require(next.size <= 12) { "Maximal 12 geplante Boards pro Gerät." }
        save(current.copy(schedules = next))
    }

    @Synchronized fun removeSchedule(id: String) {
        save(current.copy(schedules = current.schedules.filterNot { it.id == id }))
    }

    @Synchronized fun update(job: StudioJob, operation: String): StudioJob {
        require(job.id.matches(Regex("[a-zA-Z0-9_-]{1,60}")))
        val previous = current.jobs.firstOrNull { it.id == job.id }
        require(job.revision == (previous?.revision ?: 0)) { "Der Auftrag wurde auf einem anderen Gerät geändert. Lade ihn neu." }
        require(job.title.isNotBlank() && job.title.length <= 100 && job.slides.size in 1..24)
        job.slides.forEach { slide ->
            val asset = studio.media(slide.file)
            require(asset.extension in setOf("png", "jpg") && asset.isFile && slide.title.length <= 120) {
                "Der Auftrag enthält ein fehlendes oder ungültiges Bild."
            }
        }
        val state = when (operation) {
            "save" -> if (previous?.status == "paused") "paused" else "draft"
            "resume" -> "draft"
            "pause" -> "paused"
            "present" -> {
                require(previous?.status != "paused") { "Setze den pausierten Auftrag zuerst fort." }
                "presented"
            }
            else -> error("Unbekannte Auftragsaktion.")
        }
        val next = job.copy(revision = job.revision + 1, status = state)
        val jobs = listOf(next) + current.jobs.filterNot { it.id == job.id }
        require(jobs.size <= 32) { "Maximal 32 Aufträge pro Gerät." }
        save(current.copy(jobs = jobs))
        if (state == "presented") _presentation.value = next
        else if (_presentation.value?.id == next.id) _presentation.value = null
        return next
    }

    @Synchronized fun removeJob(id: String, revision: Int) {
        require(current.jobs.firstOrNull { it.id == id }?.revision == revision) { "Auftrag zuerst neu laden." }
        save(current.copy(jobs = current.jobs.filterNot { it.id == id }))
        if (_presentation.value?.id == id) _presentation.value = null
    }

    fun closePresentation() { _presentation.value = null }

    private fun save(value: StudioWorkspaceState) {
        StudioRepository.write(file, json.encodeToString(StudioWorkspaceState.serializer(), value).encodeToByteArray())
        current = value
    }
}
