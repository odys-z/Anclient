package io.oz.album;

import static io.odysz.common.LangExt.isNull;
import static io.odysz.common.LangExt.isblank;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;

import androidx.preference.ListPreference;

import java.io.IOException;
import java.util.HashMap;

import io.odysz.anson.Anson;
import io.odysz.anson.AnsonField;
import io.odysz.anson.AnsonException;
import io.odysz.common.LangExt;
import io.odysz.semantic.tier.docs.ExpSyncDoc;
import io.oz.R;
import io.oz.album.client.AnPrefEntries;
import io.odysz.semantic.tier.docs.DocProfile;
import io.oz.albumtier.AlbumContext;
import io.oz.albumtier.ISecret;
import io.oz.albumtier.Synodomains;
import io.oz.albumtier.Synodomains.Credentials;
import io.oz.anclient.app.DomainSettings;

/**
 * Wrapper of shared preference, for wrapping unstructured data for business layer,
 * a data wrapper for avoid manage local preferences everywhere.
 * <h5>Small Argument</h5>
 * <p>Unstructured data, e. g. local configurations like {@link SharedPreferences} can be quick shift
 * into a way of violating OOP principals of encapsulation, by accessing a data copy everywhere.</p>
 * @since 0.3.0
 * @since 0.4.0 this data also manages uploading file's template, e.g. share-flag and folder.
 *
 * Data type for saving preferences in Android. See
 * <a href='https://odys-z.github.io/docsync/issues.html#android-preferenceedit-saves-violate-oop-encapsulation-principle'>
 *     the issue with PreferenceEdit</a>.
 * <p>Do not confused with {@link io.odysz.semantic.tier.docs.DocProfile}, the server's profile.</p>
 */
public class PrefsWrapper extends Anson {
    public String homeName;

    /** Anson string for load and save {@link SharedPreferences} */
    public AnPrefEntries jservlist;
    public String uid;
    public String device;
    public String devname;
    public String albumroot;
    /**
     * The password entered in settings, kept in memory only: never saved (ignoreTo).
     * Read once from preferences saved before 0.7.6, which had it in plain text, for the first
     * login, after which it's sealed into {@link #domains}.
     */
    @AnsonField(ignoreTo = true)
    public String pswd;

    /**
     * The profiles replied by synodes' logins, keyed by the synode entries in {@link #jservlist},
     * for showing synodes by org and domain (the scanned list has only synode ids and jservs).
     * A synode never logged in has no profile here.
     * @since 0.7.6
     */
    public HashMap<String, DocProfile> synprofiles;

    /**
     * Settings per domain: the user, the sealed password and the device, saved after each
     * successful login, see {@link #saveDomain(AlbumContext, DocProfile, ISecret)}.
     * Since then, {@link #pswd} is only the password entered in settings, in memory, not confirmed by a login yet.
     * @since 0.7.6
     */
    public HashMap<String, DomainSettings> domains;

    /** key to persist preference */
    private static final String json_k = "json";

    private String landingUrl;


    /**
     * Options' template for an uploading doc's, such as share-flags, etc.
     */

    ExpSyncDoc currentTemplate;

    static public PrefsWrapper loadPrefs(Context ctx, SharedPreferences sharedPref, String... landingUrl) {

        PrefsWrapper config = null;
        try {
            config = (PrefsWrapper) Anson.fromJson(sharedPref.getString(json_k,
                    "{\"type\":\"io.oz.album.PrefsWrapper\"}"));
            config.sharedpref = sharedPref;

            // since 0.7.6, passwords are not saved in plain text: remove the one saved by the
            // settings' password field before 0.7.6 (it's not persistent any more)
            sharedPref.edit().remove(ctx.getString(R.string.pswd_key)).apply();

            if (config.jservlist == null) {
                Resources r = ctx.getResources();
                config.jservlist = new AnPrefEntries(
                                r.getStringArray(R.array.jserv_entries),
                                r.getStringArray(R.array.jserv_entvals));
            }
        } catch (AnsonException e) {
            Resources r = ctx.getResources();
            config = new PrefsWrapper(sharedPref);
            config.jservlist = new AnPrefEntries(
                    r.getStringArray(R.array.jserv_entries),
                    r.getStringArray(R.array.jserv_entvals));
        } catch (Exception e) {
            e.printStackTrace();
        }

        if (isblank(config.albumroot) && !isNull(landingUrl))
            config.albumroot = landingUrl[0];

        else
            config.albumroot = ctx.getResources().getString(R.string.url_landing);

        return config;
    }

