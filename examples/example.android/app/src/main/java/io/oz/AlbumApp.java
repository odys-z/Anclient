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
import io.odysz.semantics.x.SemanticException;
import io.oz.album.PrefsWrapper;
import io.oz.albumtier.AlbumContext;

public class AlbumApp extends Application {

    public static PrefsWrapper prfConfig;
    public static Context context;

    public AlbumApp() {
        super();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        context = getApplicationContext();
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

                Utils.logi("Profile replied by login,\nsession:%s\nprofile:%s",
                        client.ssInfo().toBlock(), prf == null ? null : prf.toBlock());

                if (prf == null || isblank(prf.webroot)) {
                    onErr.err(MsgCode.exGeneral, context.getString(R.string.log_prof_err));
                    return;
                }

                // save the device id replied by the synode, and the profile
                SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(context);
                prfConfig.device(clientext).policy2Prefs(sharedPref, prf);

                clientext.jserv(prfConfig.jserv());
                if (onOk != null)
                    onOk.ok(client);
            }
            else if (AlbumContext.verbose)
                Utils.warn("####################\n[AlbumContext.verbose] Application logged in without updating settings.");
        }, onErr);
    }
}
