package com.notulensi.ai.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

object Status {
    const val RECORDED = "RECORDED"        // audio ada, belum ditranskripsi
    const val TRANSCRIBING = "TRANSCRIBING"
    const val TRANSCRIBED = "TRANSCRIBED"
    const val SUMMARIZING = "SUMMARIZING"
    const val FAILED = "FAILED"
}

@Entity(tableName = "notulensi")
data class Notulensi(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAt: Long,
    val durationMs: Long,
    val audioPath: String,
    val summary: String = "",
    val status: String = Status.RECORDED,
    /** "Online" / "Offline" — mesin yang dipakai untuk transkripsi. */
    val engine: String = "",
    val error: String = ""
)

@Entity(
    tableName = "segments",
    foreignKeys = [ForeignKey(
        entity = Notulensi::class,
        parentColumns = ["id"],
        childColumns = ["notulensiId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("notulensiId")]
)
data class Segment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "notulensiId") val notulensiId: Long,
    val startMs: Long,
    val endMs: Long,
    val speaker: String? = null,
    val text: String
)
