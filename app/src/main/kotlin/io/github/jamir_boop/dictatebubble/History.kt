package io.github.jamir_boop.dictatebubble

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal enum class Status { RECORDING, RECORDED, TRANSCRIBING, DONE, FAILED }

internal data class Item(
    val id: String,
    val createdAt: Long,
    val audio: String,
    val durationMs: Long,
    val status: Status = Status.RECORDED,
    val text: String = "",
    val error: String = "",
    val note: String = "",
    val networkFailure: Boolean = false,
    val autoRetries: Int = 0,
) {
    fun json() = JSONObject().put("id", id).put("createdAt", createdAt).put("audio", audio)
        .put("durationMs", durationMs).put("status", status.name).put("text", text)
        .put("error", error).put("note", note)
        .put("networkFailure", networkFailure).put("autoRetries", autoRetries)
}

internal fun itemFromJson(field: (String) -> Any?) = Item(
    field("id") as String, (field("createdAt") as Number).toLong(), field("audio") as String,
    (field("durationMs") as Number).toLong(), Status.valueOf(field("status") as String),
    field("text") as? String ?: "", field("error") as? String ?: "", field("note") as? String ?: "",
    field("networkFailure") == true, (field("autoRetries") as? Number)?.toInt() ?: 0,
)

// After a restart nothing is recording or sending, so unfinished items become failures that Retry can send.
internal fun recoveredItem(item: Item, hasAudio: () -> Boolean, recordingInterrupted: String, interrupted: String): Item? =
    when (item.status) {
        Status.RECORDING, Status.RECORDED ->
            if (hasAudio()) item.copy(status = Status.FAILED, error = recordingInterrupted) else null
        Status.TRANSCRIBING -> item.copy(status = Status.FAILED, error = interrupted)
        else -> item
    }

internal class History(private val root: File, private val onDamaged: (Exception) -> Unit) {
    private val file = File(root, "history.json")

    // Only the dictation executor reads or writes this file.
    fun read(): List<Item> {
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            List(array.length()) { index ->
                val row = array.getJSONObject(index)
                itemFromJson(row::opt)
            }
        } catch (e: Exception) {
            // A damaged or newer-format history must never block recording; keep it aside for inspection.
            file.renameTo(File(root, "history.bad.json"))
            onDamaged(e)
            emptyList()
        }
    }

    fun put(item: Item): List<Item> {
        val rows = read().filterNot { it.id == item.id }
        return save((rows + item).sortedByDescending { it.createdAt })
    }

    fun save(rows: List<Item>): List<Item> {
        val keep = rows.take(50)
        writeAtomically(file, JSONArray(keep.map(Item::json)).toString())
        rows.drop(50).forEach { audio(it).delete() }
        return keep
    }

    fun audio(item: Item) = File(root, item.audio)
}
