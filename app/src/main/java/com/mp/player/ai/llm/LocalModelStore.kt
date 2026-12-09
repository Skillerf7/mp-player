package com.mp.player.ai.llm

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile

/**
 * Persistiert den vom Nutzer gewählten Modellordner (SAF tree URI) und
 * den zuletzt ausgewählten Modell-URI. Nutzt persistierbare URI-Berechtigungen.
 *
 * Kein pauschaler Speicherzugriff – nur der vom Nutzer freigegebene Ordner.
 */
object LocalModelStore {

    private const val PREFS = "local_ai_models"
    private const val KEY_TREE_URI = "model_tree_uri"
    private const val KEY_SELECTED_MODEL_URI = "selected_model_uri"
    private const val KEY_SELECTED_MODEL_NAME = "selected_model_name"
    private const val KEY_AUTO_LOAD = "auto_load_model"
    private const val KEY_LAST_SCAN_AT = "last_scan_at"

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getTreeUri(ctx: Context): Uri? {
        val s = prefs(ctx).getString(KEY_TREE_URI, null) ?: return null
        return runCatching { Uri.parse(s) }.getOrNull()
    }

    fun setTreeUri(ctx: Context, uri: Uri?) {
        val ed = prefs(ctx).edit()
        if (uri == null) {
            ed.remove(KEY_TREE_URI)
            ed.remove(KEY_SELECTED_MODEL_URI)
            ed.remove(KEY_SELECTED_MODEL_NAME)
        } else {
            ed.putString(KEY_TREE_URI, uri.toString())
        }
        ed.apply()
    }

    /**
     * Nach ACTION_OPEN_DOCUMENT_TREE: persistierbare Leseberechtigung nehmen
     * und URI speichern. Schlägt fehl, wenn das System keine persistente
     * Freigabe erlaubt.
     */
    fun takePersistablePermission(ctx: Context, treeUri: Uri): Boolean {
        return try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            ctx.contentResolver.takePersistableUriPermission(treeUri, flags)
            setTreeUri(ctx, treeUri)
            true
        } catch (e: SecurityException) {
            false
        } catch (e: Exception) {
            false
        }
    }

    fun releasePersistablePermission(ctx: Context) {
        val uri = getTreeUri(ctx) ?: return
        try {
            ctx.contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Exception) { }
        setTreeUri(ctx, null)
    }

    /** Prüft, ob die gespeicherte Tree-URI noch gültig/zugreifbar ist. */
    fun isTreeAccessible(ctx: Context): Boolean {
        val uri = getTreeUri(ctx) ?: return false
        return try {
            val doc = DocumentFile.fromTreeUri(ctx, uri)
            doc != null && doc.exists() && doc.canRead()
        } catch (_: Exception) {
            false
        }
    }

    fun getSelectedModelUri(ctx: Context): Uri? {
        val s = prefs(ctx).getString(KEY_SELECTED_MODEL_URI, null) ?: return null
        return runCatching { Uri.parse(s) }.getOrNull()
    }

    fun getSelectedModelName(ctx: Context): String? =
        prefs(ctx).getString(KEY_SELECTED_MODEL_NAME, null)

    fun setSelectedModel(ctx: Context, uri: Uri?, name: String?) {
        prefs(ctx).edit()
            .putString(KEY_SELECTED_MODEL_URI, uri?.toString())
            .putString(KEY_SELECTED_MODEL_NAME, name)
            .apply()
    }

    var autoLoad: Boolean
        get() = false // default off – RAM-sicher
        set(_) { /* use Context variant */ }

    fun getAutoLoad(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_AUTO_LOAD, false)

    fun setAutoLoad(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_LOAD, v).apply()
    }

    fun getLastScanAt(ctx: Context): Long =
        prefs(ctx).getLong(KEY_LAST_SCAN_AT, 0L)

    fun setLastScanAt(ctx: Context, at: Long) {
        prefs(ctx).edit().putLong(KEY_LAST_SCAN_AT, at).apply()
    }

    /** Anzeigename des Ordners (letzter Segment-Pfad, falls verfügbar). */
    fun treeDisplayName(ctx: Context): String {
        val uri = getTreeUri(ctx) ?: return "Kein Ordner gewählt"
        return try {
            val doc = DocumentFile.fromTreeUri(ctx, uri)
            doc?.name ?: uri.lastPathSegment ?: uri.toString()
        } catch (_: Exception) {
            uri.toString()
        }
    }
}
