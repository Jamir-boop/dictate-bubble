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
) {
    fun json() = JSONObject().put("id", id).put("createdAt", createdAt).put("audio", audio)
        .put("durationMs", durationMs).put("status", status.name).put("text", text)
        .put("error", error).put("note", note)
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
                Item(row.getString("id"), row.getLong("createdAt"), row.getString("audio"), row.getLong("durationMs"),
                    Status.valueOf(row.getString("status")), row.optString("text"), row.optString("error"), row.optString("note"))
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
