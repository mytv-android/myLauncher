package com.github.mytv.data.harness

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase

@Entity(tableName = "harness_endpoints")
data class EndpointEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "dialect") val dialect: String,
    @ColumnInfo(name = "base_url") val baseUrl: String,
    @ColumnInfo(name = "model") val model: String,
    @ColumnInfo(name = "reasoning") val reasoning: String,
    @ColumnInfo(name = "azure_deployment") val azureDeployment: String,
    @ColumnInfo(name = "azure_api_version") val azureApiVersion: String,
    @ColumnInfo(name = "reasoning_mapping") val reasoningMapping: String,
    @ColumnInfo(name = "secret_header") val secretHeader: String,
    @ColumnInfo(name = "secret_prefix") val secretPrefix: String,
    @ColumnInfo(name = "extra_headers") val extraHeaders: String,
    @ColumnInfo(name = "has_secret") val hasSecret: Boolean,
)

@Entity(tableName = "harness_conversations")
data class ConversationEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "endpoint_id") val endpointId: String,
    @ColumnInfo(name = "model") val model: String,
    @ColumnInfo(name = "agent") val agent: String,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Entity(tableName = "harness_messages", primaryKeys = ["conversation_id", "position"])
data class MessageEntity(
    @ColumnInfo(name = "conversation_id") val conversationId: String,
    @ColumnInfo(name = "position") val position: Long,
    @ColumnInfo(name = "role") val role: String,
    @ColumnInfo(name = "text") val text: String,
    @ColumnInfo(name = "native_json") val nativeJson: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

@Entity(tableName = "harness_events", primaryKeys = ["run_id", "seq"])
data class RunEventEntity(
    @ColumnInfo(name = "run_id") val runId: String,
    @ColumnInfo(name = "seq") val seq: Long,
    @ColumnInfo(name = "conversation_id") val conversationId: String,
    @ColumnInfo(name = "type") val type: String,
    @ColumnInfo(name = "payload") val payload: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

@Dao
interface HarnessDao {
    @Query("SELECT * FROM harness_endpoints ORDER BY name COLLATE NOCASE")
    suspend fun endpoints(): List<EndpointEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putEndpoint(entity: EndpointEntity)

    @Query("DELETE FROM harness_endpoints WHERE id = :id")
    suspend fun deleteEndpoint(id: String)

    @Query("SELECT * FROM harness_conversations ORDER BY updated_at DESC LIMIT 100")
    suspend fun conversations(): List<ConversationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putConversation(entity: ConversationEntity)

    @Query("SELECT * FROM harness_conversations WHERE id = :id")
    suspend fun conversation(id: String): ConversationEntity?

    @Query("SELECT COALESCE(MAX(position), -1) FROM harness_messages WHERE conversation_id = :conversationId")
    suspend fun lastMessagePosition(conversationId: String): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMessage(entity: MessageEntity)

    @Query("SELECT * FROM harness_messages WHERE conversation_id = :conversationId ORDER BY position LIMIT :limit")
    suspend fun messages(conversationId: String, limit: Int = 200): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putEvent(entity: RunEventEntity)

    @Query("SELECT * FROM harness_events WHERE run_id = :runId AND seq > :after ORDER BY seq")
    suspend fun events(runId: String, after: Long): List<RunEventEntity>

    @Query("DELETE FROM harness_events WHERE created_at < :before")
    suspend fun pruneEvents(before: Long)

    @Query("DELETE FROM harness_messages WHERE conversation_id = :conversationId")
    suspend fun deleteMessages(conversationId: String)

    @Query("DELETE FROM harness_conversations WHERE id = :conversationId")
    suspend fun deleteConversation(conversationId: String)
}

@Database(
    entities = [
        EndpointEntity::class, ConversationEntity::class, MessageEntity::class, RunEventEntity::class,
        HistoryEventEntity::class, PlaybackSessionEntity::class, PlaybackEventEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class HarnessDatabase : RoomDatabase() {
    abstract fun dao(): HarnessDao
    abstract fun historyPlaybackDao(): HistoryPlaybackDao

    companion object {
        @Volatile private var instance: HarnessDatabase? = null

        fun get(context: Context): HarnessDatabase = instance ?: synchronized(this) {
            instance ?: create(context).also { instance = it }
        }

        fun create(context: Context): HarnessDatabase = Room.databaseBuilder(
            context.applicationContext,
            HarnessDatabase::class.java,
            "my_harness.db",
        ).fallbackToDestructiveMigration(dropAllTables = true).build()
    }
}
