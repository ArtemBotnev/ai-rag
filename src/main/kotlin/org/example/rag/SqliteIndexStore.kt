package org.example.rag

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.time.Instant

class SqliteIndexStore(
    sqlitePath: Path,
) : AutoCloseable {
    private val connection: Connection = DriverManager.getConnection("jdbc:sqlite:${sqlitePath.toAbsolutePath()}")

    init {
        connection.createStatement().use { statement ->
            statement.execute(
                """
                create table if not exists chunks (
                    id integer primary key autoincrement,
                    strategy text not null,
                    chunk_id text not null,
                    source text not null,
                    title text not null,
                    file_path text not null,
                    section text not null,
                    content_type text not null,
                    start_offset integer not null,
                    end_offset integer not null,
                    token_count integer not null,
                    char_count integer not null,
                    embedding_blob blob not null,
                    text_content text not null,
                    created_at text not null
                )
                """.trimIndent()
            )
            statement.execute("create index if not exists idx_chunks_strategy on chunks(strategy)")
            statement.execute("create index if not exists idx_chunks_file_path on chunks(file_path)")
        }
    }

    fun replaceStrategy(strategy: ChunkingStrategy, chunks: List<Chunk>) {
        connection.autoCommit = false
        try {
            connection.prepareStatement("delete from chunks where strategy = ?").use { delete ->
                delete.setString(1, strategy.name)
                delete.executeUpdate()
            }
            connection.prepareStatement(
                """
                insert into chunks (
                    strategy, chunk_id, source, title, file_path, section, content_type,
                    start_offset, end_offset, token_count, char_count, embedding_blob, text_content, created_at
                ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            ).use { insert ->
                chunks.forEach { chunk ->
                    insert.setString(1, chunk.strategy.name)
                    insert.setString(2, chunk.chunkId)
                    insert.setString(3, chunk.source)
                    insert.setString(4, chunk.title)
                    insert.setString(5, chunk.filePath)
                    insert.setString(6, chunk.section)
                    insert.setString(7, chunk.contentType.name)
                    insert.setInt(8, chunk.startOffset)
                    insert.setInt(9, chunk.endOffset)
                    insert.setInt(10, chunk.tokenCount)
                    insert.setInt(11, chunk.charCount)
                    insert.setBytes(12, encodeEmbedding(chunk.embedding))
                    insert.setString(13, chunk.text)
                    insert.setString(14, Instant.now().toString())
                    insert.addBatch()
                }
                insert.executeBatch()
            }
            connection.commit()
        } catch (ex: Exception) {
            connection.rollback()
            throw ex
        } finally {
            connection.autoCommit = true
        }
    }

    override fun close() {
        connection.close()
    }

    private fun encodeEmbedding(embedding: List<Double>): ByteArray {
        val buffer = ByteBuffer.allocate(embedding.size * Float.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
        embedding.forEach { value ->
            buffer.putFloat(value.toFloat())
        }
        return buffer.array()
    }
}
