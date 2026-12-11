package com.biglybt.android.util

import java.io.File

/**
 * File paths for shared code that may be a SAF content URI.
 * noCoreFlavor: there is no local core, so a content URI here belongs to a
 * remote BiglyBT on another device and can't be opened from this one.
 * The coreFlavor version resolves them with the core's AndroidFileHandler.
 */
object FlavorFiles {
	/** A [File] for a path, or null for a content URI (not on this device). */
	@JvmStatic
	fun newFile(path: String): File? =
		if (FileUtils.isContentPath(path)) null else File(path)

	@JvmStatic
	fun newFile(parent: File, child: String): File = File(parent, child)

	/**
	 * The path of [child] inside [parent]. A content URI gets "/child"
	 * appended as a string (java.io.File would collapse its "//"); the core
	 * on the remote device resolves "uri/child" to the child document.
	 */
	@JvmStatic
	fun childPath(parent: String, child: String): String =
		if (FileUtils.isContentPath(parent)) parent.trimEnd('/') + "/" + child
		else File(parent, child).path
}
