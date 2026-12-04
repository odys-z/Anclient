package io.oz.albumtier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.odysz.jclient.syn.IFileProvider;
import io.odysz.semantic.tier.docs.ExpSyncDoc;
import io.odysz.semantic.tier.docs.IFileDescriptor;

/**
 * Shows how {@link SharingLocator} behaves, with a plain folder as the device storage.
 * On Android the provider is MediaStore.
 */
class ShareLocalizerTest {
    @TempDir File messenger; // where shared items come from
    @TempDir File device;    // the local folder, e.g. Download/Album
    @TempDir File tmp;

    SharingLocator loc;

    @BeforeEach
    void setup() {
        loc = new SharingLocator(new FolderProvider(device), tmp);
    }

    @Test
    void sameItemTwice_savedOnce() throws IOException {
        ExpSyncDoc note = shared("note.txt", "hello");

        IFileDescriptor a = loc.localize(note);
        IFileDescriptor b = loc.localize(note);

        assertEquals(a.fullpath(), b.fullpath());
        assertEquals(1, loc.saved);
        assertEquals(1, loc.existed);
    }

    @Test
    void sameNameOtherContent_savedRenamed_thenFound() throws IOException {
        IFileDescriptor a = loc.localize(shared("memo.txt", "hello"));
        IFileDescriptor b = loc.localize(shared("memo.txt", "jello")); // same size, other content
        IFileDescriptor c = loc.localize(shared("memo.txt", "jello"));

        assertEquals("memo.txt", a.clientname());
        assertEquals("memo (1).txt", b.clientname());
        assertEquals(b.fullpath(), c.fullpath());
        assertEquals(2, loc.saved);
        assertEquals(1, loc.existed);
    }

    @Test
    void sameContentOtherName_savedTwice() throws IOException {
        IFileDescriptor x = loc.localize(shared("x.txt", "same text"));
        IFileDescriptor y = loc.localize(shared("y.txt", "same text"));

        assertNotEquals(x.fullpath(), y.fullpath());
        assertEquals(2, loc.saved);
        assertTrue(SharingLocator.sameContent(loc.provider, x, y));
    }

    @Test
    void names() {
        assertTrue(SharingLocator.sameOrRenamed("a.txt", "a.txt"));
        assertTrue(SharingLocator.sameOrRenamed("a.txt", "a (12).txt"));
        assertTrue(SharingLocator.sameOrRenamed("README", "README (1)"));
        assertFalse(SharingLocator.sameOrRenamed("a.txt", "a 1.txt"));
        assertFalse(SharingLocator.sameOrRenamed("a.txt", "b.txt"));
        assertFalse(SharingLocator.sameOrRenamed("a.b.txt", "a (1).b.txt"));
        assertEquals("a.b (2).txt", SharingLocator.renamed("a.b.txt", 2));
    }

    ExpSyncDoc shared(String name, String content) throws IOException {
        File f = new File(messenger, name);
        Files.write(f.toPath(), content.getBytes(StandardCharsets.UTF_8));
        return (ExpSyncDoc) new ExpSyncDoc().fullpath(f.getAbsolutePath());
    }

    /** A folder as the device storage. */
    static class FolderProvider implements IFileProvider {
        final File dir;

        FolderProvider(File dir) { this.dir = dir; }

        @Override
        public InputStream open(IFileDescriptor f) throws IOException {
            return new FileInputStream(f.fullpath());
        }

        @Override
        public List<? extends IFileDescriptor> candidates(String clientname, long size) throws IOException {
            List<IFileDescriptor> found = new ArrayList<>();
            File[] fs = dir.listFiles();
            if (fs != null)
                for (File f : fs)
                    if (f.length() == size && SharingLocator.sameOrRenamed(clientname, f.getName()))
                        found.add(new ExpSyncDoc().fullpath(f.getAbsolutePath()));
            return found;
        }

        @Override
        public IFileDescriptor save(ExpSyncDoc shared, File content) throws IOException {
            File f = new File(dir, shared.clientname());
            for (int n = 1; f.exists(); n++)
                f = new File(dir, SharingLocator.renamed(shared.clientname(), n));
            Files.copy(content.toPath(), f.toPath());
            return new ExpSyncDoc().fullpath(f.getAbsolutePath());
        }
    }
}
