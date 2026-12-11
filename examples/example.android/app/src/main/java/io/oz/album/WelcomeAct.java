package io.oz.album;

import static com.hbisoft.pickit.DeviceHelper.getDocDescript;
import static com.hbisoft.pickit.DeviceHelper.getMultipleDocs;
import static io.odysz.common.LangExt.bool;
import static io.odysz.common.LangExt.f;
import static io.odysz.common.LangExt.isblank;
import static io.odysz.common.LangExt.len;
import static io.odysz.common.LangExt.str;
import static io.oz.AlbumApp.prfConfig;
import static io.oz.album.webview.WebAlbumAct.Web_Intent_id;
import static io.oz.albumtier.AlbumContext.ConnState;
import static io.oz.albumtier.AlbumContext.verbose;
import static io.oz.fpick.activity.BaseActivity.IS_NEED_FOLDER_LIST;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.TextView;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.documentfile.provider.DocumentFile;
import androidx.preference.PreferenceManager;

import com.hbisoft.pickit.DeviceHelper;
import com.vincent.filepicker.Constant;

import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import io.odysz.anson.AnsonException;
import io.odysz.common.DateFormat;
import io.odysz.common.Utils;
import io.odysz.jclient.SessionClient;
import io.odysz.jclient.syn.Doclientier;
import io.odysz.jclient.syn.IFileProvider;
import io.odysz.semantic.jprotocol.AnsonMsg;
import io.odysz.semantic.jprotocol.JProtocol;
import io.odysz.semantic.tier.docs.DocsResp;
import io.odysz.semantic.tier.docs.ExpSyncDoc;
import io.odysz.semantic.tier.docs.IFileDescriptor;
import io.odysz.semantic.tier.docs.ShareFlag;
import io.oz.AlbumApp;
import io.oz.R;
import io.oz.album.client.AnPrefEntries;
import io.oz.album.client.PrefsContentActivity;
import io.oz.album.client.widgets.SynodePicker;
import io.oz.album.webview.MainFab;
import io.oz.album.webview.VWebAlbum;
import io.oz.album.webview.WebAlbumAct;
import io.oz.album.webview.WebViewJavaScriptInterface;
import io.oz.albumtier.AlbumContext;
import io.oz.albumtier.Synodomains.Credentials;
import io.oz.albumtier.SharingLocator;
import io.oz.fpick.AndroidFile;
import io.oz.fpick.PickingMode;
import io.oz.fpick.activity.AudioPickActivity;
import io.oz.fpick.activity.BaseActivity;
import io.oz.fpick.activity.ComfirmDlg;
import io.oz.fpick.activity.ImagePickActivity;
import io.oz.fpick.activity.VideoPickActivity;
import io.oz.fpick.share.MediaStoreShareProvider;
import io.oz.fpick.share.SharedIntake;
import io.oz.syndoc.client.AsynClientier;

public class WelcomeAct extends AppCompatActivity implements View.OnClickListener, JProtocol.OnError {
    // for error:
    // Class 'WelcomeAct' must either be declared abstract or implement abstract method 'addMenuProvider(MenuProvider, LifecycleOwner, State)' in 'MenuHost',
    // delete the 'build' folder

    AlbumContext clientext;

    /**
     * Preference activity starter
     */
    ActivityResultLauncher<Intent> prefStarter;
    ActivityResultLauncher<Intent> pickMediaStarter;
    ActivityResultLauncher<Intent> pickFileStarter;
    ActivityResultLauncher<Intent> webHelpStarter;
    /**
     * Storage permission for saving shared files on Android 8 - 9.
     */
    ActivityResultLauncher<String> storagePermit;

    /**
     * Shared items waiting for the storage permission.
     */
    List<Uri> sharesToSave = new ArrayList<>();
    /**
     * Shared items saved on the device, waiting for login to be backed up.
     */
    final List<IFileDescriptor> sharesToUpload = new ArrayList<>();
    MediaStoreShareProvider shareProvider;

    TextView msgv;
    AndErrorCtx errCtx;
    private boolean requiresFullscreen;
    private MainFab fab;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        clientext = AlbumContext.initWithErrorCtx(this);

        SharedPreferences sharedPrefs = PreferenceManager.getDefaultSharedPreferences(this);
        PrefsWrapper c = AlbumApp.prfConfig
                = PrefsWrapper.loadPrefs(getApplicationContext(), sharedPrefs, getString(R.string.url_landing));
        clientext.init(c.homeName, c.uid, c.pswd, c.device, c.jserv());
        // Prefs saved by older versions have no devname; don't overwrite the context's with null.
        if (!isblank(c.devname))
            clientext.devname(c.devname);

        setContentView(R.layout.welcome);
        msgv = findViewById(R.id.tv_status);

