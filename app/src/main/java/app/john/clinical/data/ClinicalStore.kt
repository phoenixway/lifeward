package app.john.clinical.data

import app.john.clinical.model.Workspace
import app.john.clinical.model.JournalIndex
import app.john.clinical.model.validateBlocks

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

internal object WorkspaceCodec {
    private val gson = Gson()
    fun encode(workspace: Workspace): String = gson.toJson(workspace)
    fun decode(payload: String): Workspace = requireNotNull(gson.fromJson(payload, Workspace::class.java)).also {
        JournalIndex(it).validate()
        it.journalEntries.forEach { entry -> entry.validateBlocks() }
    }
}

private class ClinicalStore(context: Context) : SQLiteOpenHelper(context, "clinical.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE workspace (part INTEGER PRIMARY KEY, payload BLOB NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Unsupported schema migration: ${oldVersion} to ${newVersion}")
    }

    fun load(): Workspace = readableDatabase.query(
        "workspace", arrayOf("payload"), null, null, null, null, "part ASC",
    ).use { cursor ->
        if (!cursor.moveToFirst()) return@use Workspace()
        val snapshot = ByteArrayOutputStream()
        do {
            snapshot.write(cursor.getBlob(0))
        } while (cursor.moveToNext())
        WorkspaceCodec.decode(snapshot.toString(Charsets.UTF_8.name()))
    }

    fun save(workspace: Workspace) {
        val snapshot = WorkspaceCodec.encode(workspace).toByteArray(Charsets.UTF_8)
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("workspace", null, null)
            // Bound the row size so Android's CursorWindow can read long cases.
            val partSize = 64 * 1024
            for ((part, start) in snapshot.indices.step(partSize).withIndex()) {
                val values = ContentValues().apply {
                    put("part", part)
                    put("payload", snapshot.copyOfRange(start, minOf(start + partSize, snapshot.size)))
                }
                db.insertOrThrow("workspace", null, values)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}

data class WorkspaceUi(
    val workspace: Workspace? = null,
    val loading: Boolean = true,
    val message: String? = null,
    val transferInProgress: Boolean = false,
    val pendingImport: Workspace? = null,
    val restoreCount: Int = 0,
)

class ClinicalViewModel(application: Application) : AndroidViewModel(application) {
    private val store = ClinicalStore(application)
    private val resolver = application.contentResolver
    private val lock = Mutex()
    private val mutableUi = MutableStateFlow(WorkspaceUi())
    val ui = mutableUi.asStateFlow()

    init { load() }

    fun load() {
        viewModelScope.launch {
            lock.withLock {
                mutableUi.value = WorkspaceUi()
                mutableUi.value = try {
                    WorkspaceUi(withContext(Dispatchers.IO) { store.load() }, loading = false)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    WorkspaceUi(loading = false, message = "Не вдалося відкрити локальні дані.")
                }
            }
        }
    }

    fun change(update: (Workspace) -> Workspace, onSaved: () -> Unit = {}) {
        if (mutableUi.value.transferInProgress || mutableUi.value.pendingImport != null) return
        viewModelScope.launch {
            lock.withLock {
                val current = mutableUi.value.workspace ?: return@withLock
                try {
                    val next = update(current)
                    if (next != current) withContext(Dispatchers.IO) { store.save(next) }
                    mutableUi.value = mutableUi.value.copy(workspace = next, message = null)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    message("Не вдалося зберегти зміни. Спробуйте ще раз.")
                    return@withLock
                }
                onSaved()
            }
        }
    }

    fun exportBackup(uri: Uri) = transfer("Не вдалося записати резервну копію.") { state ->
        checkNotNull(resolver.openOutputStream(uri, "wt")).use { output ->
            WorkspaceBackup.write(checkNotNull(state.workspace), output)
        }
        state.copy(message = "Резервну копію збережено")
    }

    fun previewImport(uri: Uri) = transfer("Не вдалося прочитати файл. Виберіть дійсну копію John App.") { state ->
        val incoming = checkNotNull(resolver.openInputStream(uri)).use(WorkspaceBackup::read)
        state.copy(pendingImport = incoming)
    }

    fun cancelImport() {
        mutableUi.value = mutableUi.value.copy(pendingImport = null)
    }

    fun confirmImport() = transfer("Не вдалося відновити дані. Поточну базу збережено.") { state ->
        val incoming = checkNotNull(state.pendingImport)
        store.save(incoming)
        getApplication<Application>().getSharedPreferences("journal-drafts", Context.MODE_PRIVATE).edit().clear().apply()
        WorkspaceUi(incoming, loading = false, message = "Дані відновлено", restoreCount = state.restoreCount + 1)
    }

    private fun transfer(error: String, operation: (WorkspaceUi) -> WorkspaceUi) {
        if (mutableUi.value.transferInProgress) return
        viewModelScope.launch {
            lock.withLock {
                val state = mutableUi.value.copy(message = null)
                mutableUi.value = state.copy(transferInProgress = true, pendingImport = null)
                mutableUi.value = try {
                    withContext(Dispatchers.IO) { operation(state) }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    state.copy(pendingImport = null, message = error)
                }
            }
        }
    }

    fun message(value: String?) {
        mutableUi.value = mutableUi.value.copy(message = value)
    }

    override fun onCleared() {
        super.onCleared()
        store.close()
    }
}
