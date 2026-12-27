package app.nutkin.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.util.UUID

object MetaStatus {
    const val PENDING = "PENDING"   // aperçu pas encore récupéré (hors ligne, ou en attente)
    const val DONE = "DONE"
    const val FAILED = "FAILED"     // la page ne donne rien (Instagram…) : l'utilisateur complète
}

@Entity(tableName = "saves", indices = [Index(value = ["url"], unique = true), Index(value = ["uid"], unique = true)])
data class SaveEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "rowid") val id: Long = 0,
    val url: String,
    val platform: String,
    val title: String = "",
    val caption: String = "",
    val author: String = "",
    val thumbnailUrl: String? = null,
    /** Copie locale de la vignette : les liens d'image TikTok expirent. */
    val thumbnailPath: String? = null,
    val note: String = "",
    val collectionId: Long? = null,
    val placeName: String = "",
    val placeAddress: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val metaStatus: String = MetaStatus.PENDING,
    val createdAt: Long = System.currentTimeMillis(),
    /** Identifiant stable d'un appareil à l'autre (synchro) : l'id Room reste local. */
    val uid: String = UUID.randomUUID().toString(),
    /** Dernière modification (ms) : le plus récent gagne à la synchro. */
    val updatedAt: Long = System.currentTimeMillis(),
    /** Onglet « Favoris ». */
    val favorite: Boolean = false,
    /** Onglet « Fait / Cuisiné » : la recette est faite, l'adresse testée. */
    val done: Boolean = false,
    /** Musique de la vidéo (« Titre — Artiste ») ; vide pour un son original. */
    @ColumnInfo(defaultValue = "''") val music: String = "",
    /** Ce qui est dit et écrit à l'écran, avec l'heure ([app.nutkin.core.Transcript]). */
    @ColumnInfo(defaultValue = "''") val transcript: String = "",
    /** Playlists en plus de la principale, choisies à la main : uid séparés par des virgules. */
    @ColumnInfo(defaultValue = "''") val also: String = "",
) {
    val alsoUids: List<String> get() = also.split(',').filter { it.isNotEmpty() }
    val hasPlace: Boolean get() = placeName.isNotBlank()
    val onMap: Boolean get() = lat != null && lon != null
}

/** Où en est le géocodage d'un lieu enregistré. */
object PlaceEnrich {
    const val PENDING = "PENDING"   // pas encore cherché (hors ligne, ou feuille fermée trop tôt)
    const val DONE = "DONE"
    const val FAILED = "FAILED"     // Nominatim ne connaît pas ce nom : on n'insiste pas
}

/**
 * Un lieu d'une sauvegarde (une vidéo « 4 restos à Rome » en a quatre). Le premier ([position] 0) est le lieu
 * principal, recopié dans [SaveEntity.placeName]/[SaveEntity.lat]… pour l'ancien code et la recherche.
 * [category] : nom de [app.nutkin.core.PlaceCategory] ; [kind] : nom de [app.nutkin.core.PlaceKind] ;
 * [source] : nom de [app.nutkin.core.PlaceSource] ; [context] : ville ou pays du texte (oriente le géocodage).
 */
