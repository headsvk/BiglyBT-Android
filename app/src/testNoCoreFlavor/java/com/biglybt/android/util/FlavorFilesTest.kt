package com.biglybt.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/**
 * noCoreFlavor [FlavorFiles]: paths in the remote-only app come from a
 * BiglyBT on another device, so content URIs must pass through as strings.
 */
class FlavorFilesTest {
	private val tree =
		"content://com.android.externalstorage.documents/tree/primary%3ADownloads"

	@Test
	fun newFile_contentUri_isNotOnThisDevice() {
		assertNull(FlavorFiles.newFile(tree))
	}

	@Test
	fun newFile_plainPath() {
		assertEquals(File("/storage/emulated/0/Download"),
			FlavorFiles.newFile("/storage/emulated/0/Download"))
		assertEquals(File("/data/x", "Movie"),
			FlavorFiles.newFile(File("/data/x"), "Movie"))
	}

	@Test
	fun childPath_contentUri_keepsSchemeSlashes() {
		// java.io.File would turn "content://" into "content:/"
		assertEquals("$tree/Big Buck Bunny", FlavorFiles.childPath(tree, "Big Buck Bunny"))
		assertEquals("$tree/x", FlavorFiles.childPath("$tree/", "x"))
	}

	@Test
	fun childPath_plainPath() {
		assertEquals(File("/sdcard/Download", "Movie").path,
			FlavorFiles.childPath("/sdcard/Download", "Movie"))
	}
}
