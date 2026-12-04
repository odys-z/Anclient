package io.oz.fpick.share;

import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Parcelable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Reads the content URIs out of an {@link Intent#ACTION_SEND} /
 * {@link Intent#ACTION_SEND_MULTIPLE} intent.
 *
 * <p>The URIs are only readable while the receiving activity is alive (the sender's
 * grant is temporary and can't be persisted), so hand them to
 * {@link io.oz.albumtier.SharingLocator#localize(io.odysz.semantic.tier.docs.ExpSyncDoc)}
 * right away.</p>
 */
public final class SharedIntake {
    private SharedIntake() {}

    public static boolean isShare(Intent it) {
        if (it == null) return false;
        String a = it.getAction();
        return Intent.ACTION_SEND.equals(a) || Intent.ACTION_SEND_MULTIPLE.equals(a);
    }

    /**
     * @return shared stream URIs, in order and without duplicates; empty if the intent
     * isn't a share or carries only text.
     */
    @SuppressWarnings("deprecation")
    public static List<Uri> uris(Intent it) {
        LinkedHashSet<Uri> uris = new LinkedHashSet<>();
        if (!isShare(it)) return new ArrayList<>(uris);

        if (Intent.ACTION_SEND.equals(it.getAction())) {
            Uri u = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    ? it.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class)
                    : asUri(it.getParcelableExtra(Intent.EXTRA_STREAM));
            if (u != null) uris.add(u);
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ArrayList<Uri> l = it.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri.class);
                if (l != null) for (Uri u : l) if (u != null) uris.add(u);
            } else {
                ArrayList<Parcelable> l = it.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (l != null) for (Parcelable p : l) { Uri u = asUri(p); if (u != null) uris.add(u); }
            }
        }

        // Some senders only put the URIs (and the grant) into ClipData.
        if (uris.isEmpty()) {
            ClipData cd = it.getClipData();
            if (cd != null)
                for (int i = 0; i < cd.getItemCount(); i++) {
                    Uri u = cd.getItemAt(i).getUri();
                    if (u != null) uris.add(u);
                }
        }
        return new ArrayList<>(uris);
    }

    private static Uri asUri(Parcelable p) {
        return p instanceof Uri ? (Uri) p : null;
    }
}
