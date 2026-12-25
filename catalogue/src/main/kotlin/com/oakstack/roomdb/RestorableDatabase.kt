package com.oakstack.roomdb

import android.content.Context
import android.database.SQLException
import androidx.room3.RoomDatabase
import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Why a file was refused. The data of the user is untouched. */
public sealed class RestoreException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    public class NotABackup(cause: Throwable? = null) : RestoreException("This file is not a backup of this app", cause)
    public class Damaged(details: String, cause: Throwable? = null) : RestoreException("The backup is damaged: $details", cause)
    public class FromNewerApp(public val version: Int) :
        RestoreException("The backup was made by a newer version of the app (database version $version)")
}

/**
 * A Room database that can be exchanged for a backup while the app is running.
 *
 * Room itself has no way to do this: a [RoomDatabase] is bound to its open file. This class owns the
 * instance, hands it out for the length of one call, and puts a new one in its place after a restore.
 * A [Flow] from [observe] goes on with the restored data.
 *
 * It knows nothing about the tables, so it works with any database.
 *
 * @param builder makes the builder of the database for a file, with migrations and everything else but the driver.
 */
public class RestorableDatabase<T : RoomDatabase>(
    context: Context,
    fileName: String,
    private val builder: (path: String) -> RoomDatabase.Builder<T>,
) {
    private val file = context.getDatabasePath(fileName)
    private val cacheDir = context.cacheDir
    private val driver = BundledSQLiteDriver()
    private val gate = Gate()
    private val restoring = Mutex()

    // Room opens the file with the first query, not here.
    private val current = MutableStateFlow(open(file))

    /** The database is only valid inside of [block]. */
    public suspend fun <R> use(block: suspend (T) -> R): R = gate.inside { hidingTimeouts { block(current.value) } }

    /** Runs the query now, after every change of one of the tables, and after a restore. */
    @OptIn(ExperimentalCoroutinesApi::class)
    public fun <R> observe(vararg tables: String, query: suspend (T) -> R): Flow<R> =
        channelFlow {
            hidingTimeouts { current.flatMapLatest { use { it.invalidationTracker.createFlow(*tables) } }.collect(::send) }
        }
            .buffer(Channel.RENDEZVOUS)
            .map { use(query) }
            .distinctUntilChanged()

    /**
     * Writes a complete copy as one SQLite file and leaves [output] open.
     *
     * Copying the database file would lose data: the newest changes are in a second file, the
     * write-ahead log. `VACUUM INTO` gives the state of one moment. Writers wait until it is done.
     */
    public suspend fun backup(output: OutputStream): Unit = withContext(Dispatchers.IO) {
        val copy = File.createTempFile("backup", ".db", cacheDir)
        try {
            use { database ->
                database.useWriterConnection { connection ->
                    connection.usePrepared("VACUUM INTO ?") { statement ->
                        statement.bindText(1, copy.path)
                        statement.step()
                    }
                }
            }
            copy.inputStream().use { it.copyCancellable(output) }
        } finally {
            copy.delete()
        }
    }

    /**
     * Replaces everything with the content of a backup, which may be from an older version of the app.
     *
     * The file is checked and migrated beside the database first, and the app can go on working during that
     * time. Only a file that has passed takes its place, in one step: whatever goes wrong before, the old
     * data is still there.
     *
     * @throws RestoreException if the file is refused
     * @throws IOException if it cannot be read, or another process keeps the database busy
     */
    public suspend fun restore(input: InputStream): Unit = withContext(Dispatchers.IO) {
        restoring.withLock {
            val candidate = File(file.path + "-restore")
            val blank = File(file.path + "-blank")
            try {
                candidate.deleteDatabase()
                blank.deleteDatabase()
                file.parentFile?.mkdirs()
                candidate.outputStream().use {
                    input.copyCancellable(it)
                    it.fd.sync()
                }
                check(candidate, against = blank)
                gate.alone { withContext(NonCancellable) { replaceWith(candidate) } }
            } finally {
                candidate.deleteDatabase()
                blank.deleteDatabase()
            }
        }
    }

    public suspend fun close(): Unit = gate.alone { current.value.close() }

    private suspend fun check(candidate: File, against: File) {
        val (newestVersion, ownCode) = openOnce(against) { it.version() to it.triggersAndViews() }

        val header = candidate.inputStream().use { it.readNBytesCompat(MAGIC.size) }
        if (!header.contentEquals(MAGIC)) throw RestoreException.NotABackup()

        val version = try {
            candidate.read { connection ->
                val problems = connection.strings("PRAGMA integrity_check(5)")
                if (problems != listOf("ok")) throw RestoreException.Damaged(problems.joinToString("; "))
                connection.version()
            }
        } catch (e: SQLException) {
            throw RestoreException.Damaged(e.message.orEmpty(), e)
        }
        if (version > newestVersion) throw RestoreException.FromNewerApp(version)
        // Room would take a database without a version for a new one and create empty tables in it.
        if (version < 1) throw RestoreException.NotABackup()

        // Room migrates it and compares the tables with the ones the app expects.
        val code = try {
            openOnce(candidate) { it.triggersAndViews() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            throw RestoreException.NotABackup(e)
        } catch (e: SQLException) {
            throw RestoreException.NotABackup(e)
        }
        // Room does not look at triggers. One that came with the file would run with every later write of the app.
        if (code != ownCode) throw RestoreException.NotABackup()

        val broken = candidate.read { it.strings("PRAGMA foreign_key_check") }
        if (broken.isNotEmpty()) throw RestoreException.Damaged("${broken.size} rows refer to something that is missing")
    }

    private suspend fun replaceWith(candidate: File) {
        val old = current.value
        try {
            emptyLog(old)
            old.close()
            // A log that stays behind would be played into the new file and destroy it.
            file.sideFiles().forEach(File::delete)
            Files.move(candidate.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            old.close()
            current.value = open(file)
        }
    }

    /** Brings the write-ahead log into the main file, so that the old data is complete until the very last moment. */
    private suspend fun emptyLog(database: T) {
        val busy = try {
            database.useWriterConnection { connection ->
                connection.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { it.step() && it.getLong(0) != 0L }
            }
        } catch (_: SQLException) {
            return // The old file cannot be read. That may be the very reason for the restore.
        } catch (_: IllegalStateException) {
            return // Room refuses to open it, for example after an older version of the app was installed.
        }
        if (busy) throw IOException("Another process uses the database")
    }

    private fun open(file: File): T = builder(file.path).setDriver(driver).build()

    private suspend fun <R> openOnce(file: File, block: suspend (SQLiteConnection) -> R): R {
        val database = open(file)
        try {
            hidingTimeouts { database.useReaderConnection { } } // creates or migrates it
        } finally {
            database.close()
        }
        return file.read(block)
    }

    private suspend fun <R> File.read(block: suspend (SQLiteConnection) -> R): R {
        val connection = driver.open(path)
        return try {
            block(connection)
        } finally {
            connection.close()
        }
    }

    private companion object {
        val MAGIC = "SQLite format 3\u0000".toByteArray()
    }
}

/**
 * When a `withTimeout` of the caller runs out while Room 3.0.3 waits for a connection, Room takes it for a
 * timeout of its own and tries again, in a cancelled coroutine and for ever. After that nobody gets a
 * connection any more. So [block] runs in a coroutine that is cancelled without saying why.
 * Not needed any more with Room 3.1.
 */
private suspend fun <R> hidingTimeouts(block: suspend () -> R): R {
    val work = CoroutineScope(currentCoroutineContext().minusKey(Job)).async { block() }
    try {
        return work.await()
    } finally {
        withContext(NonCancellable) { work.cancelAndJoin() }
    }
}

private fun SQLiteConnection.version(): Int = strings("PRAGMA user_version").single().toInt()

private fun SQLiteConnection.triggersAndViews(): List<String> =
    strings("SELECT type || ' ' || name || ' ' || sql FROM sqlite_master WHERE type IN ('trigger', 'view') ORDER BY 1")

/** The first column of all rows. */
private fun SQLiteConnection.strings(sql: String): List<String> = prepare(sql).use { statement ->
    buildList { while (statement.step()) add(statement.getText(0)) }
}

private fun File.sideFiles() = listOf("-wal", "-shm", "-journal").map { File(path + it) }

/** For the temporary files only. Next to the real database Room's lock file has to stay. */
private fun File.deleteDatabase() {
    sideFiles().forEach(File::delete)
    File("$path.lck").delete()
    delete()
}

/** `readNBytes` needs Android 13. */
private fun InputStream.readNBytesCompat(count: Int): ByteArray {
    val bytes = ByteArray(count)
    var read = 0
    while (read < count) {
        val more = read(bytes, read, count - read)
        if (more < 0) return bytes.copyOf(read)
        read += more
    }
    return bytes
}

private suspend fun InputStream.copyCancellable(output: OutputStream) {
    val buffer = ByteArray(64 * 1024)
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = read(buffer)
        if (count < 0) return
        output.write(buffer, 0, count)
    }
}
