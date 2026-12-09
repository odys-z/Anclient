package io.oz.album.client;

import static io.odysz.common.LangExt.eq;
import static io.odysz.common.LangExt.f;
import static io.odysz.common.LangExt.strof;
import static io.odysz.common.LangExt.isblank;
import static io.oz.AlbumApp.prfConfig;
import static io.oz.album.client.PrefsContentActivity.buff_device;
import static io.oz.album.client.PrefsContentActivity.buff_devname;
import static io.oz.album.client.PrefsContentActivity.singleton;

import android.os.Bundle;
import android.text.InputType;

import androidx.annotation.Nullable;
import androidx.preference.EditTextPreference;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceFragmentCompat;

import io.odysz.semantics.SessionInf;
import io.oz.AlbumApp;
import io.oz.R;
import io.oz.album.PrefsWrapper;
import io.oz.fpick.activity.ComfirmDlg;

/**
 * <h4>Preference Fragment</h4>
 * <a href='https://stackoverflow.com/a/15612006/7362888'>
 * This class shouldn't have a constructor,</a> to prevent exception when restore state (turn over screen).
 */
public class AlbumPreferenceFragment extends PreferenceFragmentCompat {
    /**
     * Pref key: AlbumApp.keys.jserv
     */
    ListPreference listJserv;
    Preference btnLogin;
    EditTextPreference device;
    /** Preference category: device info */
    PreferenceCategory prefcateDev;
    Preference btnRegistDev;
    Preference btnRestoreDev;
    EditTextPreference pswd;

    EditTextPreference userid;
    /** Suppress dialog, etc. */
    boolean initing;
    @Override
    public void onCreatePreferences(@Nullable Bundle savedInstanceState, @Nullable String rootKey) {
        initing = true;
        addPreferencesFromResource(R.xml.prefv);

        prefcateDev  = findpref(R.string.key_dev_cate);
        btnRegistDev = findpref(R.string.key_regist);
        btnRestoreDev= findpref(R.string.key_dev_restore);
        btnLogin     = findpref(R.string.btn_login);
        listJserv    = findpref(R.string.jserv_key);
        device       = findpref(R.string.key_device);
        pswd         = findpref(R.string.pswd_key);
        userid       = findpref(R.string.userid_key);

        // bindPref2Val(listJserv);
        listJserv.setEntries(AlbumApp.prfConfig.jservlist.entries);
        listJserv.setEntryValues(AlbumApp.prfConfig.jservlist.entVals);
        AlbumApp.prfConfig.selectDefaultJserv(listJserv);
        listJserv.setOnPreferenceChangeListener(prefsListener);

        // bindPref2Val(device);
        device.setOnPreferenceChangeListener(prefsListener);

        String devid   = singleton.userInf.device;
        String devname = devname(singleton.device.devname, devid);
        // Show the device's name, not its id. The id is shown in the summary.
        prefsListener.onPreferenceChange(device, devname);

        userid.setText(AlbumApp.prfConfig.uid);
        userid.setSummary(AlbumApp.prfConfig.uid);
        userid.setOnPreferenceChangeListener((p, v) -> {
            String str = v == null ? "" : v.toString();
            prfConfig.uid = str;
            singleton.userInf.uid(str);
            String device = singleton.userInf.device;
            singleton.userInf = new SessionInf(singleton.userInf.ssid(), str).device(device);
            p.setSummary(str);
            return true;
        });

        pswd.setText(AlbumApp.prfConfig.pswd());
        pswd.setSummary(AlbumApp.prfConfig.pswd().replaceAll(".", "*"));
        pswd.setOnPreferenceChangeListener((p, v) -> {
                String str = v == null ? "" : v.toString();
                prfConfig.pswd = str;
                singleton.pswd(str);
                p.setSummary(strof(str, "*"));
                return true;
        });

        pswd.setOnBindEditTextListener(editText ->
                editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD));

        if (!isblank(devid))
            showRegistered(devid, devname);
        else {
            device.setEnabled(true);
            device.setSummary(R.string.msg_only_once);
        }
        initing = false;
    }

    /**
     * Name for displaying a device: the name if there is one, otherwise the id.
     * Prefs saved by older versions have no device name, and {@link io.oz.albumtier.AlbumContext#init}
     * uses the id as the name. Neither should show "null".
     */
    static String devname(String name, String devid) {
        return isblank(name) ? (devid == null ? "" : devid) : name;
    }

    /**
     * A registered device as shown: "name [id]", or "[id]" for a device without a name,
     * e.g. registered by an older version.
     */
    static String devlabel(String name, String devid) {
        return isblank(name) ? f("[%s]", devid) : f("%s [%s]", name, devid);
    }

    /**
     * Show a registered device: title = name, summary = "name [id]", editing and
     * registering disabled. Must run on the UI thread.
     */
    void showRegistered(String devid, String name) {
        String nm = devname(name, devid);
        device.setText(nm);
        device.setTitle(nm);
        device.setSummary(getString(R.string.device_name, devlabel(name, devid)));
        device.setEnabled(false);

        if (btnRegistDev != null) {
            prefcateDev.removePreference(btnRegistDev);
            btnRegistDev = null;
        }
        if (btnRestoreDev != null) {
            prefcateDev.removePreference(btnRestoreDev);
            btnRestoreDev = null;
        }
    }

    <T> T findpref(int pid) { return (T)findPreference(getString(pid)); }

    /**
     * Is eq(getString(strk), k)?
     * @return true: eq
     */
    boolean eqk(int strk, String k) { return eq(getString(strk), k); }

    /**
     * A preference value change listener that updates the preference's summary
     * to reflect its new value.
     */
    private final Preference.OnPreferenceChangeListener prefsListener =
        (preference, newValue) -> {
            String stringValue = newValue == null ? "" : newValue.toString();
            String k = preference.getKey();
            if (eqk(R.string.jserv_key, k)) {
                AnPrefEntries jservlist = AlbumApp.prfConfig.jservlist;
                jservlist.select(stringValue);
                preference.setTitle(jservlist.entry());
                preference.setSummary(jservlist.entryVal());

                singleton.jserv(stringValue);
            }
            else if (eqk(R.string.key_device, k)) {
                if (eq(stringValue, buff_devname) && !initing) {
                    new ComfirmDlg()
                        .dlgMsg(0, 0)
                        .msg(getString(R.string.msg_repace_devname, buff_devname, buff_device))
                        .onOk((dialog, id) -> {
                            dialog.dismiss();
                            // replace old name with new Id
                            buff_device  = null;
                        })
                        .showDlg(getActivity(), "FIXME")
                        .live(3000);
                }
                else {
                    buff_devname = stringValue;
                    buff_device  = null;
                }

                preference.setTitle(buff_device == null ?
                    stringValue : String.format("%s [%s]", stringValue, buff_device));
            }
            else if (eqk(R.string.key_home, k)) {
                if (singleton.docProfile != null)
                    singleton.docProfile.home = stringValue;
                preference.setSummary(stringValue);
            }
            return true;
        };
}
