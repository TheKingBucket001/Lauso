package bk.launcher.lauso

import android.content.Context
import android.os.Looper
import android.util.AtomicFile
import android.util.Log
import androidx.core.net.toUri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class StaleConfigurationException(val expectedRevision: Long, val actualRevision: Long) :
    IllegalStateException("Configuration revision changed: expected $expectedRevision, actual $actualRevision")

class ConfigurationWriteBlockedException : IOException("Read and confirm the stored configuration before writing")

class ConfigurationMigrationRequiredException : IOException("Previous configuration confirmed; explicit migration retry required")

class ConfigurationCommitUnconfirmedException(
    val expectedRevision: Long,
    val targetRevision: Long,
    cause: Throwable,
) : IOException("Configuration commit was not confirmed; read storage before any further write", cause)

/** The only writer. All access, including the one-time schema migration, runs on a worker. */
object ConfigurationRepository {
    private const val TAG = "LauSo.Configuration"
    private val lock = Any()
    private val snapshots = MutableStateFlow<ModuleConfig?>(null)
    private val confirmedListeners = CopyOnWriteArrayList<(ModuleConfig) -> Unit>()
    val current: StateFlow<ModuleConfig?> = snapshots.asStateFlow()
    private val blocked = MutableStateFlow(false)
    val writeBlocked: StateFlow<Boolean> = blocked.asStateFlow()
    val isWriteBlocked: Boolean get() = blocked.value

    @Volatile var migrationRetryRequired = false
        private set
    private var application: Context? = null
    private var storage: AtomicFile? = null
    private var hasStoredConfiguration = false
    private var updating = false
    private var pendingCommit = false
    private var notificationPending = false

    /** Listeners only enqueue delivery; they must not do IO or call the repository inline. */
    internal fun addConfirmedSnapshotListener(listener: (ModuleConfig) -> Unit) {
        synchronized(lock) {
            if (!confirmedListeners.addIfAbsent(listener)) return
            snapshots.value?.let { notifyConfirmed(listener, it) }
        }
    }

    fun read(context: Context): ModuleConfig = access(context) { file ->
        readLocked(file, allowMigration = !pendingCommit && !migrationRetryRequired)
    }

    /** A writer's preflight cannot silently turn an uncertain commit into a recovery read. */
    fun readForUpdate(context: Context): ModuleConfig = access(context) { file ->
        if (blocked.value) throw ConfigurationWriteBlockedException()
        readLocked(file, allowMigration = true)
    }

    /** Only an explicit user recovery action calls this; ordinary reads never retry an uncertain migration. */
    fun retryMigration(context: Context): ModuleConfig = access(context) { file ->
        check(migrationRetryRequired) { "No confirmed schema 1 migration is awaiting retry" }
        pendingCommit = false
        migrationRetryRequired = false
        readLocked(file, allowMigration = true)
    }

    fun update(
        context: Context,
        expectedRevision: Long,
        transform: (ModuleConfig) -> ModuleConfig,
    ): ModuleConfig = access(context) { file ->
        if (blocked.value) throw ConfigurationWriteBlockedException()
        check(!updating) { "Nested configuration updates are not supported" }
        updating = true
        try {
            val previous = readLocked(file, allowMigration = true)
            if (previous.revision != expectedRevision) {
                throw StaleConfigurationException(expectedRevision, previous.revision)
            }
            val next = transform(previous).withRevision(Math.addExact(previous.revision, 1L))
            val encoded = ModuleConfigCodec.encode(next).toByteArray(Charsets.UTF_8)
            val validated = ModuleConfigCodec.decode(decodeUtf8(encoded))
            commitLocked(file, previous.revision, validated, encoded)
        } finally {
            updating = false
        }
    }

    private inline fun <T> access(context: Context, action: (AtomicFile) -> T): T {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Configuration IO must run off the main thread" }
        var notify = false
        try {
            return synchronized(lock) {
                try {
                    action(fileLocked(context))
                } finally {
                    notify = notificationPending
                    notificationPending = false
                }
            }
        } finally {
            // A migration can commit before a following stale update is rejected.
            if (notify) notifyCommitted()
        }
    }

    private fun notifyCommitted() {
        try {
            application!!.contentResolver.notifyChange(ConfigurationContract.SNAPSHOT_URI.toUri(), null)
        } catch (failure: RuntimeException) {
            Log.w(TAG, "Configuration committed but observer notification failed", failure)
        }
    }

    private fun fileLocked(context: Context): AtomicFile {
        storage?.let { return it }
        val app = requireNotNull(context.applicationContext) { "Application context is required" }
        return AtomicFile(File(app.noBackupFilesDir, "config/module-v1.json")).also {
            application = app
            storage = it
        }
    }

