package io.oz.fpick.share;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import io.odysz.common.Utils;
import io.odysz.jclient.syn.IFileProvider;
import io.odysz.semantic.tier.docs.ExpSyncDoc;
import io.odysz.semantic.tier.docs.IFileDescriptor;
import io.oz.albumtier.SharingLocator;
import io.oz.fpick.AndroidFile;
import io.oz.fpick.SupportContentype;

/**
 * MediaStore as the device storage for {@link SharingLocator}: shared items are saved to
 * {@code Download/<subfolder>/}, which survives uninstalling the app.
 *
 * <pre>
 * ShareLocalizer loc = new ShareLocalizer(new MediaStoreShareProvider(ctx), ctx.getCacheDir());
 * for (Uri u : SharedIntake.uris(intent))
 *     AndroidFile local = (AndroidFile) loc.localize(MediaStoreShareProvider.sharedDoc(ctx, u));
 * </pre>
 * Blocking I/O, use a worker thread.
 *
 * <p>Only files visible in MediaStore are found as candidates: this app's own saves, and other
 * apps' images / video / audio with the READ_MEDIA_* permission. Saving on Android 8 - 9 needs
 * WRITE_EXTERNAL_STORAGE granted.</p>
 */
public class MediaStoreShareProvider implements IFileProvider {
    public static final String DefaultSubfolder = "Album";
    static final String OctetStream = "application/octet-stream";

    final Context context;
    final ContentResolver resolver;
    final String subfolder;

    public MediaStoreShareProvider(Context context) {
        this(context, DefaultSubfolder);
    }

    public MediaStoreShareProvider(Context context, String subfolder) {
        this.context = context.getApplicationContext() == null ? context : context.getApplicationContext();
        this.resolver = this.context.getContentResolver();
        this.subfolder = subfolder;
    }

    /** "Download/Album/" */
    public String relativeDir() {
        return Environment.DIRECTORY_DOWNLOADS + "/" + subfolder + "/";
    }

    /**
     * Descriptor of a shared item. The name and mime are kept consistent, otherwise MediaStore
     * appends an extension and the name wouldn't match next time.
     */
    public static AndroidFile sharedDoc(Context context, Uri src) {
        ContentResolver cr = context.getContentResolver();
        String name = null;
        try (Cursor c = cr.query(src, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        } catch (RuntimeException e) { /* provider without OpenableColumns */ }
        if (isblank(name)) name = src.getLastPathSegment();
        if (isblank(name)) name = "shared-" + System.currentTimeMillis();
        name = name.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_").trim();

        String typed = null;
        try { typed = cr.getType(src); } catch (RuntimeException e) { /* ignore */ }

        MimeTypeMap mimes = MimeTypeMap.getSingleton();
        String ext = extension(name);
        if (ext.isEmpty() && typed != null && mimes.getExtensionFromMimeType(typed) != null) {
            name = name + "." + mimes.getExtensionFromMimeType(typed);
            ext = extension(name);
        }
        String byExt = ext.isEmpty() ? null : mimes.getMimeTypeFromExtension(ext.toLowerCase(Locale.ROOT));

        AndroidFile f = new AndroidFile().contentProvider(SupportContentype.shared, src);
        f.clientname(name);
        f.mime = byExt != null ? byExt : ext.isEmpty() && typed != null ? typed : OctetStream;
        return f;
    }

    // ------------------------------------------------------------ IFileProvider

    @Override
    public InputStream open(IFileDescriptor f) throws IOException {
        Uri u = f instanceof AndroidFile ? ((AndroidFile) f).contentUri() : null;
        if (u == null) return Files.newInputStream(Paths.get(f.fullpath()));
        InputStream in = resolver.openInputStream(u);
        if (in == null) throw new FileNotFoundException(String.valueOf(u));
        return in;
    }

    @Override
    public long meta(IFileDescriptor f) {
        return ((ExpSyncDoc) f).size; // filled from MediaStore
    }

    @Override
    public List<AndroidFile> candidates(String name, long size) {
        List<AndroidFile> found = new ArrayList<>();
        // LIKE is wider than needed (case, '%', '_'), sameOrRenamed() narrows it.
        String like = "%" + base(name) + "%";
        Uri coll;
        String sel;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            coll = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL);
            sel = MediaStore.MediaColumns.SIZE + "=? AND " + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?";
        } else {
            coll = MediaStore.Files.getContentUri("external");
            sel = MediaStore.MediaColumns.SIZE + "=? AND " + MediaStore.MediaColumns.DATA + " LIKE ?";
        }

