package io.oz.albumtier;

import static io.odysz.common.LangExt.isblank;
import static io.odysz.common.LangExt.mustnonull;

import java.io.IOException;
import java.security.GeneralSecurityException;

import io.odysz.anson.Anson;
import io.odysz.anson.AnsonException;
import io.odysz.jclient.Clients;
import io.odysz.jclient.tier.ErrorCtx;
import io.odysz.semantic.jprotocol.AnsonMsg;
import io.odysz.semantic.jprotocol.JProtocol.OnError;
import io.odysz.semantic.jprotocol.JProtocol.OnOk;
import io.odysz.semantic.tier.docs.Device;
import io.odysz.semantic.tier.docs.DocProfile;
import io.odysz.semantics.SessionInf;
import io.odysz.semantics.x.SemanticException;
import io.oz.album.peer.SynDocollPort;
import io.oz.syndoc.client.AsynClientier;

/**
 * Album client context.
 */
public class AlbumContext {

    public static boolean verbose = false;

    /**
     * The user's family (org), as configured. Since 0.7.6 the server's profile is {@link #docProfile}.
     */
    public String family;

    /**
     * The profile replied by the synode for the last login, see
     * {@link io.odysz.semantic.jsession.AnSessionReq.A#registLogin}, with the domain, the synode
     * and the device, whose id is to be saved by the client per domain, and the org's home page,
     * the album web root and the synode's jserv (loaded with r/prefs after login before 0.7.6).
     * @since 0.7.6
     */
    public DocProfile docProfile;

    /**
     * <p>Design Notes:</p>
     * Since AlbumContext is designed not to depends on Android packages and using jserv is a must,
     * this value is designed to be use as a variable without being persisted, and without a get method.
     */
    String jserv;

    public boolean needLogin() {
        return tier != null && state() == AlbumContext.ConnState.Online;
    }

    public enum ConnState { Online, Disconnected, LoginFailed }

    static AlbumContext instance;

    /** To be localized */
    public static final String sysuri = "/album/sys";

    public static final String synuri = "/album/syn";

    public OnError errCtx;

    static {
        AnsonMsg.understandPorts(SynDocollPort.docoll);
        Anson.verbose = false;
    }

    private String pswd;
    public String pswd() { return pswd; }
    public AlbumContext pswd(String pswd) {
        this.pswd = pswd;
        return this;
    }

    /**
     * @param err can be ignored if no error message to show
     * @return single instance
     * @since 0.7.1
     */
    public static AlbumContext initWithErrorCtx(OnError err) {
        if (instance == null)
            instance = new AlbumContext();

        if (err != null)
            instance.errCtx = err;

        return instance;
    }

    /**
     * Needing setting user info.
     * This method need to be called together with pref wrapper's checking jserv.
     * @return true if user info is empty.
     * @since 0.3.0
     * @see #jserv
     * jserv design notes
     */
    public boolean needSetup() {
        return isblank(jserv, "/", ".", "http://", "https://")
                || isblank(userInf.device, "/", ".")
                || isblank(userInf.uid());
    }

    /** When this is null, means not logged in */
	public AsynClientier tier;

    public SessionInf userInf;

    ConnState state;
    public ConnState state() { return state; }

    public AlbumContext() {
        state = ConnState.Disconnected;
        device = new Device();
    }

	public AlbumContext(ErrorCtx ctx) {
		this.errCtx = ctx;
        device = new Device();
	}

	/**
     * Init with preferences. Not login yet.
     *
     * @param device the device id registered in the domain, or null if not registered yet.
     * The device name is the same, unless set by {@link #devname(String)}.
     */
    public AlbumContext init(String family, String uid, String pswd, String device, String jservroot) {
        this.family = family;
        userInf = new SessionInf(null, uid);
        userInf.device = device;
        this.pswd = pswd;
        this.device.id = device;
        // this.device.synode0 = device;
        // this.device.devname = f("%s[%s]", device, userInf.userName());
        this.device.devname = device;

        jserv = jservroot;
        Clients.init(jservroot, false);

        try {
            tier = new AsynClientier(sysuri, synuri, new ErrorCtx() {
                @Override
                public void err(AnsonMsg.MsgCode code, String msg, String ... args) {
                    mustnonull(errCtx, msg);
                    errCtx.err(code, msg, args);
                } });
        } catch (SemanticException | IOException e) {
            throw new RuntimeException(e);
        }
        return this;
    }

    /**
     * Set the device name for registering the device, see {@link #login(Clients.OnLogin, OnError)}.
     * @param name
     * @return this
     * @since 0.7.6
    public AlbumContext devname(String name) {
        device.devname = name;
        return this;
    }
     */

    /**
     * Log in with {@link io.odysz.semantic.jsession.AnSessionReq.A#registLogin}, by calling
     * {@link AsynClientier#asyRegistLogin(String, String, String, String, Clients.OnLogin, OnError)}.
     *
     * <p>The synode finds, restores or registers the device, and replies its id and the
     * {@link #docProfile}. On success, the device id is updated in {@link #userInf} and the
     * device, to be saved in the client's settings for the domain.</p>
     *
     * <p><b></b>Note:</b><br>
     * For Android client, don't call this directly. Call App's login instead.</p>
     * @return this
     */
	AlbumContext login(String uid, String pswd, Clients.OnLogin onOk, OnError onErr)
            throws AnsonException {

        Clients.init(jserv, verbose);

        tier.asyRegistLogin(uid, pswd, isblank(device.id) ? null : device.id, device.devname,
                (client) -> {
                    // since 0.7.6, the device id is decided by the synode
                    device.id = client.ssInfo().device;
                    userInf.device = device.id;
                    if (client.profile() instanceof DocProfile) {
                        docProfile = (DocProfile) client.profile();
                        if (docProfile.device != null) {
                            device.synode0 = docProfile.device.synode0;
                            device.devname = docProfile.device.devname;
                        }
                    }

				    state = ConnState.Online;
				    client.openLink(sysuri, onHeartbeat, onLinkBroken, 19900); // 4 times failed in 3 min
				    onOk.ok(client);
                },
                (c, r, args) -> {
                    state = ConnState.LoginFailed;
                    onErr.err(c, r, args);
                } );
        return this;
    }

    public void login(Clients.OnLogin onOk, OnError onErr)
            throws GeneralSecurityException, SemanticException, AnsonException, IOException {
        login(userInf.uid(), pswd, onOk, onErr);
    }

    OnOk onHeartbeat = ((resp) -> {
        if (state == ConnState.Disconnected)
            ; // how to notify?
        state = ConnState.Online;
        ; // don't break here
    });

    OnError onLinkBroken = ((c, r, args) -> {
        state = ConnState.Disconnected;
        // TODO toast or change an icon, c: exSession r: heart link broken
    });

    /**
     * Set jserv-root to {@link Clients}.
     * @param root new value
     * @return this
     */
    public AlbumContext jserv(String root) {
        jserv = root;
        Clients.init(jserv, verbose);
        return this;
    }

    public Device device;
    public AlbumContext device(Device d) {
        this.device = d;
        return this;
    }

    public AlbumContext device(String id, String... devname) {
        this.device = new Device(id, id, devname);
        this.userInf.device(id);
        return this;
    }

    public AlbumContext devname(String name) {
        if (device == null)
			device = new Device(userInf.device, name);
        else device.devname = name;
        return this;
    }

}
