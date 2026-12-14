package com.notulensi.ai.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface NotulensiDao {
    @Query(
        """SELECT * FROM notulensi WHERE :q = '' OR title LIKE '%' || :q || '%' OR summary LIKE '%' || :q || '%'
           OR id IN (SELECT notulensiId FROM segments WHERE text LIKE '%' || :q || '%')
           ORDER BY createdAt DESC"""
    )
    fun search(q: String): Flow<List<Notulensi>>

    @Query("SELECT * FROM notulensi WHERE id = :id")
    fun observe(id: Long): Flow<Notulensi?>

    @Query("SELECT * FROM notulensi WHERE id = :id")
    suspend fun get(id: Long): Notulensi?

    @Insert
    suspend fun insert(n: Notulensi): Long

    @Update
    suspend fun update(n: Notulensi)

    @Query("UPDATE notulensi SET title = :title WHERE id = :id")
    suspend fun updateTitle(id: Long, title: String)

    @Query("UPDATE notulensi SET summary = :summary WHERE id = :id")
    suspend fun updateSummary(id: Long, summary: String)

    @Query("UPDATE notulensi SET status = :status, error = :error WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String, error: String = "")

    @Query("DELETE FROM notulensi WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM segments WHERE notulensiId = :id ORDER BY startMs")
    fun observeSegments(id: Long): Flow<List<Segment>>

    @Query("SELECT * FROM segments WHERE notulensiId = :id ORDER BY startMs")
    suspend fun getSegments(id: Long): List<Segment>

    @Insert
    suspend fun insertSegments(list: List<Segment>)

    @Query("DELETE FROM segments WHERE notulensiId = :id")
    suspend fun deleteSegments(id: Long)

    @Query("UPDATE segments SET text = :text WHERE id = :segmentId")
    suspend fun updateSegmentText(segmentId: Long, text: String)

    @Query("UPDATE notulensi SET status = 'FAILED', error = 'Proses terhenti (aplikasi ditutup)' WHERE status IN ('TRANSCRIBING','SUMMARIZING')")
    suspend fun failInterrupted()
}

@Database(entities = [Notulensi::class, Segment::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): NotulensiDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "notulensi.db").build()
    }
}
