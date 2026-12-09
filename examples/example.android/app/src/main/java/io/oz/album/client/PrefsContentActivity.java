package io.oz.album.client;

import io.oz.albumtier.Synodomains.Credentials;
import static io.odysz.common.LangExt.eq;
import static io.odysz.common.LangExt.f;
import static io.odysz.common.LangExt.ifnull;
import static io.odysz.common.LangExt.isblank;
import static io.odysz.common.LangExt.len;
import static io.odysz.semantic.jprotocol.AnsonMsg.MsgCode;
import static io.oz.AlbumApp.prfConfig;
import static io.oz.album.webview.WebAlbumAct.Web_Intent_id;
import static io.oz.albumtier.AlbumContext.sysuri;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Bundle;
import android.util.Log;
import android.view.MenuItem;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.Preference;

import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Objects;

import io.odysz.common.LangExt;
import io.odysz.jclient.Clients;
import io.odysz.semantic.jprotocol.JProtocol;
import io.odysz.semantics.x.SemanticException;
import io.oz.AlbumApp;
import io.oz.R;
import io.oz.album.AssetHelper;
import io.oz.album.webview.WebAlbumAct;
import io.odysz.semantic.tier.docs.DocProfile;
import io.oz.albumtier.AlbumContext;
import io.oz.albumtier.Synodomains;
import io.oz.fpick.activity.ComfirmDlg;

/**
 * @since 0.3.0
 */
public class PrefsContentActivity extends AppCompatActivity implements JProtocol.OnError {
    static AlbumContext singleton;

    /** uid in preference */
    static String oldUid;
    final AlbumPreferenceFragment prefFragment = new AlbumPreferenceFragment();

    /**
     * Buffered device id for registering or applying when user loading old names or updating
     * TextEdit. The device name is intended to be a new one if {@link #buff_devname} is null.
     */
    static String buff_device;

    /** @see #buff_device */
    static String buff_devname;
    private ActivityResultLauncher<Intent> hlpDevice;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        singleton = AlbumContext.initWithErrorCtx(this);
        if (singleton == null)
            oldUid = null;
        else
            oldUid = singleton.userInf.uid();

        Objects.requireNonNull(getSupportActionBar()).setDisplayHomeAsUpEnabled(true);
        getSupportFragmentManager()
                .beginTransaction()
                .replace(android.R.id.content, prefFragment)
                .commit();