        WebView wv = findViewById(R.id.wv_welcome);
        wv.addJavascriptInterface(new WebViewJavaScriptInterface(this, (String d) -> {
            if (bool(d)) {
                requiresFullscreen = true;
                fab.collapse(false);
                findViewById(R.id.bar_home_actions).setVisibility(View.GONE);
                findViewById(R.id.tv_status).setVisibility(View.GONE);

//                WindowManager.LayoutParams attrs = getWindow().getAttributes();
//                attrs.flags |= WindowManager.LayoutParams.FLAG_FULLSCREEN;
//                getWindow().setAttributes(attrs);
                setStatusBarHidden(true);

                if (this.getSupportActionBar() != null)
                    getSupportActionBar().hide();
            } else {
                requiresFullscreen = false;
                findViewById(R.id.bar_home_actions).setVisibility(View.VISIBLE);
                findViewById(R.id.tv_status).setVisibility(View.VISIBLE);

//                WindowManager.LayoutParams attrs = getWindow().getAttributes();
//                attrs.flags &= ~WindowManager.LayoutParams.FLAG_FULLSCREEN;
//                getWindow().setAttributes(attrs);
                setStatusBarHidden(false);

                if (this.getSupportActionBar() != null)
                    getSupportActionBar().show();
            }
        }), "AndroidInterface");

        errCtx = new AndErrorCtx().context(this);

        // since 0.7.6, requires API 21 ( > 26 )
        fab = new MainFab(this);
        fab.setupFab(this);

        if (pickMediaStarter == null)
            pickMediaStarter = registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        if (result.getResultCode() == AppCompatActivity.RESULT_OK) {
                            if (clientext.state() == ConnState.Online) {
                                onMediasPicked(result);
                            } else showStatus(R.string.msg_ignore_offline);
                        }
                        reloadAlbum();
                    });

        if (pickFileStarter == null)
            pickFileStarter = registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        if (result.getResultCode() == AppCompatActivity.RESULT_OK) {
                            if (clientext.state() == ConnState.Online) {
                                onFilesPicked(result);
                            } else showStatus(R.string.msg_ignore_offline);
                        }
                        reloadAlbum();
                    });

        if (prefStarter == null)
            prefStarter = registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        if (result.getResultCode() == AppCompatActivity.RESULT_OK) {
                            showStatus(R.string.msg_login_uid, c.uid, c.device);
                        }
                        reloadAlbum();
                    });

        if (webHelpStarter == null)
            webHelpStarter = registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    result -> reloadAlbum());

        if (storagePermit == null)
            storagePermit = registerForActivityResult(
                    new ActivityResultContracts.RequestPermission(),
                    granted -> {
                        List<Uri> uris = sharesToSave;
                        sharesToSave = new ArrayList<>();
                        if (granted) saveShares(uris);
                        else showStatus(getString(R.string.msg_share_need_storage));
                    });

        try {
            if (clientext.needSetup() || AlbumApp.prfConfig.needSetup())
                // settings are cleared
                startPrefsAct();
            else
                // since 0.7.6, select a synode if the preferences have more than one
                selectSynode(R.string.t_select_synode, this::login, this::login);
        } catch (Exception e) {
            showStatus(R.string.t_login_failed, clientext.userInf.uid(), AlbumApp.prfConfig.jserv());
        }

        if (savedInstanceState == null)
            acceptShare(getIntent());
    }

    /**
     * singleTop: a share while Album is on top of its task arrives here.
     */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        acceptShare(intent);
    }

    /**
     * Files shared from other apps: saved to Download/Album (unless already on the device),
     * then backed up like picked files.
     * The shared URIs are only readable while this activity lives, so they are saved right away.
     */
    void acceptShare(Intent it) {
        if (!SharedIntake.isShare(it)) return;

        List<Uri> uris = SharedIntake.uris(it);
        if (uris.isEmpty()) {
            showStatus(getString(R.string.msg_share_no_file));
            return;
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            sharesToSave.addAll(uris);
            storagePermit.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            return;
        }
        saveShares(uris);
    }

    void saveShares(List<Uri> uris) {
        if (uris.isEmpty()) return;
        if (shareProvider == null)
            shareProvider = new MediaStoreShareProvider(this);

        showStatus(R.string.msg_share_saving, uris.size());
        new Thread(() -> {
            SharingLocator locator = new SharingLocator(shareProvider, getCacheDir());
            List<IFileDescriptor> locals = new ArrayList<>(uris.size());
            int failed = 0;
            for (Uri u : uris) {
                try {
                    locals.add(locator.localize(MediaStoreShareProvider.sharedDoc(this, u)));
                } catch (IOException | RuntimeException e) {
                    failed++;
                    Utils.warn("[Share] Can't save %s: %s", u, e.getMessage());
                }
            }
            showStatus(R.string.msg_share_saved,
                    locator.saved, shareProvider.relativeDir(), locator.existed, failed);

            synchronized (sharesToUpload) {
                sharesToUpload.addAll(locals);
            }
            uploadShares();
        }).start();
    }

    /**
     * Back up saved shares, or keep them until login succeeds.
     */
    void uploadShares() {
        ArrayList<IFileDescriptor> docs;
        synchronized (sharesToUpload) {
            if (sharesToUpload.isEmpty()) return;
            if (clientext.tier == null || clientext.state() != ConnState.Online) {
                showStatus(R.string.msg_share_wait_login, sharesToUpload.size());
                return;
            }
            docs = new ArrayList<>(sharesToUpload);
            sharesToUpload.clear();
        }

        prfConfig.currentTemplate = new ExpSyncDoc()
                .share(clientext.userInf.uid(), ShareFlag.prv.name(), new Date())
                .device(clientext.userInf.device);

        try {
            ((AsynClientier) clientext.tier.fileProvider(shareProvider))
                    .asyVideos(prfConfig.template(), docs,
                            (rx, rs, seq, total, rsp) -> {
                                showStatus(R.string.msg_templ_progress,
                                        rx, rs, total, (float) seq / total * 100);
                                return false;
                            },
                            (resps) -> {
                                @SuppressWarnings("unchecked")
                                int[] nums = Doclientier.parseErrorCodes((List<DocsResp>) resps);
                                runOnUiThread(() -> showDlg(R.string.t_synch_ok, nums[0], nums[1], nums[2]));
                                clearStatus();
                                runOnUiThread(this::reloadAlbum);
                            },
                            (c, err, args) -> {
                                if (c == AnsonMsg.MsgCode.ext) {
                                    errCtx.prepare(msgv, R.string.msg_err_duplicate);
                                    err(null, getString(R.string.msg_err_duplicate), args);
                                } else {
                                    errCtx.prepare(msgv, R.string.msg_upload_failed);
                                    err(null, getString(R.string.msg_upload_failed), err, args == null ? null : args[0]);
                                }
                            });
        } catch (AnsonException e) {
            e.printStackTrace();
            errCtx.prepare(msgv, R.string.msg_upload_failed)
                    .err(null, e.getMessage(), e.getClass().getName());
        }
    }

    @Override
    public void onConfigurationChanged(@NotNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);

