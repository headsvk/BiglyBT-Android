package com.biglybt.android.core.az

import com.biglybt.core.util.StringInterner.FileKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/**
 * SAF save locations: the core must keep content:// URIs intact when it
 * splits paths into [FileKey] components (regression from the core 4.2
 * merge, where a torrent saved to a SAF tree ended up at "/Downloads/x").
 */
class ContentUriFileKeyTest {
	/** Acts like AndroidFile: path is the URI, name/parent walk documents. */
	private class FakeDocFile(
		private val uri: String,
		private val docName: String,
		private val parent: File?
	) : File(docName) {
		override fun getPath(): String {
			return uri
		}

		override fun getAbsolutePath(): String {
			return uri
		}

		override fun getName(): String {
			return docName
		}

		override fun getParentFile(): File? {
			return parent
		}

		override fun toString(): String {
			return uri
		}
	}

	@Test
	fun fileKeyKeepsTreeUri() {
		val tree: File = FakeDocFile(TREE, "Downloads", null)

		assertEquals(TREE, FileKey(tree).toString())
	}

	@Test
	fun fileKeyKeepsUriWithTail() {
		val tree: File = FakeDocFile(TREE, "Downloads", null)

		val fk = FileKey(tree, "debian.iso")

		assertEquals(TREE + File.separator + "debian.iso", fk.toString())
		assertEquals("debian.iso", fk.name)
	}

	@Test
	fun fileKeyFromFileEqualsFromString() {
		val doc = (TREE
			+ "/document/b47bea75-a460-f26f-ab51-1f2d188d9ab0%3ADownloads%2Fdebian.iso")
		val tree: File = FakeDocFile(TREE, "Downloads", null)
		val file: File = FakeDocFile(doc, "debian.iso", tree)

		val fromFile = FileKey(file)
		val fromString = FileKey(doc)

		assertEquals(doc, fromFile.toString())
		assertEquals(fromString, fromFile)
		assertEquals(fromString.hashCode(), fromFile.hashCode())
	}

	@Test
	fun splitTreeWithChildren() {
		assertArrayEquals(arrayOf(
			TREE,
			"sub",
			"debian.iso"
		), AndroidFileHandler.splitContentPath("$TREE/sub/debian.iso"))
	}

	@Test
	fun splitTreeDocumentWithChild() {
		val doc = TREE + "/document/b47bea75-a460-f26f-ab51-1f2d188d9ab0%3ADownloads"
		assertArrayEquals(arrayOf(
			doc,
			"debian.iso"
		), AndroidFileHandler.splitContentPath("$doc/debian.iso"))
	}

	@Test
	fun splitLeavesPlainUrisAlone() {
		assertNull(AndroidFileHandler.splitContentPath(TREE))
		assertNull(AndroidFileHandler.splitContentPath("$TREE/"))
		assertNull(AndroidFileHandler.splitContentPath(
			"$TREE/document/b47bea75-a460-f26f-ab51-1f2d188d9ab0%3ADownloads"))
		assertNull(AndroidFileHandler.splitContentPath(
			"content://media/external/file/12"))
	}

	companion object {
		private const val TREE = "content://com.android.externalstorage.documents/tree/b47bea75-a460-f26f-ab51-1f2d188d9ab0%3ADownloads"
	}
}
