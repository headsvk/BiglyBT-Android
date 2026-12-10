package com.biglybt.android.core.az

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.util.Log
import com.biglybt.android.client.BiglyBTApp
import com.biglybt.android.client.CorePrefs
import com.biglybt.core.CoreFactory
import com.biglybt.core.config.COConfigurationManager
import com.biglybt.core.config.impl.ConfigurationDefaults

/**
 * Reads and changes core config over adb, for testing on a device without
 * going through the UI:
 *
 * ```
 * adb shell content call --uri content://com.biglybt.android.client.adbcontrol \
 *     --method get --arg "Max Upload Speed KBs"
 * adb shell content call --uri content://com.biglybt.android.client.adbcontrol \
 *     --method set --arg "Max Upload Speed KBs" --extra value:s:2048
 * adb shell content call --uri content://com.biglybt.android.client.adbcontrol \
 *     --method reset --arg "Max Upload Speed KBs"
 * ```
 *
 * Off unless "ADB control" is on in Settings > Remote Access, and only the adb
 * shell (or root) may call it, never another app. Runs in the core process;
 * the core must be running.
 */
class AdbControlProvider : ContentProvider() {

	override fun onCreate(): Boolean = true

	override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
		if (!AdbConfigValues.isAllowedCaller(Binder.getCallingUid())) {
			throw SecurityException("adb shell only")
		}
		return try {
			when {
				!BiglyBTApp.getAppPreferences().preferences.getBoolean(
					CorePrefs.PREF_CORE_ADB_CONTROL, false) ->
					error("ADB control is off (Settings > Remote Access > ADB control)")
				!CoreFactory.isCoreRunning() -> error("core is not running")
				arg.isNullOrEmpty() -> error("missing --arg <config key>")
				else -> run(method, arg, extras)
			}
		} catch (e: IllegalArgumentException) {
			error(e.message ?: e.toString())
		} catch (t: Throwable) {
			Log.e(TAG, "$method $arg", t)
			error(t.toString())
		}
	}

	private fun run(method: String, key: String, extras: Bundle?): Bundle {
		when (method) {
			"get" -> {}
			"set" -> {
				val text = extras?.getString("value")
				when (val value = AdbConfigValues.parse(
					COConfigurationManager.getParameter(key), text)) {
					is Long -> COConfigurationManager.setParameter(key, value)
					is Float -> COConfigurationManager.setParameter(key, value)
					else -> COConfigurationManager.setParameter(key, value as String)
				}
				COConfigurationManager.save()
				Log.i(TAG, "set $key = $text")
			}
			"reset" -> {
				COConfigurationManager.removeParameter(key)
				COConfigurationManager.save()
				Log.i(TAG, "reset $key")
			}
			else -> return error("unknown method $method (get, set, reset)")
		}
		val value = COConfigurationManager.getParameter(key)
		val def = ConfigurationDefaults.getInstance().getDefaultValueAsObject(key)
		return Bundle().apply {
			putBoolean("ok", true)
			putString("key", key)
			putString("type", AdbConfigValues.typeOf(value))
			putString("value", AdbConfigValues.format(value))
			putString("default", AdbConfigValues.format(def))
			putBoolean("explicit", COConfigurationManager.hasParameter(key, true))
		}
	}

	private fun error(message: String) = Bundle().apply {
		putBoolean("ok", false)
		putString("error", message)
	}

	override fun query(uri: Uri, projection: Array<String>?, selection: String?,
		selectionArgs: Array<String>?, sortOrder: String?): Cursor? = null

	override fun getType(uri: Uri): String? = null

	override fun insert(uri: Uri, values: ContentValues?): Uri? = null

	override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0

	override fun update(uri: Uri, values: ContentValues?, selection: String?,
		selectionArgs: Array<String>?) = 0

	private companion object {
		const val TAG = "AdbControl"
	}
}
