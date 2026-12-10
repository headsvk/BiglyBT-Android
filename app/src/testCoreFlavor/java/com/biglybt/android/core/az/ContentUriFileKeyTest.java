package com.biglybt.android.core.az;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.biglybt.core.util.StringInterner.FileKey;

import org.junit.Test;

import java.io.File;

/**
 * SAF save locations: the core must keep content:// URIs intact when it
 * splits paths into {@link FileKey} components (regression from the core 4.2
 * merge, where a torrent saved to a SAF tree ended up at "/Downloads/x").
 */
public class ContentUriFileKeyTest
{
	private static final String TREE = "content://com.android.externalstorage.documents/tree/b47bea75-a460-f26f-ab51-1f2d188d9ab0%3ADownloads";

	/** Acts like AndroidFile: path is the URI, name/parent walk documents. */
	private static class FakeDocFile
		extends File
	{
		private final String uri;

		private final String docName;

		private final File parent;

		FakeDocFile(String uri, String docName, File parent) {
			super(docName);
			this.uri = uri;
			this.docName = docName;
			this.parent = parent;
		}

		@Override
		public String getPath() {
			return uri;
		}

		@Override
		public String getAbsolutePath() {
			return uri;
		}

		@Override
		public String getName() {
			return docName;
		}

		@Override
		public File getParentFile() {
			return parent;
		}

		@Override
		public String toString() {
			return uri;
		}
	}

	@Test
	public void fileKeyKeepsTreeUri() {
		File tree = new FakeDocFile(TREE, "Downloads", null);

		assertEquals(TREE, new FileKey(tree).toString());
	}

	@Test
	public void fileKeyKeepsUriWithTail() {
		File tree = new FakeDocFile(TREE, "Downloads", null);

		FileKey fk = new FileKey(tree, "debian.iso");

		assertEquals(TREE + File.separator + "debian.iso", fk.toString());
		assertEquals("debian.iso", fk.getName());
	}

	@Test
	public void fileKeyFromFileEqualsFromString() {
		String doc = TREE
				+ "/document/b47bea75-a460-f26f-ab51-1f2d188d9ab0%3ADownloads%2Fdebian.iso";
		File tree = new FakeDocFile(TREE, "Downloads", null);
		File file = new FakeDocFile(doc, "debian.iso", tree);

		FileKey fromFile = new FileKey(file);
		FileKey fromString = new FileKey(doc);

		assertEquals(doc, fromFile.toString());
		assertEquals(fromString, fromFile);
		assertEquals(fromString.hashCode(), fromFile.hashCode());
	}

	@Test
	public void splitTreeWithChildren() {
		assertArrayEquals(new String[] {
			TREE,
			"sub",
			"debian.iso"
		}, AndroidFileHandler.splitContentPath(TREE + "/sub/debian.iso"));
	}

	@Test
	public void splitTreeDocumentWithChild() {
		String doc = TREE + "/document/b47bea75-a460-f26f-ab51-1f2d188d9ab0%3ADownloads";
		assertArrayEquals(new String[] {
			doc,
			"debian.iso"
		}, AndroidFileHandler.splitContentPath(doc + "/debian.iso"));
	}

	@Test
	public void splitLeavesPlainUrisAlone() {
		assertNull(AndroidFileHandler.splitContentPath(TREE));
		assertNull(AndroidFileHandler.splitContentPath(TREE + "/"));
		assertNull(AndroidFileHandler.splitContentPath(
				TREE + "/document/b47bea75-a460-f26f-ab51-1f2d188d9ab0%3ADownloads"));
		assertNull(AndroidFileHandler.splitContentPath(
				"content://media/external/file/12"));
	}
}
