package io.oz;

import static io.odysz.common.LangExt.isblank;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

import java.io.IOException;
import java.security.GeneralSecurityException;

import io.odysz.anson.Anson;
import io.odysz.common.Utils;
import io.odysz.jclient.Clients;
import io.odysz.semantic.jprotocol.JProtocol;
import io.odysz.semantic.jprotocol.AnsonMsg.MsgCode;
import io.odysz.semantic.tier.docs.DocProfile;
import io.odysz.semantic.tier.docs.DocsException;
import io.odysz.semantics.x.SemanticException;
import io.oz.album.KeystoreSecret;
import io.oz.album.PrefsWrapper;
import io.oz.albumtier.AlbumContext;
import io.oz.albumtier.ISecret;

public class AlbumApp extends Application {

    public static PrefsWrapper prfConfig;

    /** Sealing passwords saved per domain, see PrefsWrapper#domains. @since 0.7.6 */
    public static ISecret secret;
    public static Context context;

    public AlbumApp() {
        super();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        context = getApplicationContext();
        secret = new KeystoreSecret();
    }

    /**
     * Compound handling of login and settings updating.
     *
     * <p>Since 0.7.6, the login (regist_login) replies the profile, AlbumContext.docProfile,
     * with the device id and the album web root, saved here into the preferences.
     * Before, the profile was loaded with a second request, r/prefs.</p>
     */
    public static void login(String pswd, Clients.OnLogin onOk, JProtocol.OnError onErr)
            throws GeneralSecurityException, IOException, SemanticException {
        AlbumContext clientext = AlbumContext.initWithErrorCtx(null);
        clientext
            .pswd(pswd)
            .login((client) -> {
            if (context != null) {
                Anson.verbose = AlbumContext.verbose;
                DocProfile prf = clientext.docProfile;

                try {
                    Utils.logi("Profile replied by login,\nsession:%s\nprofile:%s",
                            client.ssInfo().toBlock(), prf == null ? null : prf.toBlock());
                } catch (Exception e) { e.printStackTrace(); }

                if (prf == null || isblank(prf.webroot)) {
                    onErr.err(MsgCode.exGeneral, context.getString(R.string.log_prof_err));
                    return;
                }

                // save the device id replied by the synode, and the profile
                SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(context);
                prfConfig.device(clientext)
                         .saveDomain(clientext, prf, secret)
                         .policy2Prefs(sharedPref, prf);

                clientext.jserv(prfConfig.jserv());
                if (onOk != null)
                    onOk.ok(client);
            }
            else if (AlbumContext.verbose)
                Utils.warn("####################\n[AlbumContext.verbose] Application logged in without updating settings.");
        }, onErr);
    }

    /**
     * The message of a coded login rejection, replied by synodes (since 0.8.4) with MsgCode.ext,
     * see DocsException.UpgradeClient, DeviceNotSynced, DeviceUnknown and DevnameUsed.
     * The error callback's args are [code, reason-0, reason-1, ...], see
     * Clients.asyRegistLogin(), and the reasons are the message's format arguments.
     *
     * @param c error code
     * @param args error callback's args
     * @return the message's string id, or 0 if not a coded rejection
     * @since 0.7.6
     */
    public static int loginRejection(MsgCode c, String... args) {
        if (c != MsgCode.ext || args == null || args.length == 0)
            return 0;
        int code;
        try { code = (int) Double.parseDouble(args[0]); }
        catch (Exception e) { return 0; }

        return code == DocsException.UpgradeClient   ? R.string.msg_upgrade_client
             : code == DocsException.DeviceNotSynced ? R.string.msg_dev_not_synced
             : code == DocsException.DeviceUnknown   ? R.string.msg_dev_unknown
             : code == DocsException.DevnameUsed     ? R.string.msg_devname_used
             : 0;
    }

    /**
     * @param args error callback's args, [code, reason-0, reason-1, ...]
     * @return the reasons, as format arguments of {@link #loginRejection(MsgCode, String...)}'s message
     */
    public static Object[] rejectionReasons(String... args) {
        return args == null || args.length <= 1 ? new Object[0]
             : java.util.Arrays.copyOfRange((Object[]) args, 1, args.length);
    }
}
