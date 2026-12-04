package io.oz.albumtier;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.regex.Pattern;

import io.odysz.jclient.syn.IFileProvider;
import io.odysz.semantic.tier.docs.ExpSyncDoc;
import io.odysz.semantic.tier.docs.IFileDescriptor;

/**
 * Makes a shared item (e.g. from a messenger) a local file, without a second copy
 * of a file already on the device.
 *
 * <p>Only local files of the same size, named the same or as a renamed copy
 * ("name (n).ext"), are hashed and compared. Equal content under other names
 * is saved again: those are different files to the user.</p>
 */
public class SharingLocator {
    final IFileProvider provider;
    final File tmpdir;

    /** Counters for the user message: new files saved, items already on the device. */
    public int saved, existed;

    /**
     * @param tmpdir where the shared content is copied while hashing, e.g. Android's cache dir
     */
    public SharingLocator(IFileProvider provider, File tmpdir) {
        this.provider = provider;
        this.tmpdir = tmpdir;
    }

    /**
     * @return the identical local file, or the newly saved one
     */
    public IFileDescriptor localize(ExpSyncDoc shared) throws IOException {
        File tmp = File.createTempFile("share-", ".tmp", tmpdir);
        try {
            // The shared item is read only once: its access may not last.
            MessageDigest md = sha256();
            long size;
            try (InputStream in = provider.open(shared);
                 OutputStream out = new FileOutputStream(tmp)) {
                size = copy(in, out, md);
            }
            byte[] sha = md.digest();

            for (IFileDescriptor c : provider.candidates(shared.clientname(), size)) {
                byte[] h;
                try { h = sha256(provider, c); }
                catch (IOException | SecurityException e) { continue; } // not readable to us
                if (Arrays.equals(sha, h)) {
                    existed++;
                    return c;
                }
            }

            IFileDescriptor f = provider.save(shared, tmp);
            saved++;
            return f;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    /** SHA-256 of a file's content, opened through the provider. */
    public static byte[] sha256(IFileProvider p, IFileDescriptor f) throws IOException {
        MessageDigest md = sha256();
        try (InputStream in = p.open(f)) {
            copy(in, null, md);
        }
        return md.digest();
    }

    /** Same content? Different sizes are not detected early, use {@link #sha256(IFileProvider, IFileDescriptor)} for many. */
    public static boolean sameContent(IFileProvider p, IFileDescriptor a, IFileDescriptor b) throws IOException {
        return Arrays.equals(sha256(p, a), sha256(p, b));
    }

    /** "a.txt" matches "a.txt", "a (1).txt", "a (12).txt"; not "a 1.txt" or "b.txt". */
    public static boolean sameOrRenamed(String name, String candidate) {
        if (name == null || candidate == null) return false;
        if (name.equals(candidate)) return true;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext  = dot > 0 ? name.substring(dot) : "";
        return Pattern.matches(Pattern.quote(base) + " \\(\\d+\\)" + Pattern.quote(ext), candidate);
    }

    /** renamed("a.txt", 2) = "a (2).txt", the same rule as Android's MediaStore. */
    public static String renamed(String name, int n) {
        int dot = name.lastIndexOf('.');
        return dot > 0
            ? name.substring(0, dot) + " (" + n + ")" + name.substring(dot)
            : name + " (" + n + ")";
    }

    static long copy(InputStream in, OutputStream out, MessageDigest md) throws IOException {
        byte[] b = new byte[64 * 1024];
        long total = 0;
        int n;
        while ((n = in.read(b)) != -1) {
            if (out != null) out.write(b, 0, n);
            md.update(b, 0, n);
            total += n;
        }
        return total;
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