//        WindowManager.LayoutParams attrs = getWindow().getAttributes();

        if (!this.requiresFullscreen)
            if (newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE) {
//                attrs.flags |= WindowManager.LayoutParams.FLAG_FULLSCREEN;
//                getWindow().setAttributes(attrs);
                setStatusBarHidden(true);

                fab.collapse(false);
                findViewById(R.id.bar_home_actions).setVisibility(View.GONE);
                if (this.getSupportActionBar() != null)
                    getSupportActionBar().hide();
            } else if (newConfig.orientation == Configuration.ORIENTATION_PORTRAIT) {
//                attrs.flags &= ~WindowManager.LayoutParams.FLAG_FULLSCREEN;
//                getWindow().setAttributes(attrs);
                setStatusBarHidden(false);

                findViewById(R.id.bar_home_actions).setVisibility(View.VISIBLE);
                if (this.getSupportActionBar() != null)
                    this.getSupportActionBar().show();
            }
    }

    /**
     * Reload album via call js function.
     */
    @SuppressLint("SetJavaScriptEnabled")
    void reloadAlbum() {
        if (clientext.tier == null || prfConfig == null)
            return;

        WebView wv = findViewById(R.id.wv_welcome);
        reloadWeb(clientext, wv, this, AssetHelper.Act_Album);
    }

    @SuppressLint("SetJavaScriptEnabled")
    public static void reloadWeb(AlbumContext singl, WebView wv, Activity act, int webId) {
        if (singl == null || singl.tier == null || singl.tier.client == null)
            return;

        SessionClient client = singl.tier.client;

        String pswd = singl.pswd();

        final VWebAlbum webView = new VWebAlbum();
        wv.setWebViewClient(webView);
        WebSettings webSettings = wv.getSettings();
        webSettings.setJavaScriptEnabled(true);
        webSettings.setDomStorageEnabled(true);

        wv.setWebViewClient(new WebViewClient() {
            public void onPageFinished(WebView view, String url) {
                if (!isblank(pswd)) {
                    String script = f("loadAlbum('%s', '%s', {legacyPDF: true, platform: 'android', serv: '%s'});",
                            client.ssInfo().uid(), pswd,
                            AlbumApp.prfConfig.jservlist.entry());
                    // singl.profiles == null ? singl.synode : singl.profiles.servId);
                    Utils.warn("\n[Load page script]: %s", script);
                    // https://www.techyourchance.com/communication-webview-javascript-android/
                    wv.evaluateJavascript(script, null);
                }
            }
        });
        String albumweb = AssetHelper.url4intent(act, webId);

        // E.g. albumweb = "http://192.168.0.3:8888/index.html?serv=info";
        if (verbose) Utils.logi("\n\nLoading home page: %s", albumweb);
        wv.loadUrl(albumweb);
    }

    /**
     * Note: Keep this method - will be implemented with UI elements in the future?
     *
     * @param template string template, R.string.id
     * @param args     for String.format()
     */
    void showDlg(int template, Object... args) {
        String msg = getString(template);
        if (/*msg != null && */ len(args) > 0) {
            msg = str(msg, args);
        }
        new ComfirmDlg()
                .dlgMsg(0, 0)
                .msg(msg)
                .onOk((dialog, id) -> dialog.dismiss())
                .showDlg(this, "")
                .live(8000);
    }

    /**
     * Log in to the synode selected in preferences.
     * If the synode can't be reached, offer to select another one, see {@link #selectSynode(int, Runnable, Runnable)}.
     *
     * @since 0.7.6, extracted for logging in after selecting a synode
     */
    void login() {
        try {
            // since 0.7.6, log in with the credentials of the selected synode's domain
            PrefsWrapper c = AlbumApp.prfConfig;
            Credentials cr = c.credentials(c.jservlist == null ? null : c.jservlist.entry(), AlbumApp.secret);
            if (cr == null) {
                // no password known for the synode: the user enters it in settings and logs in there
                showStatus(R.string.msg_enter_pswd, c.jservlist == null ? "" : c.jservlist.entry());
                startPrefsAct();
                return;
            }
            clientext.userInf.uid(cr.uid);
            clientext
                    .device(cr.device, c.devname)
                    .pswd(cr.pswd)
                    .jserv(c.jserv());

            AlbumApp.login(clientext.pswd(),
                    (client) -> {
                        runOnUiThread(this::reloadAlbum);
                        uploadShares();
                    },
                    (code, x) -> {
                        // since 0.7.6, coded rejections tell the user what to do
                        int rejected = AlbumApp.loginRejection(x);
                        if (rejected != 0)
                            runOnUiThread(() -> showDlg(rejected, AlbumApp.rejectionReasons(x)));
                        else {
                            showStatus(R.string.t_login_failed, clientext.userInf.uid(),
                                    AlbumApp.prfConfig.jserv());
                            // the synode is not reachable: try another one
                            if (code == AnsonMsg.MsgCode.exIo)
                                runOnUiThread(() -> selectSynode(R.string.t_select_other_synode, this::login, null));
                        }
                    });
        } catch (Exception e) {
            showStatus(R.string.t_login_failed, clientext.userInf.uid(), AlbumApp.prfConfig.jserv());
        }
    }

    /**
     * Let the user select the synode to log in to, from all the synodes in preferences,
     * i.e. the ones added by the user, if there are more than one; otherwise call onCancel.
     *
     * @param title    dialog's title
     * @param then     called after selecting (in the UI thread), e.g. logging in
     * @param onCancel called on cancel, or if there's no choice; can be null
     * @since 0.7.6
     */
    void selectSynode(int title, Runnable then, Runnable onCancel) {
        AnPrefEntries synodes = AlbumApp.prfConfig.jservlist;
        if (synodes == null || synodes.entries == null || synodes.entries.length <= 1) {
            if (onCancel != null) onCancel.run();
            return;
        }

        SynodePicker.show(this, title, AlbumApp.prfConfig, false,
                (ix) -> {
                    synodes.select(ix);
                    AlbumApp.prfConfig.persist();
                    then.run();
                },
                onCancel);
    }

    /**
     * The FAB's synode button: always show the synodes, and log in to the selected one,
     * unless it's the current one and already online.
     *
     * @since 0.7.6
     */
    void pickSynode() {
        AnPrefEntries synodes = AlbumApp.prfConfig.jservlist;
        if (synodes == null || synodes.entries == null || synodes.entries.length == 0) {
            startPrefsAct();
            return;
        }

        SynodePicker.show(this, R.string.t_select_synode, AlbumApp.prfConfig, true,
                (ix) -> {
                    if (ix == synodes.ix && clientext.state() == ConnState.Online)
                        return;
                    synodes.select(ix);
                    AlbumApp.prfConfig.persist();
                    clearStatus();
                    login();
                },
                null);
    }

