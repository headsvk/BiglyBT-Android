package com.biglybt.android.util

import com.biglybt.android.core.az.AndroidFileHandler
import java.io.File

/**
 * File paths for shared code that may be a SAF content URI.
 * coreFlavor: resolved by the core's [AndroidFileHandler].
 * The noCoreFlavor version has the same API without the core.
 */
object FlavorFiles {
	/** A [File] for a path or content URI. */
	@JvmStatic
	fun newFile(path: String): File? = AndroidFileHandler().newFile(path)

	@JvmStatic
	fun newFile(parent: File, child: String): File =
		AndroidFileHandler().newFile(parent, child)

	/** The path of [child] inside [parent] (a path or content URI). */
	@JvmStatic
	fun childPath(parent: String, child: String): String =
		AndroidFileHandler().newFile(parent, child).toString()
}
