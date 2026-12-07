package io.oz.album.client.widgets;

import static io.odysz.common.LangExt.isblank;

import android.app.Activity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import io.odysz.semantic.tier.docs.DocProfile;
import io.oz.R;
import io.oz.album.PrefsWrapper;
import io.oz.album.client.AnPrefEntries;
import io.oz.albumtier.SynodeGroups;

/**
 * The synode selecting dialog: synodes sectioned by org, grouped by domain, showing synode names only.
 *
 * <p>Used for selecting the synode to log in, at startup and with the welcome FAB, and is meant
 * for handling shares too. This dialog only reports the selection; persisting it is up to the caller.</p>
 *
 * <p>The org and domain of a synode are learned from its login reply, see
 * {@link PrefsWrapper#synprofiles}. Synodes never logged in are listed in the last section.</p>
 *
 * @since 0.7.6
 */
public class SynodePicker {

    public interface OnSelect {
        /** @param ix index into the synode list, {@link AnPrefEntries#entries} */
        void selected(int ix);
    }

    /**
     * Show the dialog.
     *
     * @param act the activity
     * @param title dialog's title, R.string.id
     * @param prefs the preferences, for the synode list and the synodes' profiles
     * @param cancelable whether the dialog can be dismissed by back or touching outside;
     *                   the cancel button is always shown
     * @param onSelect called on selecting, in the UI thread, after the dialog is dismissed
     * @param onCancel called on cancel, can be null
     * @return the dialog
     */
    public static AlertDialog show(Activity act, int title, PrefsWrapper prefs, boolean cancelable,
                                   OnSelect onSelect, Runnable onCancel) {
        AnPrefEntries synodes = prefs.jservlist;
        String[] ids = synodes == null ? null : synodes.entries;
        int current = synodes == null ? -1 : synodes.ix;

        LayoutInflater inflater = LayoutInflater.from(act);
        View root = inflater.inflate(R.layout.dlg_synodes, null);

        ((TextView) root.findViewById(R.id.dlg_synode_title)).setText(title);
        TextView currentv = root.findViewById(R.id.dlg_synode_current);
        if (ids != null && current >= 0 && current < ids.length)
            currentv.setText(act.getString(R.string.t_synode_current_is, ids[current]));
        else currentv.setVisibility(View.GONE);

        AlertDialog dlg = new AlertDialog.Builder(act)
                .setView(root)
                .setCancelable(cancelable)
                .create();
        if (onCancel != null)
            dlg.setOnCancelListener(d -> onCancel.run());

        root.findViewById(R.id.dlg_synode_cancel).setOnClickListener(v -> dlg.cancel());

        ViewGroup sections = root.findViewById(R.id.dlg_synode_sections);
        SynodeGroups groups = new SynodeGroups(ids,
                s -> { DocProfile p = prefs.synprofile(s); return p == null ? null : p.orgId; },
                s -> { DocProfile p = prefs.synprofile(s); return p == null ? null : p.domain; });

        View currentRow = null;
        for (SynodeGroups.Org org : groups.orgs) {
            View orgv = inflater.inflate(R.layout.item_synode_org, sections, false);
            boolean unknown = SynodeGroups.unknownOrg.equals(org.org);
            ((TextView) orgv.findViewById(R.id.synode_org))
                    .setText(unknown ? act.getString(R.string.t_synode_unvisited) : org.org);
            if (unknown)
                orgv.findViewById(R.id.synode_org_icon).setAlpha(0.4f);
            sections.addView(orgv);

            for (SynodeGroups.Domain dom : org.domains) {
                if (!SynodeGroups.unknownDomain.equals(dom.domain)) {
                    TextView domv = (TextView) inflater.inflate(R.layout.item_synode_domain, sections, false);
                    domv.setText(act.getString(R.string.t_synode_domain, dom.domain));
                    sections.addView(domv);
                }

                for (int ix : dom.synodes) {
                    View row = inflater.inflate(R.layout.item_synode, sections, false);
                    ((TextView) row.findViewById(R.id.synode_name))
                            .setText(isblank(ids[ix]) ? "?" : ids[ix]);
                    if (ix == current) {
                        row.setSelected(true);
                        row.findViewById(R.id.synode_check).setVisibility(View.VISIBLE);
                        currentRow = row;
                    }
                    row.setOnClickListener(v -> {
                        dlg.dismiss();
                        onSelect.selected(ix);
                    });
                    sections.addView(row);
                }
            }
        }

        dlg.show();
        if (dlg.getWindow() != null)
            dlg.getWindow().setBackgroundDrawableResource(R.drawable.bg_synode_dlg);

        // keep the current synode in sight for long lists
        if (currentRow != null) {
            final View target = currentRow;
            ScrollView scroll = root.findViewById(R.id.dlg_synode_scroll);
            scroll.post(() -> scroll.smoothScrollTo(0, Math.max(0, target.getTop() - target.getHeight())));
        }
        return dlg;
    }
}