@Entity(
    tableName = "save_places",
    foreignKeys = [ForeignKey(entity = SaveEntity::class, parentColumns = ["rowid"], childColumns = ["saveId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["saveId"]), Index(value = ["uid"], unique = true)],
)
data class SavePlaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val saveId: Long,
    val uid: String = UUID.randomUUID().toString(),
    val name: String,
    val address: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val category: String = "OTHER",
    val emoji: String = "📍",
    val kind: String = "VENUE",
    val context: String = "",
    val osmId: String? = null,
    val website: String = "",
    val phone: String = "",
    val openingHours: String = "",
    val cuisine: String = "",
    val photoUrl: String? = null,
    val note: String = "",
    val position: Int = 0,
    val confidence: Float = 1f,
    val source: String = "USER",
    val enrichStatus: String = PlaceEnrich.PENDING,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val located: Boolean get() = lat != null && lon != null
    val categoryEnum: app.nutkin.core.PlaceCategory get() = app.nutkin.core.PlaceCategory.fromName(category)
    val label: String get() = categoryEnum.label
    fun toPlace() = app.nutkin.core.Place(name, address, lat, lon)
}

/** Un lieu et sa sauvegarde (pour la carte : un épingle par lieu, un tap rouvre la vidéo). */
data class PlaceWithSave(
    @Embedded val place: SavePlaceEntity,
    @Relation(parentColumn = "saveId", entityColumn = "rowid") val save: SaveEntity,
)

data class KeyCount(val key: Long?, val count: Int)

@Fts4(contentEntity = SaveEntity::class)
@Entity(tableName = "saves_fts")
data class SaveFts(
    val title: String,
    val caption: String,
    val note: String,
    val placeName: String,
)

@Entity(tableName = "collections", indices = [Index(value = ["uid"], unique = true)])
data class CollectionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val emoji: String = "📁",
    /** Clé d'une playlist proposée au départ (tri automatique) ; vide pour celles que tu crées. */
    val slug: String = "",
    val position: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val uid: String = UUID.randomUUID().toString(),
    val updatedAt: Long = System.currentTimeMillis(),
    /** Ajout automatique et conditions ([app.nutkin.core.PlaylistRules], JSON) ; vide = par défaut. */
    @ColumnInfo(defaultValue = "''") val rules: String = "",
)

/** Suppression locale à annoncer au serveur à la prochaine synchro. */
@Entity(tableName = "tombstones")
data class TombstoneEntity(
    @PrimaryKey val uid: String,
    /** "save" ou "collection". */
    val kind: String,
    val deletedAt: Long = System.currentTimeMillis(),
)

data class CollectionWithCount(val id: Long, val name: String, val emoji: String, val slug: String, val position: Int, val count: Int, val rules: String = "", val uid: String = "")

@Dao
interface SaveDao {
    @Query("SELECT * FROM saves ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<SaveEntity>>

    @Query("SELECT * FROM saves ORDER BY createdAt DESC")
    suspend fun getAll(): List<SaveEntity>

    @Query("SELECT COUNT(*) FROM saves")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM saves")
    suspend fun count(): Int

    @Query("SELECT * FROM saves WHERE rowid = :id")
    fun observe(id: Long): Flow<SaveEntity?>

    @Query("SELECT * FROM saves WHERE rowid = :id")
    suspend fun get(id: Long): SaveEntity?

    @Query("SELECT * FROM saves WHERE url = :url LIMIT 1")
    suspend fun findByUrl(url: String): SaveEntity?

    @Query(
        "SELECT * FROM saves WHERE collectionId = :collectionId " +
            "OR instr(',' || also || ',', ',' || (SELECT uid FROM collections WHERE id = :collectionId) || ',') > 0 ORDER BY createdAt DESC",
    )
    fun observeInCollection(collectionId: Long): Flow<List<SaveEntity>>

    @Query("SELECT * FROM saves WHERE lat IS NOT NULL AND lon IS NOT NULL ORDER BY createdAt DESC")
    fun observeOnMap(): Flow<List<SaveEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(save: SaveEntity): Long

    @Query("SELECT * FROM saves WHERE updatedAt > :since")
    suspend fun changedSince(since: Long): List<SaveEntity>

    @Query("SELECT * FROM saves WHERE uid = :uid LIMIT 1")
    suspend fun findByUid(uid: String): SaveEntity?

    @Query("DELETE FROM saves WHERE uid = :uid")
    suspend fun deleteByUid(uid: String)

    @Update
    suspend fun update(save: SaveEntity)

    @Query("DELETE FROM saves WHERE rowid = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE saves SET favorite = :value, updatedAt = :now WHERE rowid = :id")
    suspend fun setFavorite(id: Long, value: Boolean, now: Long = System.currentTimeMillis())

    @Query("UPDATE saves SET done = :value, updatedAt = :now WHERE rowid = :id")
    suspend fun setDone(id: Long, value: Boolean, now: Long = System.currentTimeMillis())

    @Query("SELECT * FROM saves WHERE favorite = 1 ORDER BY createdAt DESC")
    fun observeFavorites(): Flow<List<SaveEntity>>

    @Query("SELECT * FROM saves WHERE done = 1 ORDER BY createdAt DESC")
    fun observeDone(): Flow<List<SaveEntity>>

    @Query("UPDATE saves SET updatedAt = :now WHERE rowid = :id")
    suspend fun touch(id: Long, now: Long = System.currentTimeMillis())

    @Query("SELECT saves.* FROM saves JOIN saves_fts ON saves.rowid = saves_fts.rowid WHERE saves_fts MATCH :match ORDER BY saves.createdAt DESC")
    fun search(match: String): Flow<List<SaveEntity>>
}

@Dao
interface CollectionDao {
    @Query(
        "SELECT c.id AS id, c.name AS name, c.emoji AS emoji, c.slug AS slug, c.position AS position, COUNT(s.rowid) AS count, c.rules AS rules, c.uid AS uid " +
            "FROM collections c LEFT JOIN saves s ON s.collectionId = c.id OR instr(',' || s.also || ',', ',' || c.uid || ',') > 0 " +
            "GROUP BY c.id ORDER BY c.position ASC, c.id ASC",
    )
    fun observeAll(): Flow<List<CollectionWithCount>>

    @Query("SELECT * FROM collections ORDER BY position ASC, id ASC")
    suspend fun getAll(): List<CollectionEntity>

    @Query("SELECT COUNT(*) FROM collections")
    suspend fun count(): Int

    @Query("SELECT * FROM collections WHERE id = :id")
    fun observe(id: Long): Flow<CollectionEntity?>

    @Insert
    suspend fun insert(c: CollectionEntity): Long

    @Query("UPDATE collections SET name = :name, emoji = :emoji, updatedAt = :now WHERE id = :id")
    suspend fun update(id: Long, name: String, emoji: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE collections SET name = :name, emoji = :emoji, rules = :rules, updatedAt = :now WHERE id = :id")
    suspend fun update(id: Long, name: String, emoji: String, rules: String, now: Long = System.currentTimeMillis())

    @androidx.room.Update
    suspend fun replace(c: CollectionEntity)

    @Query("SELECT * FROM collections WHERE updatedAt > :since")
    suspend fun changedSince(since: Long): List<CollectionEntity>

    @Query("SELECT * FROM collections WHERE uid = :uid LIMIT 1")
    suspend fun findByUid(uid: String): CollectionEntity?

    @Query("UPDATE saves SET collectionId = NULL WHERE collectionId = (SELECT id FROM collections WHERE uid = :uid)")
    suspend fun releaseByUid(uid: String)

    @Query("DELETE FROM collections WHERE uid = :uid")
    suspend fun deleteByUid(uid: String)

    @Query("UPDATE saves SET collectionId = NULL WHERE collectionId = :id")
    suspend fun release(id: Long)

    @Query("DELETE FROM collections WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface SavePlaceDao {
    @Transaction
    @Query("SELECT p.* FROM save_places p JOIN saves s ON s.rowid = p.saveId ORDER BY s.createdAt DESC, p.position ASC")
    fun observeAll(): Flow<List<PlaceWithSave>>

    @Transaction
    @Query("SELECT p.* FROM save_places p JOIN saves s ON s.rowid = p.saveId WHERE p.lat IS NOT NULL AND p.lon IS NOT NULL ORDER BY s.createdAt DESC, p.position ASC")
    fun observeLocated(): Flow<List<PlaceWithSave>>

    @Transaction
    @Query("SELECT p.* FROM save_places p JOIN saves s ON s.rowid = p.saveId WHERE s.collectionId = :collectionId OR instr(',' || s.also || ',', ',' || (SELECT uid FROM collections WHERE id = :collectionId) || ',') > 0 ORDER BY s.createdAt DESC, p.position ASC")
    fun observeInCollection(collectionId: Long): Flow<List<PlaceWithSave>>

    @Query("SELECT * FROM save_places WHERE saveId = :saveId ORDER BY position ASC, id ASC")
    fun observeOf(saveId: Long): Flow<List<SavePlaceEntity>>

    @Query("SELECT * FROM save_places WHERE saveId = :saveId ORDER BY position ASC, id ASC")
    suspend fun getOf(saveId: Long): List<SavePlaceEntity>

    @Query("SELECT * FROM save_places ORDER BY saveId ASC, position ASC")
    suspend fun getAll(): List<SavePlaceEntity>

    @Query("SELECT * FROM save_places WHERE id = :id")
    suspend fun get(id: Long): SavePlaceEntity?

    @Query("SELECT * FROM save_places WHERE uid = :uid LIMIT 1")
    suspend fun findByUid(uid: String): SavePlaceEntity?

    @Transaction
    @Query("SELECT * FROM save_places WHERE lat BETWEEN :minLat AND :maxLat AND lon BETWEEN :minLon AND :maxLon")
    suspend fun inBox(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double): List<PlaceWithSave>

    @Insert
    suspend fun insert(p: SavePlaceEntity): Long

    @Update
    suspend fun update(p: SavePlaceEntity)

    @Query("DELETE FROM save_places WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM save_places WHERE saveId = :saveId")
    suspend fun deleteOf(saveId: Long)

    @Query("SELECT saveId AS `key`, COUNT(*) AS count FROM save_places GROUP BY saveId")
    fun observeCountsBySave(): Flow<List<KeyCount>>

    @Query("SELECT s.collectionId AS `key`, COUNT(p.id) AS count FROM save_places p JOIN saves s ON s.rowid = p.saveId GROUP BY s.collectionId")
    fun observeCountsByCollection(): Flow<List<KeyCount>>

    @Query("SELECT COUNT(*) FROM save_places")
    fun observeCount(): Flow<Int>
}

@Dao
interface TombstoneDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(t: TombstoneEntity)

    @Query("SELECT * FROM tombstones")
    suspend fun getAll(): List<TombstoneEntity>

    @Query("SELECT * FROM tombstones WHERE uid = :uid")
    suspend fun find(uid: String): TombstoneEntity?

    @Query("DELETE FROM tombstones WHERE uid IN (:uids)")
    suspend fun delete(uids: List<String>)
}

@Database(
    entities = [SaveEntity::class, SaveFts::class, CollectionEntity::class, TombstoneEntity::class, SavePlaceEntity::class],
    version = 6,
    exportSchema = true,
)
abstract class NutkinDb : RoomDatabase() {
    abstract fun saves(): SaveDao
    abstract fun collections(): CollectionDao
    abstract fun tombstones(): TombstoneDao
    abstract fun places(): SavePlaceDao

    companion object {
        fun build(context: Context): NutkinDb =
            Room.databaseBuilder(context, NutkinDb::class.java, "nutkin.db")
                .addMigrations(MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .fallbackToDestructiveMigration().build()

        /** v6 : musique, paroles de la vidéo et rangement dans plusieurs playlists. */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE saves ADD COLUMN music TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE saves ADD COLUMN transcript TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE saves ADD COLUMN also TEXT NOT NULL DEFAULT ''")
            }
        }

        /** v5 : ajout automatique et conditions de chaque playlist. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE collections ADD COLUMN rules TEXT NOT NULL DEFAULT ''")
            }
        }

        /** v4 : favoris, « fait », table des lieux ; le lieu unique de chaque sauvegarde devient son premier lieu. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE saves ADD COLUMN favorite INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE saves ADD COLUMN done INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `save_places` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `saveId` INTEGER NOT NULL, " +
                        "`uid` TEXT NOT NULL, `name` TEXT NOT NULL, `address` TEXT NOT NULL, `lat` REAL, `lon` REAL, `category` TEXT NOT NULL, " +
                        "`emoji` TEXT NOT NULL, `kind` TEXT NOT NULL, `context` TEXT NOT NULL, `osmId` TEXT, `website` TEXT NOT NULL, " +
                        "`phone` TEXT NOT NULL, `openingHours` TEXT NOT NULL, `cuisine` TEXT NOT NULL, `photoUrl` TEXT, `note` TEXT NOT NULL, " +
                        "`position` INTEGER NOT NULL, `confidence` REAL NOT NULL, `source` TEXT NOT NULL, `enrichStatus` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`saveId`) REFERENCES `saves`(`rowid`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_save_places_saveId` ON `save_places` (`saveId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_save_places_uid` ON `save_places` (`uid`)")
                db.execSQL(
                    "INSERT INTO save_places (saveId, uid, name, address, lat, lon, category, emoji, kind, context, osmId, website, phone, " +
                        "openingHours, cuisine, photoUrl, note, position, confidence, source, enrichStatus, createdAt, updatedAt) " +
                        "SELECT rowid, uid || '-p0', placeName, placeAddress, lat, lon, 'OTHER', '📍', 'VENUE', '', NULL, '', '', '', '', NULL, '', 0, 1.0, 'USER', " +
                        "CASE WHEN lat IS NULL OR lon IS NULL THEN 'PENDING' ELSE 'DONE' END, createdAt, updatedAt FROM saves WHERE placeName != ''",
                )
            }
        }
    }
}
