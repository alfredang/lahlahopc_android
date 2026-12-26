package com.tertiaryinfotech.plannerapp.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PlannerDao {
    /** Active (non-archived) items, appointments/dated first, newest undated last. */
    @Query("SELECT * FROM planner_items WHERE NOT isArchived ORDER BY date IS NULL, date ASC, createdAt DESC")
    fun activeItems(): Flow<List<PlannerItem>>

    @Query("SELECT * FROM planner_items WHERE isArchived ORDER BY completedAt DESC")
    fun archivedItems(): Flow<List<PlannerItem>>

    /** One-off read for the workforce planner tools. */
    @Query("SELECT * FROM planner_items WHERE NOT isArchived ORDER BY date IS NULL, date ASC, createdAt DESC")
    suspend fun activeItemsOnce(): List<PlannerItem>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: PlannerItem)

    @Update
    suspend fun update(item: PlannerItem)

    @Delete
    suspend fun delete(item: PlannerItem)

    @Query("DELETE FROM planner_items WHERE isArchived")
    suspend fun clearArchive()

    @Query("DELETE FROM planner_items WHERE id = :id")
    suspend fun deleteById(id: String)

    // ---- projects -------------------------------------------------------------------------------

    @Query("SELECT * FROM projects ORDER BY createdAt ASC")
    fun projects(): Flow<List<Project>>

    @Query("SELECT * FROM projects ORDER BY createdAt ASC")
    suspend fun projectsOnce(): List<Project>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProject(project: Project)

    @Query("UPDATE projects SET name = :name WHERE id = :id")
    suspend fun renameProject(id: String, name: String)

    @Query("UPDATE planner_items SET projectId = NULL WHERE projectId = :id")
    suspend fun unassignProject(id: String)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun removeProject(id: String)

    /** Deleting a project keeps its items: they just stop belonging to a project. */
    @Transaction
    suspend fun deleteProject(id: String) {
        unassignProject(id)
        removeProject(id)
    }
}

/**
 * Version 2 adds projects: a `projects` table and a nullable `projectId` on every item.
 * Existing items are kept and start without a project.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE planner_items ADD COLUMN projectId TEXT")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS projects (id TEXT NOT NULL, name TEXT NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(id))",
        )
    }
}

@Database(entities = [PlannerItem::class, Project::class], version = 2, exportSchema = false)
abstract class PlannerDatabase : RoomDatabase() {
    abstract fun plannerDao(): PlannerDao

    companion object {
        @Volatile private var instance: PlannerDatabase? = null

        fun get(context: Context): PlannerDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    PlannerDatabase::class.java,
                    "planner.db"
                ).addMigrations(MIGRATION_1_2).build().also { instance = it }
            }
    }
}
