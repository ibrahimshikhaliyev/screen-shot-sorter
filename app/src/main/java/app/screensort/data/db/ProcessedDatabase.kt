package app.screensort.data.db

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

object Outcome {
    /** Moved into its app folder. */
    const val SORTED = "SORTED"

    /** The app is on the excluded list; the file was left where it was. */
    const val EXCLUDED = "EXCLUDED"

    /** Moving failed. Live sorting won't retry it; "Sort existing screenshots" will. */
    const val FAILED = "FAILED"

    /**
     * Was already in an app folder when first seen (e.g. put there by hand). Recorded so that
     * changing the base folder later doesn't move it again.
     */
    const val IN_APP_FOLDER = "IN_APP_FOLDER"
}

/**
 * One screenshot ScreenSort has dealt with. The MediaStore ID is the key, so a moved file isn't
 * processed again when the move itself fires the ContentObserver. A MediaStore update keeps the
 * ID; the copy fallback creates a new one, and that new ID is what gets stored.
 */
@Entity(tableName = "processed", indices = [Index("outcome", "processedAtMs")])
data class ProcessedEntity(
    @PrimaryKey val mediaId: Long,
    val volumeName: String,
    val displayName: String,
    val originalPath: String,
    val newPath: String?,
    /** App name after renames, e.g. "WhatsApp" (the album folder is [newPath]). */
    val appName: String?,
    val packageName: String?,
    /** [app.screensort.detection.DetectionMethod] name. */
    val method: String,
    val outcome: String,
    val note: String?,
    val takenAtMs: Long,
    val processedAtMs: Long,
    /**
     * Album folder the user picked from the album list, e.g. "Recipes". Null when it was sorted
     * by app. A picked album keeps its name when the album-name pattern changes; only the base
     * folder applies to it.
     */
    val album: String? = null,
) {
    val contentUri: Uri get() = MediaStore.Images.Media.getContentUri(volumeName, mediaId)
}

@Dao
interface ProcessedDao {
    @Query("SELECT mediaId FROM processed")
    suspend fun allIds(): List<Long>

    @Query("SELECT EXISTS(SELECT 1 FROM processed WHERE mediaId = :mediaId)")
    suspend fun isProcessed(mediaId: Long): Boolean

    /** Everything except failures, which "Sort existing" retries. */
    @Query("SELECT mediaId FROM processed WHERE outcome != 'FAILED'")
    suspend fun settledIds(): List<Long>

    @Upsert
    suspend fun upsert(item: ProcessedEntity)

    @Query("DELETE FROM processed WHERE mediaId = :mediaId")
    suspend fun delete(mediaId: Long)

    @Query("SELECT * FROM processed WHERE outcome = 'SORTED' ORDER BY processedAtMs DESC LIMIT :limit")
    fun recentSorted(limit: Int): Flow<List<ProcessedEntity>>

    @Query("SELECT * FROM processed WHERE outcome = 'SORTED'")
    suspend fun allSorted(): List<ProcessedEntity>

    @Query("SELECT * FROM processed WHERE outcome = 'SORTED'")
    fun allSortedFlow(): Flow<List<ProcessedEntity>>
}

@Database(entities = [ProcessedEntity::class], version = 2, exportSchema = false)
abstract class ProcessedDatabase : RoomDatabase() {
    abstract fun processedDao(): ProcessedDao

    companion object {
        /** v2: [ProcessedEntity.album]. Kept as a real migration so history survives the update. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE processed ADD COLUMN album TEXT")
            }
        }

        fun create(context: Context): ProcessedDatabase =
            Room.databaseBuilder(context, ProcessedDatabase::class.java, "screensort.db")
                .addMigrations(MIGRATION_1_2)
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}