        try (Cursor c = resolver.query(coll, projection(true), sel, new String[] {String.valueOf(size), like}, null)) {
            if (c != null)
                while (c.moveToNext()) {
                    AndroidFile f = row(c, null);
                    if (f != null && SharingLocator.sameOrRenamed(name, f.clientname())) found.add(f);
                }
        } catch (RuntimeException e) {
            // no permission or provider trouble: no candidates, a copy is saved
        }
        return found;
    }

    @Override
    public AndroidFile save(ExpSyncDoc shared, File content) throws IOException {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? saveQ(shared.clientname(), shared.mime, content)
                : saveLegacy(shared.clientname(), shared.mime, content);
    }

    /** Android 10+: insert into Downloads, no permission needed. MediaStore renames to "name (n).ext". */
    AndroidFile saveQ(String name, String mime, File content) throws IOException {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir());
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);

        // Only for IDE complain.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            Utils.warn("Shouldn't reach here. See Save().");
            return null;
        }

        Uri item = null;
        item = resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
        if (item == null) throw new IOException("MediaStore refused to create " + relativeDir() + name);
        try {
            try (OutputStream out = resolver.openOutputStream(item)) {
                if (out == null) throw new IOException("Can't write " + item);
                Files.copy(content.toPath(), out);
            }
            v.clear();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(item, v, null, null);
        } catch (IOException | RuntimeException e) {
            resolver.delete(item, null, null);
            throw e;
        }
        return describe(item);
    }

    /** Android 8 - 9: write the file, then let the media scanner index it. */
    AndroidFile saveLegacy(String name, String mime, File content) throws IOException {
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), subfolder);
        if (!dir.isDirectory() && !dir.mkdirs())
            throw new IOException("Can't create " + dir + " (storage permission granted?)");

        File f = new File(dir, name);
        for (int n = 1; f.exists(); n++) f = new File(dir, SharingLocator.renamed(name, n));
        try (OutputStream out = Files.newOutputStream(f.toPath())) {
            Files.copy(content.toPath(), out);
        }

        final Uri[] scanned = new Uri[1];
        final CountDownLatch done = new CountDownLatch(1);
        MediaScannerConnection.scanFile(context, new String[] {f.getAbsolutePath()}, new String[] {mime},
                (path, uri) -> { scanned[0] = uri; done.countDown(); });
        try { done.await(15, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        if (scanned[0] == null) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            throw new IOException("Media scan failed for " + f);
        }
        return describe(scanned[0]);
    }

    AndroidFile describe(Uri item) throws IOException {
        try (Cursor c = resolver.query(item, projection(false), null, null, null)) {
            if (c != null && c.moveToFirst()) {
                AndroidFile f = row(c, item);
                if (f != null) return f;
            }
        }
        throw new IOException("Saved, but can't read back " + item);
    }

    // ------------------------------------------------------------ MediaStore rows

    static String[] projection(boolean withMediaType) {
        List<String> p = new ArrayList<>();
        p.add(MediaStore.MediaColumns._ID);
        p.add(MediaStore.MediaColumns.DISPLAY_NAME);
        p.add(MediaStore.MediaColumns.SIZE);
        p.add(MediaStore.MediaColumns.MIME_TYPE);
        p.add(MediaStore.MediaColumns.DATE_MODIFIED);
        p.add(MediaStore.MediaColumns.DATA);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            p.add(MediaStore.MediaColumns.RELATIVE_PATH);
            p.add(MediaStore.MediaColumns.VOLUME_NAME);
        }
        if (withMediaType) p.add(MediaStore.Files.FileColumns.MEDIA_TYPE);
        return p.toArray(new String[0]);
    }

    /** @param itemUri known URI of the row, or null to build it from volume and media type */
    static AndroidFile row(Cursor c, Uri itemUri) {
        long id = getLong(c, MediaStore.MediaColumns._ID, -1);
        if (id < 0) return null;
        String name = getString(c, MediaStore.MediaColumns.DISPLAY_NAME);
        String data = getString(c, MediaStore.MediaColumns.DATA);
        String rel = getString(c, "relative_path"); // Q+
        String vol = getString(c, "volume_name");   // Q+
        int type = (int) getLong(c, MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.Files.FileColumns.MEDIA_TYPE_NONE);

        if (isblank(name) && !isblank(data)) name = new File(data).getName();
        String path = !isblank(data) ? data
                : rel != null ? Environment.getExternalStorageDirectory().getAbsolutePath() + "/" + rel + name
                : null;
        if (path == null) return null;

        Uri uri = itemUri != null ? itemUri : ContentUris.withAppendedId(collection(vol, type), id);
        AndroidFile f = new AndroidFile().contentProvider(SupportContentype.download, uri);
        f.clientpath(path);
        f.clientname(name);
        f.mime = getString(c, MediaStore.MediaColumns.MIME_TYPE);
        f.size = getLong(c, MediaStore.MediaColumns.SIZE, 0);
        long modified = getLong(c, MediaStore.MediaColumns.DATE_MODIFIED, 0) * 1000L;
        f.cdate(modified > 0 ? new Date(modified) : new Date());
        return f;
    }

    static Uri collection(String vol, int type) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            String v = isblank(vol) ? MediaStore.VOLUME_EXTERNAL : vol;
            switch (type) {
                case MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE: return MediaStore.Images.Media.getContentUri(v);
                case MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO: return MediaStore.Video.Media.getContentUri(v);
                case MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO: return MediaStore.Audio.Media.getContentUri(v);
                default: return MediaStore.Files.getContentUri(v);
            }
        }
        switch (type) {
            case MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE: return MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
            case MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO: return MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            case MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO: return MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            default: return MediaStore.Files.getContentUri("external");
        }
    }

    // ------------------------------------------------------------ helpers

    static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot <= 0 || dot == name.length() - 1 ? "" : name.substring(dot + 1);
    }

    static String base(String name) {
        String ext = extension(name);
        return ext.isEmpty() ? name : name.substring(0, name.length() - ext.length() - 1);
    }

    static boolean isblank(String s) {
        return s == null || s.trim().isEmpty();
    }

    static String getString(Cursor c, String col) {
        int i = c.getColumnIndex(col);
        return i < 0 || c.isNull(i) ? null : c.getString(i);
    }

    static long getLong(Cursor c, String col, long dflt) {
        int i = c.getColumnIndex(col);
        return i < 0 || c.isNull(i) ? dflt : c.getLong(i);
    }
}