//    /* ---------------- the speed-dial FAB, since 0.7.6 ---------------- */
//
//    /**
//     * Rows of the FAB menu, from top to bottom.
//     */
//    static final int[] fabRows = new int[]{
//            R.id.row_btn_select_synode, R.id.row_btn_pick_file,
//            R.id.row_btn_pick_audio, R.id.row_btn_pick_video, R.id.row_btn_pick_image};
//
//    /**
//     * Mini FAB and its label, pairs of (button, label).
//     */
//    static final int[][] fabItems = new int[][]{
//            {R.id.btn_select_synode, R.id.lbl_btn_select_synode},
//            {R.id.btn_pick_file, R.id.lbl_btn_pick_file},
//            {R.id.btn_pick_audio, R.id.lbl_btn_pick_audio},
//            {R.id.btn_pick_video, R.id.lbl_btn_pick_video},
//            {R.id.btn_pick_image, R.id.lbl_btn_pick_image}};
//
//    boolean fabExpanded;
//    OnBackPressedCallback fabBack;
//
//    /**
//     * Activity-private (not in PrefsWrapper): which side the FAB is docked to, and its height in fraction.
//     */
//    static final String fab_left = "fab.left", fab_y = "fab.y";
//
//    @SuppressLint("ClickableViewAccessibility")
//    void setupFab(WelcomeAct actt) {
//        FloatingActionButton fab = actt.findViewById(R.id.fab_main);
//        fab.setOnClickListener(v -> {
//            if (fabExpanded) fabCollapse(true);
//            else fabExpand();
//        });
//        fab.setOnTouchListener(new FabDragger());
//
//        // restore the dragged position, also after rotating (configChanges: no recreating)
//        View parent = findViewById(R.id.bar_home_actions);
//        parent.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
//            if (r - l != or - ol || b - t != ob - ot) {
//                fabCollapse(false);
//                restoreFabPos();
//            }
//        });
//        actt.findViewById(R.id.fab_scrim).setOnClickListener(v -> fabCollapse(true));
//
//        for (int[] item : fabItems) {
//            View btn = actt.findViewById(item[0]);
//            btn.setOnClickListener(this);
//            actt.findViewById(item[1]).setOnClickListener(v -> btn.performClick());
//        }
//
//        fabBack = new OnBackPressedCallback(false) {
//            @Override
//            public void handleOnBackPressed() {
//                fabCollapse(true);
//            }
//        };
//        getOnBackPressedDispatcher().addCallback(this, fabBack);
//        fabWake();
//    }
//
//    void fabExpand() {
//        fabExpanded = true;
//        fabBack.setEnabled(true);
//        fabWake(); // stays opaque while the menu is open
//
//        View scrim = findViewById(R.id.fab_scrim);
//        scrim.animate().cancel();
//        scrim.setVisibility(View.VISIBLE);
//        scrim.animate().alpha(1f).setDuration(180).start();
//
//        View menu = findViewById(R.id.fab_menu);
//        boolean below = placeFabMenu();
//        menu.setVisibility(View.VISIBLE);
//        float rise = getResources().getDisplayMetrics().density * 16;
//        // the nearest row (bottom) comes first
//        for (int i = fabRows.length - 1, k = 0; i >= 0; i--, k++) {
//            View row = findViewById(fabRows[i]);
//            row.animate().cancel();
//            row.setAlpha(0f);
//            row.setTranslationY(below ? -rise : rise);
//            row.animate().alpha(1f).translationY(0f)
//                    .setStartDelay(k * 30L).setDuration(160)
//                    .setInterpolator(new DecelerateInterpolator()).start();
//        }
//
//        findViewById(R.id.fab_main).animate().rotation(45f).setDuration(200)
//                .setInterpolator(new OvershootInterpolator()).start();
//    }
//
//    /**
//     * Idle fading of the main FAB: {delay ms, alpha}. Touching it (even when invisible) restores it.
//     */
//    static final float[][] fabFades = new float[][]{{15_000, 0.4f}, {20_000, 0.20f}, {25_000, 0.1f}, {30_000, 0.05f}};
//    final Handler fabFader = new Handler(Looper.getMainLooper());
//
//    /**
//     * Make the main FAB opaque, and restart the idle fading, unless the menu is open.
//     */
//    static void fabWake() {
//        View fab = actt.findViewById(R.id.fab_main);
//        if (fab == null) return;
//        fabFader.removeCallbacksAndMessages(null);
//        fabFadeTo(fab, 1f);
//        if (fabExpanded) return;
//        for (float[] f : fabFades)
//            fabFader.postDelayed(() -> fabFadeTo(fab, f[1]), (long) f[0]);
//    }
//
//    static void fabFadeTo(View fab, float alpha) {
//        if (fab.getAlpha() == alpha) return;
//        // the animator's settings are shared with rotating and docking, so set them all
//        fab.animate().alpha(alpha).setStartDelay(0).setDuration(alpha == 1f ? 150 : 600)
//                .setInterpolator(new DecelerateInterpolator()).start();
//    }

    @Override
    protected void onResume() {
        super.onResume();
        fab.fading();
    }

    @Override
    protected void onPause() {
        fab.fader.removeCallbacksAndMessages(null);
        super.onPause();
    }