    private fun readLocked(file: AtomicFile, allowMigration: Boolean): ModuleConfig {
        try {
            val bytes = try {
                readBytes(file)
            } catch (missing: FileNotFoundException) {
                val base = file.baseFile
                if (hasStoredConfiguration || pendingCommit || migrationRetryRequired || base.exists()
                    || File(base.path + ".bak").exists() || File(base.path + ".new").exists()) throw missing
                return publish(ModuleConfig.defaults())
            }
            hasStoredConfiguration = true
            val text = decodeUtf8(bytes)
            return when (ModuleConfigCodec.storageSchemaVersion(text)) {
                ConfigurationContract.SCHEMA_VERSION -> {
                    val decoded = ModuleConfigCodec.decode(text)
                    if (pendingCommit) notificationPending = true
                    pendingCommit = false
                    migrationRetryRequired = false
                    publish(decoded)
                }
                1 -> {
                    val previous = ModuleConfigCodec.decodeVersion1ForMigration(text)
                    if (!allowMigration) {
                        migrationRetryRequired = true
                        throw ConfigurationMigrationRequiredException()
                    }
                    val next = previous.withRevision(Math.addExact(previous.revision, 1L))
                    val encoded = ModuleConfigCodec.encode(next).toByteArray(Charsets.UTF_8)
                    val validated = ModuleConfigCodec.decode(decodeUtf8(encoded))
                    archiveVersion1(file.baseFile, previous.revision, bytes)
                    commitLocked(file, previous.revision, validated, encoded)
                }
                else -> error("Unsupported configuration schema")
            }
        } catch (failure: Exception) {
            blocked.value = true
            throw failure
        }
    }

    private fun publish(value: ModuleConfig): ModuleConfig {
        snapshots.value = value
        blocked.value = false
        confirmedListeners.forEach { notifyConfirmed(it, value) }
        return value
    }

    private fun notifyConfirmed(listener: (ModuleConfig) -> Unit, snapshot: ModuleConfig) {
        try {
            listener(snapshot)
        } catch (failure: Throwable) {
            // Delivery cannot turn a confirmed local write into an apparent storage failure.
            try {
                Log.w(TAG, "Confirmed snapshot listener failed:${failure.javaClass.simpleName}")
            } catch (_: Throwable) {
                // Diagnostic failure cannot alter the confirmed local storage result either.
            }
        }
    }

    private fun commitLocked(file: AtomicFile, previousRevision: Long, next: ModuleConfig, encoded: ByteArray): ModuleConfig {
        try {
            writeAtomic(file, encoded)
        } catch (failure: AtomicCommitUnconfirmed) {
            hasStoredConfiguration = true
            pendingCommit = true
            blocked.value = true
            throw ConfigurationCommitUnconfirmedException(previousRevision, next.revision, failure)
        } catch (failure: Exception) {
            blocked.value = true
            throw failure
        }
        hasStoredConfiguration = true
        pendingCommit = false
        migrationRetryRequired = false
        notificationPending = true
        return publish(next)
    }

    /** A content-addressed historical artifact, never scanned as a replacement for the active file. */
    private fun archiveVersion1(base: File, revision: Long, bytes: ByteArray) {
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val archive = AtomicFile(File(base.parentFile, "migration-v1-r$revision-$hash.json"))
        val archiveBase = archive.baseFile
        if (archiveBase.exists() || File(archiveBase.path + ".bak").exists()) {
            if (!readBytes(archive).contentEquals(bytes)) throw IOException("Migration archive differs from the source")
        } else {
            writeAtomic(archive, bytes)
        }
    }

    private fun readBytes(file: AtomicFile): ByteArray = file.openRead().use { input ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer, 0, minOf(buffer.size, ConfigurationContract.MAX_CONFIG_BYTES - output.size() + 1))
            if (count < 0) break
            if (output.size() + count > ConfigurationContract.MAX_CONFIG_BYTES) throw IOException("Configuration exceeds 128 KiB")
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    }

    private fun decodeUtf8(bytes: ByteArray): String = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes)).toString()

    private class AtomicCommitUnconfirmed(cause: Throwable) : IOException("Atomic commit outcome is unknown", cause)

    private fun writeAtomic(file: AtomicFile, bytes: ByteArray) {
        var stream: FileOutputStream? = null
        var finishing = false
        try {
            stream = file.startWrite()
            stream.write(bytes)
            stream.fd.sync()
            finishing = true
            file.finishWrite(stream)
            stream = null
            if (!readBytes(file).contentEquals(bytes)) throw IOException("Atomic configuration commit was not confirmed")
        } catch (failure: Exception) {
            if (finishing) {
                try { stream?.close() } catch (closeFailure: Exception) { failure.addSuppressed(closeFailure) }
                throw AtomicCommitUnconfirmed(failure)
            }
            if (stream != null) {
                try { file.failWrite(stream) }
                catch (rollbackFailure: Exception) {
                    failure.addSuppressed(rollbackFailure)
                    throw AtomicCommitUnconfirmed(failure)
                }
            }
            throw failure
        }
    }
}
