package com.biglybt.android.core.az

/**
 * Plain helpers for [AdbControlProvider]: who may call it, and how core
 * config values are shown and parsed. Free of Android and core state so it
 * can be tested on the JVM.
 */
object AdbConfigValues {
	/** android.os.Process.ROOT_UID */
	const val ROOT_UID = 0

	/** android.os.Process.SHELL_UID: the uid "adb shell" runs as */
	const val SHELL_UID = 2000

	/** Only adb (shell) or root, never other apps. */
	@JvmStatic
	fun isAllowedCaller(uid: Int): Boolean = uid == SHELL_UID || uid == ROOT_UID

	/**
	 * Type name of a core config value, as ConfigurationManager stores it:
	 * numbers and booleans are Long (a boolean is 0/1), strings are byte[]
	 * (or String for defaults).
	 */
	@JvmStatic
	fun typeOf(value: Any?): String = when (value) {
		null -> "none"
		is Long, is Int -> "long"
		is Float, is Double -> "float"
		is ByteArray, is String -> "string"
		is List<*> -> "list"
		is Map<*, *> -> "map"
		else -> value.javaClass.simpleName
	}

	@JvmStatic
	fun format(value: Any?): String? = when (value) {
		null -> null
		is ByteArray -> String(value, Charsets.UTF_8)
		else -> value.toString()
	}

	/**
	 * Parses [text] into the type of [current] (the key's current or default
	 * value).
	 *
	 * @return Long, Float or String
	 * @throws IllegalArgumentException if the text doesn't fit the type, or the
	 * type can't be set this way (list, map, unknown key)
	 */
	@JvmStatic
	fun parse(current: Any?, text: String?): Any {
		requireNotNull(text) { "no value" }
		val t = text.trim()
		return when (val type = typeOf(current)) {
			"long" -> when {
				t.equals("true", ignoreCase = true) -> 1L
				t.equals("false", ignoreCase = true) -> 0L
				else -> t.toLongOrNull()
					?: throw IllegalArgumentException("expected a number or true/false: $text")
			}
			"float" -> t.toFloatOrNull()
				?: throw IllegalArgumentException("expected a number: $text")
			"string" -> text
			"none" -> throw IllegalArgumentException("unknown key (no value and no default)")
			else -> throw IllegalArgumentException("can't set a $type value")
		}
	}
}