        // https://issuetracker.google.com/issues/146166988/resources
        // this.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LOCKED);
        this.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);

        this.hlpDevice = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), r -> {} );
    }

    @Override
    protected void onResume() {
        super.onResume();
        this.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
    }

    public void onTestConn(View btn) {
        singleton.tier.asyPing(
            (m) -> {
                confirm(R.string.msg_conn_ok, 3000);
            },
            (c, m, a) -> {
                new ComfirmDlg()
                        .dlgMsg(f("%s\ncode: %s\n%s", getString(R.string.msg_conn_err), c.name(), m), 0)
                        .onOk((dialog, id) -> {
                            dialog.dismiss();
                        })
                        .showDlg(this, "")
                        .live(8000);
            });
    }

    public void onAddJserv(View btn) {
        IntentIntegrator intentIntegrator = new IntentIntegrator(this);
        intentIntegrator.initiateScan();
    }

    /**
     * On qr-scanning results.
     * For content format, see {@link AnPrefEntries#insert(String, int)}
     * @param requestCode
     * @param resultCode
     * @param data
     */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        IntentResult intentResult = IntentIntegrator.parseActivityResult(requestCode, resultCode, data);
        if (intentResult != null) {
            String content = intentResult.getContents();
            if (content != null) {
                String format  = intentResult.getFormatName();
                if (eq(format, "QR_CODE")) {
                    AnPrefEntries jsvEnts = prfConfig.jservs();
                    if (jsvEnts.insert(content, getResources().getInteger(R.integer.max_jserv_entries))) {
                        prefFragment.listJserv.setEntries(jsvEnts.entries);
                        prefFragment.listJserv.setEntryValues(jsvEnts.entVals);

                        prefFragment.listJserv.setValue(jsvEnts.entryVal());
                        prefFragment.listJserv.setTitle(jsvEnts.entry());
                        prefFragment.listJserv.setSummary(jsvEnts.entryVal());

                        // Have clients using temporary jserv root.
                        singleton.jserv(jsvEnts.entryVal());
                    }
                    else err(MsgCode.exGeneral, getString(R.string.unknown_qrcontent));
                }
                else err(MsgCode.exGeneral, getString(R.string.unknown_qrformat, format));
            }
        }
        else
            super.onActivityResult(requestCode, resultCode, data);
    }

    public void onLogin(View btn) {
        if (isblank(singleton.pswd())) {
            confirm(R.string.err_empty_pswd, 3000);
            return;
        }
        else if (isblank(singleton.userInf.uid())) {
            confirm(R.string.err_empty_uid, 3000);
            return;
        }
        try {
            // the device of the selected synode's domain, if logged in before; none for a new domain
            Credentials cr = prfConfig.credentials(prfConfig.jservlist == null ? null : prfConfig.jservlist.entry(), AlbumApp.secret);
            singleton.device(cr == null ? null : cr.device, prfConfig.devname);

            AlbumApp.login(singleton.pswd(), (client) -> {
                prfConfig.persist();
                confirmFormat(R.string.login_succeed, 3000, singleton.docProfile.webroot);
            }, loginErr);
        } catch (Exception e) {
            Log.e(sysuri, e.getClass().getName() + e.getMessage());
            showErrConfirm.err(MsgCode.exGeneral,
                getString(R.string.err_pref_login, e.getClass().getName(), e.getMessage()));
        }
    }

    /**
     * Login errors: coded rejections (since 0.7.6), see {@link AlbumApp#loginRejection(SemanticException)},
     * tell the user what to do; others are shown by {@link #showErrConfirm}.
     * A device id the synode doesn't know (DeviceUnknown) can be reset here, see {@link #resetDevice()}.
     */
    Clients.OnErrx loginErr = (c, x) -> {
        int rejected = AlbumApp.loginRejection(x);
        if (rejected == R.string.msg_dev_unknown)
            runOnUiThread(() -> new AlertDialog.Builder(this)
                .setMessage(getString(rejected, AlbumApp.rejectionReasons(x)))
                .setPositiveButton(R.string.btn_reset_device, (dialog, which) -> resetDevice())
                .setNegativeButton(android.R.string.cancel, (dialog, which) -> dialog.dismiss())
                .show());
        else if (rejected != 0)
            errorDlg(getString(rejected, AlbumApp.rejectionReasons(x)), 0);
        else this.showErrConfirm.err(c, x.getMessage());
    };

    /**
     * Clear the device id of the selected synode's domain, which the synode rejected, keeping the
     * device name, so that saving the device name registers this device again (regist_login).
     * @since 0.7.6
     */
    void resetDevice() {
        String synode = prfConfig.jservlist == null ? null : prfConfig.jservlist.entry();
        DocProfile p = prfConfig.synprofile(synode);
        Synodomains.resetDevice(prfConfig.domains, p == null ? null : p.domain);
        if (p != null && p.device != null)
            p.device.id = null;
        prfConfig.device = null;     // preferences before 0.7.6

        buff_device  = null;
        buff_devname = prfConfig.devname;
        singleton.device(null, prfConfig.devname);
        prfConfig.persist();

        Toast.makeText(this, R.string.msg_dev_reset, Toast.LENGTH_LONG).show();
        recreate();                  // the device name is editable again, with the register button
    }

    /**
     * Register, restore or rename the device, then deep write preference: device.
     *
     * <p>Since 0.7.6, this is a login with regist_login: the synode finds the device of
     * {@link #buff_device}, or restores the user's device named {@link #buff_devname}, or
     * registers a new one, and renames it if the name is changed. The old request for
     * registering devices is refused by synodes since 0.8.4.</p>
     *
     * @param btn clicked button
     */
    public void onRegisterDevice(View btn) {
        if (LangExt.isblank(buff_devname)) {
            confirm(R.string.msg_blank_device, 3000);
            return;
        }
        if (isblank(singleton.pswd())) {
            confirm(R.string.err_empty_pswd, 3000);
            return;
        }

        singleton.device(buff_device, buff_devname);
        try {
            AlbumApp.login(singleton.pswd(), (client) -> {
                // AlbumApp.login() has saved the device replied by the synode
                final String devid = singleton.device.id;
                final String nm = singleton.device.devname;
                buff_device  = devid;
                buff_devname = nm;

                // This callback runs in the network thread.
                runOnUiThread(() -> prefFragment.showRegistered(devid, nm));
            }, loginErr);
        } catch (Exception e) {
            Log.e(sysuri, e.getClass().getName() + e.getMessage());
            showErrConfirm.err(MsgCode.exGeneral,
                getString(R.string.err_pref_login, e.getClass().getName(), e.getMessage()));
        }
    }

    /**
     * @param btn clicked button
     * @since 0.7.0.6
     */
    public void onRestoreDev(View btn) {
        if (singleton.state() != AlbumContext.ConnState.Online || singleton.userInf == null) {
            confirm(R.string.msg_log4device, 5000);
            return;
        }

        try {
            singleton.tier.asyAvailableDevices( (resp) -> {
                try {
                    final String[] oldevId = resp.rs(0).toArr("device").toArray(new String[] {});
                    final String[] oldevnm = resp.rs(0).toArr("devname").toArray(new String[] {});
                    if (len(oldevId) <= 0) {
                        confirm(R.string.msg_no_used_dev, 3000);
                        return;
                    }

                    runOnUiThread(() -> {
                        AlertDialog.Builder builder = new AlertDialog.Builder(this);
                        String uname = (String) resp.data().get("owner-name");
                        String org   = (String) resp.data().get("org");
                        String dev_usedby = getString(R.string.dev_usedby, uname, ifnull(org, ""));
                        builder.setTitle(dev_usedby)
                            .setNegativeButton("Cancel", (dialog, which) -> { })
                            .setSingleChoiceItems(oldevnm, 0, (dialog, which) -> {
                                buff_device  = oldevId[which];
                                buff_devname = oldevnm[which];
                                updateTitle(
                                        prefFragment.findpref(R.string.key_device),
                                        String.format("%s [%s]", buff_devname, buff_device));

                                updateSummery(prefFragment.findpref(R.string.key_device), dev_usedby);
                                dialog.dismiss();
                            });

                        AlertDialog dialog = builder.create();
                        dialog.show();
                    });
                } catch (SQLException e) {
                    throw new RuntimeException(e);
                } });
        } catch (IOException | SemanticException e) {
            errorDlg(e.getMessage(), 0);
        }
    }

    public void onHelpDeviceId(View btn) {
        Intent intent = new Intent(this, WebAlbumAct.class);
        intent.putExtra(Web_Intent_id, AssetHelper.Act_HelpDevice);

        hlpDevice.launch(intent);
    }

    /**
     * Set text into EditText's summery, running in ui thread.
     *
     * @param p of which summery to be updated
     * @param s  summery text
     */
    void updateSummery(Preference p, String s) { runOnUiThread(() -> p.setSummary(s)); }

    void updateTitle(Preference p, String s) { runOnUiThread(() -> p.setTitle(s)); }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
        }
        return super.onOptionsItemSelected(item);
    }

    //////////////////////////////// new confirm dialog pattern ////////////////////////////////////

    /**
     * common function for error handling
     */
    JProtocol.OnError showErrConfirm = (c, t, args) ->
            errorDlg(String.format("Code: %s\n%s", c, String.format(t, (Object[])args)), 5000);

    @Override
    public void err(MsgCode c, String msg, String... args) {
        errorDlg(String.format(msg, (Object[]) (args == null ? new String[]{"", ""} : args)), 0 );
    }

    void errorDlg(String msg, int live) {
        new ComfirmDlg()
                .dlgMsg(0, 0)
                .msg(msg)
                .onOk((dialog, id) -> {
                    dialog.dismiss();
                })
                .showDlg(this, "")
                .live(live);
    }

    void confirm(int msgid, int live, int... msgOk) {
        ComfirmDlg.confirm(this, msgid, live, msgOk);
    }

    void confirmFormat(int strid, int live, Object... formatArgs) {
        ComfirmDlg.confirmFormat(this, strid, live, formatArgs);
    }
}