//    /**
//     * Place the menu beside the main FAB, wherever it's dragged to: mini FABs aligned with the main
//     * FAB's center, labels toward the screen's center (flipped with RTL when the FAB is on the left),
//     * above the FAB, or below it if there is no room above.
//     *
//     * @return true if placed below the FAB
//     */
//    boolean placeFabMenu() {
//        View parent = findViewById(R.id.bar_home_actions);
//        View fab = findViewById(R.id.fab_main);
//        View menu = findViewById(R.id.fab_menu);
//
//        boolean left = fab.getX() + fab.getWidth() / 2f < parent.getWidth() / 2f;
//        menu.setLayoutDirection(left ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
//        menu.measure(View.MeasureSpec.makeMeasureSpec(parent.getWidth(), View.MeasureSpec.AT_MOST),
//                View.MeasureSpec.makeMeasureSpec(parent.getHeight(), View.MeasureSpec.AT_MOST));
//        int mw = menu.getMeasuredWidth(), mh = menu.getMeasuredHeight();
//
//        View mini = findViewById(R.id.btn_pick_image);
//        int miniW = mini.getMeasuredWidth() > 0 ? mini.getMeasuredWidth() : fab.getWidth();
//        float inset = (fab.getWidth() - miniW) / 2f;
//        float x = left ? fab.getX() + inset : fab.getX() + fab.getWidth() - inset - mw;
//        menu.setX(Math.max(0, Math.min(x, parent.getWidth() - mw)));
//
//        float gap = getResources().getDisplayMetrics().density * 12;
//        float y = fab.getY() - gap - mh;
//        boolean below = y < 0;
//        if (below)
//            y = Math.min(fab.getY() + fab.getHeight() + gap, parent.getHeight() - mh);
//        menu.setY(Math.max(0, y));
//        return below;
//    }
//
//    void restoreFabPos() {
//        View parent = findViewById(R.id.bar_home_actions);
//        View fab = findViewById(R.id.fab_main);
//        if (parent.getWidth() == 0 || fab.getWidth() == 0) return;
//
//        SharedPreferences p = getPreferences(MODE_PRIVATE);
//        if (!p.contains(fab_y)) return; // never dragged, stay at bottom|end
//        fab.post(() -> {
//            float[] b = fabBounds(parent, fab);
//            fab.setX(p.getBoolean(fab_left, false) ? b[0] : b[1]);
//            fab.setY(b[2] + p.getFloat(fab_y, 1f) * (b[3] - b[2]));
//        });
//    }
//
//    /**
//     * @return [minX, maxX, minY, maxY] of the main FAB, keeping the margin
//     */
//    float[] fabBounds(View parent, View fab) {
//        float m = getResources().getDimension(R.dimen.fab_margin);
//        return new float[]{m, parent.getWidth() - fab.getWidth() - m,
//                m, parent.getHeight() - fab.getHeight() - m};
//    }
//
//    /**
//     * Drags the main FAB, docking it to the nearer side on release, and saves the position.
//     * A touch without moving is a click.
//     */
//    class FabDragger implements View.OnTouchListener {
//        float dx, dy, downX, downY;
//        boolean dragging;
//        final int slop = ViewConfiguration.get(WelcomeAct.this).getScaledTouchSlop();
//
//        @Override
//        public boolean onTouch(View fab, MotionEvent e) {
//            View parent = (View) fab.getParent();
//            switch (e.getActionMasked()) {
//                case MotionEvent.ACTION_DOWN:
//                    downX = e.getRawX();
//                    downY = e.getRawY();
//                    fabWake();
//                    dx = fab.getX() - downX;
//                    dy = fab.getY() - downY;
//                    dragging = false;
//                    fab.setPressed(true);
//                    return true;
//
//                case MotionEvent.ACTION_MOVE:
//                    if (!dragging && Math.hypot(e.getRawX() - downX, e.getRawY() - downY) > slop) {
//                        dragging = true;
//                        fab.setPressed(false);
//                        fabCollapse(false);
//                    }
//                    if (dragging) {
//                        float[] b = fabBounds(parent, fab);
//                        fab.setX(Math.max(b[0], Math.min(e.getRawX() + dx, b[1])));
//                        fab.setY(Math.max(b[2], Math.min(e.getRawY() + dy, b[3])));
//                    }
//                    return true;
//
//                case MotionEvent.ACTION_UP:
//                    fab.setPressed(false);
//                    if (!dragging) {
//                        fab.performClick();
//                        return true;
//                    }
//                    float[] b = fabBounds(parent, fab);
//                    boolean left = fab.getX() + fab.getWidth() / 2f < parent.getWidth() / 2f;
//                    fab.animate().x(left ? b[0] : b[1]).setDuration(200)
//                            .setInterpolator(new DecelerateInterpolator()).start();
//                    getPreferences(MODE_PRIVATE).edit()
//                            .putBoolean(fab_left, left)
//                            .putFloat(fab_y, b[3] > b[2] ? (fab.getY() - b[2]) / (b[3] - b[2]) : 1f)
//                            .apply();
//                    return true;
//
//                case MotionEvent.ACTION_CANCEL:
//                    fab.setPressed(false);
//                    return true;
//            }
//            return false;
//        }
//    }
//
//    /**
//     * @param animate false for hiding immediately, e.g. when going fullscreen
//     */
//    void fabCollapse(boolean animate) {
//        if (!fabExpanded) return;
//        fabExpanded = false;
//        if (fabBack != null) fabBack.setEnabled(false);
//        fabWake();
//
//        View scrim = findViewById(R.id.fab_scrim);
//        View menu = findViewById(R.id.fab_menu);
//        View fab = findViewById(R.id.fab_main);
//
//        if (!animate) {
//            scrim.animate().cancel();
//            scrim.setAlpha(0f);
//            scrim.setVisibility(View.GONE);
//            menu.setVisibility(View.GONE);
//            fab.animate().cancel();
//            fab.setRotation(0f);
//            return;
//        }
//
//        scrim.animate().alpha(0f).setDuration(150)
//                .withEndAction(() -> {
//                    if (!fabExpanded) scrim.setVisibility(View.GONE);
//                }).start();
//        for (int id : fabRows)
//            findViewById(id).animate().alpha(0f).setStartDelay(0).setDuration(120).start();
//        menu.postDelayed(() -> {
//            if (!fabExpanded) menu.setVisibility(View.GONE);
//        }, 130);
//        fab.animate().rotation(0f).setDuration(180).setInterpolator(new DecelerateInterpolator()).start();
//    }

    void showStatus(int template, Object... args) {
        runOnUiThread(() -> {
            String templ = getString(template);
            if (/* templ != null && */ len(args) > 0) {
                String msg = str(templ, args);
                msgv.setText(msg);
                msgv.setVisibility(View.VISIBLE);
            }
        });
    }

    void showStatus(String msg) {
        runOnUiThread(() -> {
            if (msg != null && len(msg) > 0) {
                msgv.setText(msg);
                msgv.setVisibility(View.VISIBLE);
            }
        });
    }

    void clearStatus() {
        runOnUiThread(() -> msgv.setVisibility(View.GONE));
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_main, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.menu_settings) {
            startPrefsAct();
            return true;
        } else if (id == R.id.menu_pubs) {
            startHelpAct(AssetHelper.Act_Publishs);
            return true;
        } else if (id == R.id.menu_help) {
            startHelpAct(AssetHelper.Act_Help);
            return true;
        }

        return super.onOptionsItemSelected(item);
    }

    protected void startPrefsAct() {
        clearStatus();
        prefStarter.launch(new Intent(WelcomeAct.this, PrefsContentActivity.class));
    }

    /**
     * <a href="https://developer.android.com/training/data-storage/shared/documents-files#grant-access-directory">
     * Grant accessing directory, Android Developer</a><br/>
     * <a href="https://developer.android.com/training/data-storage/shared/documents-files#persist-permissions">
     * Persist permission, Android Developer</a>
     *
     * @param result user's selection
     */
    protected void onMediasPicked(@NonNull ActivityResult result) {
        try {
            Intent data = result.getData();
            if (data != null) {
                ArrayList<AndroidFile> list = data.getParcelableArrayListExtra(Constant.RESULT_Abstract);
                if (clientext.tier == null) {
                    clearStatus();
                    showDlg(R.string.txt_please_login);
                } else ((AsynClientier) clientext.tier
                        .fileProvider(new IFileProvider() {
                            // private String saveFolder;

                            @Override
                            public long meta(IFileDescriptor fd) throws IOException {
                                if (!(fd instanceof AndroidFile f))
                                    throw new IOException("Doc descriptor be a non-null AndroidFile instance.");

                                File file = new File(f.fullpath());
                                f.size = file.length();
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    BasicFileAttributes attr = Files.readAttributes(file.toPath(), BasicFileAttributes.class);

                                    FileTime d = attr.creationTime();
                                    f.cdate(d);
                                } else {
                                    Date d = new Date(file.lastModified());
                                    f.cdate(d);
                                }
                                return f.size;
                            }

                            @Override
                            public InputStream open(IFileDescriptor f) throws IOException {
                                // return Files.newInputStream(Paths.get(f.fullpath()));
                                return new FileInputStream(new File(f.fullpath()));
                            }
                        }))
                        .asyVideos(prfConfig.template(), list,
                                (r, rx, seq, total, rsp) -> {
                                    showStatus(R.string.msg_templ_progress,
                                            r, rx, total, (float) seq / total * 100);
                                    return false;
                                },
                                (resps) -> {
                                    clearStatus();
                                    @SuppressWarnings("unchecked")
                                    int[] nums = Doclientier.parseErrorCodes((List<DocsResp>) resps);
                                    showDlg(R.string.t_synch_ok, nums[0], nums[1], nums[2]);
                                },
                                (c, err, args) -> {
                                    if (c == AnsonMsg.MsgCode.ext) {
                                        errCtx.prepare(msgv, R.string.msg_err_duplicate);
                                        err(null, getString(R.string.msg_err_duplicate), args); // show it
                                    } else {
                                        errCtx.prepare(msgv, R.string.msg_upload_failed);
                                        err(null, getString(R.string.msg_upload_failed), err, args == null ? null : args[0]); // show it
                                    }
                                });

                WebView wv = findViewById(R.id.wv_welcome);
                wv.reload();
            }
        } catch (AnsonException e) {
            e.printStackTrace();
            errCtx.prepare(msgv, R.string.msg_upload_failed)
                    .err(null, e.getMessage(), e.getClass().getName());
        }
    }

    void onFilesPicked(ActivityResult result) {
        try {
            Intent data = result.getData();
            if (data != null) {
                DeviceHelper.init(errCtx);
                ClipData clipData = data.getClipData();
                ArrayList<IFileDescriptor> paths;

                if (clipData != null) {
                    if (verbose) for (int i = 0; i < clipData.getItemCount(); i++)
                        Utils.logi("[AlbumContext.verbose] URI: %s", clipData.getItemAt(i).getUri());
                    paths = getMultipleDocs(this, clientext.userInf.device, clipData);
                    if (verbose) Utils.logi(paths);
                } else {
                    if (verbose) {
                        Utils.logi("[AlbumContext.verbose] URI: %s\nPath: %s",
                                String.valueOf(data.getData()),
                                getDocDescript(this, clientext.userInf.device, data.getData(),
                                        Build.VERSION.SDK_INT));
                        errCtx.prepare(msgv, R.string.msg_upload_failed)
                                .err(null, "URI: %s\nPath: %s",
                                        String.valueOf(data.getData()),
                                        getDocDescript(this, clientext.userInf.device,
                                                data.getData(), Build.VERSION.SDK_INT).fullpath());
                    }
                    paths = new ArrayList<>(1);
                    paths.add(getDocDescript(this, clientext.userInf.device, data.getData(), Build.VERSION.SDK_INT));
                }

                if (clientext.tier == null) {
                    clearStatus();
                    showDlg(R.string.txt_please_login);
                } else {
                    ((AsynClientier) clientext.tier
                            .fileProvider(new IFileProvider() {
                                // private String saveFolder;
                                // https://developer.android.com/training/data-storage/shared/documents-files#examine-metadata
                                @Override
                                public long meta(IFileDescriptor fd) throws IOException {
                                    if (fd == null || !(fd instanceof AndroidFile f))
                                        throw new IOException("Doc descriptor be a non-null AndroidFile instance.");

                                    Uri returnUri = f.contentUri();

                                    try (Cursor returnCursor = getContentResolver()
                                            .query(returnUri, null, null, null, null)) {
                                        int nameIndex = returnCursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                                        int sizeIndex = returnCursor.getColumnIndex(OpenableColumns.SIZE);
                                        returnCursor.moveToFirst();
                                        f.clientname(returnCursor.getString(nameIndex));
                                        f.size = returnCursor.getLong(sizeIndex);
                                        f.mime = getContentResolver().getType(returnUri);

                                        Date lastmodify = new Date(DocumentFile.fromSingleUri(getApplicationContext(), returnUri).lastModified());
                                        f.cdate(lastmodify);

                                        if (isblank(f.folder()))
                                            f.folder(DateFormat.formatYYmm(lastmodify));
                                        return f.size;
                                    }
                                }

                                // https://developer.android.com/training/data-storage/shared/documents-files#input_stream
                                @Override
                                public InputStream open(IFileDescriptor p) throws FileNotFoundException {
                                    return getContentResolver().openInputStream(((AndroidFile) p).contentUri());
                                }
                            }))
                            .asyVideos(prfConfig.template(),
                                    paths,
                                    (rx, rs, seq, total, rsp) -> {
                                        showStatus(
                                                R.string.msg_templ_progress,
                                                rx, rs, total, (float) seq / total * 100);
                                        return false;
                                    },
                                    (resps) -> {
                                        // clearStatus();
                                        @SuppressWarnings("unchecked")
                                        int[] nums = Doclientier.parseErrorCodes((List<DocsResp>) resps);
                                        showDlg(R.string.t_synch_ok, nums[0], nums[1], nums[2]);
                                        if (nums[0] > 0)
                                            clearStatus();
                                    },
                                    (c, err, args) -> {
                                        if (c == AnsonMsg.MsgCode.ext) {
                                            errCtx.prepare(msgv, R.string.msg_err_duplicate);
                                            err(null, getString(R.string.msg_err_duplicate), args); // show it
                                        } else {
                                            errCtx.prepare(msgv, R.string.msg_upload_failed);
                                            err(null, getString(R.string.msg_upload_failed), args); // show it
                                        }
                                    });
                }

                WebView wv = findViewById(R.id.wv_welcome);
                wv.reload();
            }
        } catch (AnsonException | IOException e) {
            e.printStackTrace();
            errCtx.prepare(msgv, R.string.msg_upload_failed)
                    .err(null, e.getMessage(), e.getClass().getName());
        }
    }

    protected void startPickMedia(Class<? extends BaseActivity> act) {
        clearStatus();

        Intent intt = new Intent(this, act);
        intt.putExtra(Constant.MAX_NUMBER, 99);
        intt.putExtra(IS_NEED_FOLDER_LIST, true);
        intt.putExtra(Constant.PickingMode,
                clientext.state() == ConnState.Disconnected ?
                        PickingMode.disabled : PickingMode.limit99);

        prfConfig.currentTemplate = new ExpSyncDoc()
                .share(clientext.userInf.uid(), ShareFlag.publish.name(), new Date())
                .device(clientext.userInf.device);

        pickMediaStarter.launch(intt);
    }

    /**
     * Start help activities, etc.
     */
    protected void startHelpAct(int action) {
        Intent intent = new Intent(this, WebAlbumAct.class);
        intent.putExtra(Web_Intent_id, action);
        webHelpStarter.launch(intent);
    }

    @Override
    public void onClick(@NonNull View v) {
        int id = v.getId();
        fab.collapse(false);

        if (id == R.id.btn_select_synode)
            pickSynode();
        else if (id == R.id.btn_pick_image)
            startPickMedia(ImagePickActivity.class);
        else if (id == R.id.btn_pick_video)
            startPickMedia(VideoPickActivity.class);
        else if (id == R.id.btn_pick_audio)
            startPickMedia(AudioPickActivity.class);
        else if (id == R.id.btn_pick_file) {
            // TODO: a simple synchronized files report, startPicking(NormalFilePickActivity.class);
            Intent intent = new Intent(Intent.ACTION_PICK, MediaStore.Video.Media.EXTERNAL_CONTENT_URI);

            //  In this example we will set the type to video
            intent.setType("application/*");
            intent.setAction(Intent.ACTION_GET_CONTENT);
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            intent.putExtra("return-data", true);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR2) {
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

            // Notes MVP:
            // file picking currently has no such an activity like ImagePickAdapter, hence no getTemplate() implementateion
            // prfConfig.using(act);
            prfConfig.currentTemplate = new ExpSyncDoc()
                    .share(clientext.userInf.uid(), ShareFlag.prv.name(), new Date())
                    .device(clientext.userInf.device);

            pickFileStarter.launch(intent);
        }
    }

    @Override
    public void err(AnsonMsg.MsgCode ok, String msg, String... args) {
        runOnUiThread(() -> {
            String m = msg;
            try {
                m = f(msg, (Object[]) args);
            } catch (Exception ignored) {
            }
            msgv.setText(m);
            msgv.setVisibility(View.VISIBLE);
        });
    }

    private void setStatusBarHidden(boolean hide) {
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());

        if (hide) {
            controller.hide(WindowInsetsCompat.Type.statusBars());
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars());
        }
    }
}