    /**
     * Save the server's profile, replied by the login, and persist.
     * @since 0.7.6, with DocProfile, replacing album Profiles loaded with r/prefs
     */
    public void policy2Prefs(SharedPreferences sharedPref, DocProfile profile) {
        albumroot  = profile.webroot;
        landingUrl = profile.home;

        // the synode just logged in, to be shown in its org and domain
        String synode = jservlist == null ? null : jservlist.entry();
        if (!isblank(synode)) {
            if (synprofiles == null) synprofiles = new HashMap<>();
            synprofiles.put(synode, profile);
        }

        persist();
    }

    /**
     * Write jservs list through shared preferences.
     *
     * @return this
     */
    public PrefsWrapper jservs(AnPrefEntries anlist) {
        this.jservlist = anlist;
        return this;
    }

    public AnPrefEntries jservs() {
        return this.jservlist;
    }

    /**
     * Get jservs[index = 0]
     * @return jserv
     */
    public String jserv(int ... index) {
        if (isNull(jservlist)) return "";
        if (isNull(index))
            return jservlist.ix < 0 ? jservlist.entVals[0] : jservlist.entVals[jservlist.ix];
        else
            return jservlist.entVals[index[0]];
    }

    /**
     * Save the domain's user, sealed password and device after a successful login, and clear the
     * plain password (migrated from preferences before 0.7.6, or just entered).
     * @param ctx logged in
     * @param prf the login reply
     * @param secret
     * @return this (not persisted)
     * @since 0.7.6
     */
    public PrefsWrapper saveDomain(AlbumContext ctx, DocProfile prf, ISecret secret) {
        if (domains == null) domains = new HashMap<>();
        if (Synodomains.save(domains, prf, ctx.userInf.uid(), ctx.pswd(), jserv(), secret) != null)
            pswd = null;
        return this;
    }

    /**
     * Credentials for logging in to a synode: its domain's, saved by a successful login before
     * (the synode's last login reply tells the domain). Otherwise, the user id and the password
     * entered in settings in this session, if any, with no device for a domain not known yet.
     *
     * @param synode an entry of {@link #jservlist}
     * @param secret
     * @return credentials, or null if no password is known: the user must enter it in settings.
     * @since 0.7.6
     */
    public Credentials credentials(String synode, ISecret secret) {
        DocProfile p = synprofile(synode);
        Credentials c = Synodomains.credentials(domains, p == null ? null : p.domain, secret);
        if (c != null && !isblank(c.pswd))
            return new Credentials(isblank(c.uid) ? uid : c.uid, c.pswd, c.device);

        if (isblank(pswd) || isblank(uid))
            return null;
        // the domain's device, if the sealed password just can't be opened; for preferences
        // before 0.7.6 (no domains yet), the only device registered; otherwise none yet
        return new Credentials(uid, pswd,
                c != null ? c.device : domains == null || domains.isEmpty() ? device : null);
    }

    public String pswd() {
        return pswd == null ? "" : pswd;
    }

    public PrefsWrapper device(AlbumContext singleton) {
        device = singleton.device.id;
        devname = singleton.device.devname;
        return this;
    }

    public boolean needSetup() {
        return LangExt.isblank(jserv(), "/", ".", "http://", "https://", "https?://localhost");
    }

    public PrefsWrapper selectDefaultJserv(ListPreference listJserv) {
        if (jservlist.ix < 0) {
            jservlist.ix = 0;
        }

        AlbumContext.initWithErrorCtx(null).jserv(jservlist.select(jservlist.ix));

        listJserv.setValueIndex(jservlist.ix);
        listJserv.setTitle(jservlist.entry());
        listJserv.setSummary(jservlist.entryVal());
        return this;
    }

    /**
     * @param synode an entry of {@link #jservlist}
     * @return the profile replied by the synode's last login, or null if never logged in
     * @since 0.7.6
     */
    public DocProfile synprofile(String synode) {
        return synprofiles == null || synode == null ? null : synprofiles.get(synode);
    }

    public ExpSyncDoc template() {
        return currentTemplate;
    }

    @AnsonField(ignoreTo = true, ignoreFrom = true)
    SharedPreferences sharedpref;


    /** For Anson deserialization, don't delete */
    public PrefsWrapper() { }

    public PrefsWrapper(SharedPreferences sharedPref) {
        this.sharedpref = sharedPref;
    }

    public PrefsWrapper persist() {
        if (sharedpref != null) {
            SharedPreferences.Editor editor = sharedpref.edit();
            try {
                editor.putString(json_k, toBlock());
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
            editor.apply();
        }
        return this;
    }
}
