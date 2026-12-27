package bk.launcher.lauso

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process

/** Read-only snapshots for the app and the system Launcher. All writes stay in the repository. */
class ConfigurationProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        if (method != ConfigurationContract.METHOD_READ_SNAPSHOT) return Bundle.EMPTY
        val app = context ?: return error("configuration_unavailable")
        val uid = Binder.getCallingUid()
        val allowed = uid == Process.myUid() || uid == 0 || uid == 2000
            || app.packageManager.getPackagesForUid(uid)?.contains("com.android.launcher") == true
        if (!allowed) throw SecurityException("Caller cannot read Launcher configuration")

        return try {
            val snapshot = ConfigurationRepository.read(app)
            Bundle().apply {
                putString(ConfigurationContract.BUNDLE_CONFIG_JSON, ModuleConfigCodec.encode(snapshot))
            }
        } catch (failure: Exception) {
            // A failed read never masquerades as a valid empty/default configuration.
            error(when (failure) {
                is IllegalArgumentException -> "invalid_configuration"
                is IllegalStateException -> "configuration_io_wrong_thread"
                else -> "configuration_read_failed"
            })
        }
    }

    private fun error(code: String): Bundle = Bundle().apply { putString("error", code) }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? =
        throw UnsupportedOperationException("Use read_snapshot")

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw SecurityException("Configuration provider is read-only")

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw SecurityException("Configuration provider is read-only")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw SecurityException("Configuration provider is read-only")

    override fun getType(uri: Uri): String? = null
}
