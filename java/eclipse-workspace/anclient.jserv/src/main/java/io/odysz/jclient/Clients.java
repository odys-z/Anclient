package io.odysz.jclient;

import static io.odysz.common.LangExt.isblank;
import static io.odysz.common.LangExt.isNull;
import static io.odysz.common.LangExt.f;

import java.io.IOException;
import java.security.GeneralSecurityException;

import io.odysz.anson.AnsonException;
import io.odysz.common.AESHelper2;
import io.odysz.common.Utils;
import io.odysz.semantic.jprotocol.AnsonBody;
import io.odysz.semantic.jprotocol.AnsonMsg;
import io.odysz.semantic.jprotocol.AnsonMsg.MsgCode;
import io.odysz.semantic.jprotocol.AnsonMsg.Port;
import io.odysz.semantic.jprotocol.AnsonResp;
import io.odysz.semantic.jprotocol.IPort;
import io.odysz.semantic.jprotocol.JProtocol.OnError;
import io.odysz.semantic.jserv.echo.EchoReq;
import io.odysz.semantic.jserv.echo.EchoReq.A;
import io.odysz.semantic.jserv.x.SsException;
import io.odysz.semantic.jsession.AnSessionReq;
import io.odysz.semantic.jsession.AnSessionResp;
import io.odysz.semantic.tier.docs.DocsReq;
import io.odysz.semantics.x.SemanticException;

/**
 * Anclient.jave raw api - jserv protocol handler
 * 
 * <p>js equivalent: AnClient</p>
 * 
 * @author Ody Zhou
 */
public class Clients {
	@FunctionalInterface
	public interface OnLogin { void ok(SessionClient client); }

	/**
	 * Error callback with the exception, e.g. a DocsException replied by the server
	 * with MsgCode.ext in AnsonResp.ex, thrown by HttpServClient#post(), for the business tier to
	 * handle with its excode.
	 * @since 0.5.27
	 */
	@FunctionalInterface
	public interface OnErrx { void err(MsgCode code, SemanticException x); }

	/**
	 * @since 0.4.31 default verbose is false.
	 */
	public static boolean verbose = false;

	/**
	 * @deprecated 0.5.20 To connect to different service, that's how edge computation works,
	 * this must be moved into client instance.
	 * @deprecated 0.5.18, replaced with {@link io.odysz.semantic.jprotocol.JServUrl}
	 */
	public static String servRt;

	/**
	 * Initialize configuration.
	 * @param servRoot
	 */
	public static void init(String servRoot, boolean ... enableVerbose) {
		servRt = servRoot;
		verbose = enableVerbose != null && enableVerbose.length > 0 ? enableVerbose[0] == true : false;
	}
	
	/**
	 * Login and return a client instance (with session managed by jserv).
	 * 
	 * <h5>Note since anclient.java 1.4.14</h5>
	 * This module uses defualt url root initialized with {@link #init(String, boolean...)}. 
	 * 
	 * @deprecated replacedd by {@link #loginWithUri(String, String, String, String...)}, 
	 * Ansession at server side will use default conn-id for null uri.
	 * @param uid
	 * @param pswdPlain
	 * @param mac  client device name - server can required this or not
	 * @return a SessionClient instance if login succeed.
	 * @throws SemanticException Request can not parsed correctly 
	 * @throws SsException 
	 * @throws Exception, most likely the network failed
	 */
	public static SessionClient login(String uid, String pswdPlain, String... mac)
			throws IOException, SemanticException, AnsonException, SsException {
		return // new SessionClient(servRt, null).
				loginWithUri(null, uid, pswdPlain, isNull(mac) ? null : mac[0]);
	}

	public static SessionClient loginWithUri(String clienturi, String uid, String pswd, String ... device)
			throws SemanticException, AnsonException, SsException, IOException {
		if (isblank(servRt))
			throw new AnsonException(0, "The root path is empty. Call Clients#init(jserv) first.");
		return // new SessionClient(servRt, null).
				SessionClient.
				loginWithUri(servRt, clienturi, uid, pswd,
						  isNull(device) ? null : device[0]);
	}
	
	public static void asyLoginByUri(String byuri, String uid, String pswdPlain,
			OnLogin onOk, OnError onErr, String ... device) {
		new Thread(new Runnable() {
	        public void run() {
	        	try {
					SessionClient c = loginWithUri(byuri, uid, pswdPlain, isNull(device) ? null : device[0]);
					onOk.ok(c);
				} catch (SemanticException | AnsonException | SsException | IOException e) {
					onErr.err(MsgCode.exIo, "Netwrok or server failed\nerror: %s %s",
							e.getClass().getName(), e.getMessage());	
					e.printStackTrace();
				}
	        }}, f("asyLoginByUri(%s)", uid)).start();
	}
	
	/**
	 * Login a client device asynchronously, with {@link io.odysz.semantic.jsession.AnSessionReq.A#registLogin}.
	 * The device is found, restored or registered by the server; the device id is replied in
	 * the client's ssInfo().device, and the profile, e.g. a DocProfile, in the client's profile().
	 *
	 * @param byuri client uri
	 * @param uid
	 * @param pswdPlain
	 * @param deviceId can be null, for a device not registered yet in this domain
	 * @param devname can be null
	 * @param onOk
	 * @param onErr on failure, with the replied code and exception, e.g. for a coded rejection,
	 * err(MsgCode.ext, the DocsException, e.g. DocsException.DeviceNotSynced), or
	 * err(MsgCode.exSession, a SemanticException); MsgCode.exIo for network errors.
	 * @since 0.5.27
	 */
	public static void asyRegistLogin(String byuri, String uid, String pswdPlain,
			String deviceId, String devname, OnLogin onOk, OnErrx onErr) {
		new Thread(new Runnable() {
	        public void run() {
	        	try {
					SessionClient c = SessionClient.loginAct(servRt, byuri,
							AnSessionReq.A.registLogin, uid, pswdPlain, deviceId, devname);
					onOk.ok(c);
				} catch (SemanticException e) {
					Object code = e.ex().get(HttpServClient.EXCODE_KEY);
					onErr.err(code instanceof MsgCode ? (MsgCode) code
							: e.excode() != 0 ? MsgCode.ext : MsgCode.exSemantic, e);
				} catch (SsException e) {
					onErr.err(MsgCode.exSession, new SemanticException("%s", e.getMessage()));
				} catch (AnsonException | IOException e) {
					onErr.err(MsgCode.exIo, new SemanticException("Netwrok or server failed\nerror: %s %s",
							e.getClass().getName(), e.getMessage()));
					e.printStackTrace();
				}
	        }}, f("asyRegistLogin(%s)", uid)).start();
	}

	/** Login asynchronously.
	 * @deprecated replaced by {@link #asyLoginByUri(String, String, String, OnLogin, OnError, String...)}
	 * @param uid
	 * @param pswdPlain
	 * @param onOk
	 * @param onErr
	 * @param mac
	 */
	public static void loginAsync(String uid, String pswdPlain, OnLogin onOk, OnError onErr, String... mac) {
		new Thread(new Runnable() {
	        public void run() {
				byte[] iv =   AESHelper2.getRandom();
				String iv64 = AESHelper2.encode64(iv);
				if (uid == null || pswdPlain == null)
					onErr.err(MsgCode.exGeneral, "user id and password can not be null.");
				try {
					String tk64 = AESHelper2.encrypt(uid, pswdPlain, iv);
					
					AnsonMsg<AnSessionReq> reqv11 = AnSessionReq.formatLogin(uid, tk64, iv64, mac);

					HttpServClient httpClient = new HttpServClient();
					String url = servUrl(Port.session);

					AnsonMsg<AnsonResp> resp = httpClient.post(url, reqv11);
					if (Clients.verbose)
						Utils.logi(resp.toString());

					if (AnsonMsg.MsgCode.ok == resp.code()) {
						onOk.ok(new SessionClient(Clients.servRt, (AnSessionResp) resp.body(0), pswdPlain));
					}
					else 
						onErr.err(resp.code(), "loging failed\ncode: %s\nerror: %s", resp.code().name(), ((AnsonResp)resp.body(0)).msg());	
				} catch (SemanticException | IOException | AnsonException | GeneralSecurityException e) {
					onErr.err(MsgCode.exIo, "Netwrok or server failed\nerror: %s %s", e.getClass().getName(), e.getMessage());	
					e.printStackTrace();
				}
	        }
	    }).start();
	}
	
	/**Helper for generate serv url (with configured server root and db connection ID).
	 * @param port
	 * @return url, e.g. http://localhost:8080/query.serv?conn=null
	 */
	static String servUrl(IPort port) {
		if (isblank(servRt))
			throw new AnsonException(0, "The root path is empty. Call init(jserv) first.");
		return String.format("%s/%s", servRt, port.url());
	}

	/**
	 * TODO implement based on
	 * {@link HttpServClient#download206(String, AnsonMsg, long, java.nio.file.Path, io.odysz.semantic.jprotocol.JProtocol.OnProcess...)
	 * download206()}
	 * @deprecated cannot resume on breakpoint
	 * @param port
	 * @param req
	 * @param localpath
	 * @return localpath
	 * @throws IOException
	 * @throws AnsonException
	 * @throws SemanticException
	 */
	public String download(IPort port, AnsonMsg<? extends DocsReq> req, String localpath)
			throws IOException, AnsonException, SemanticException {
		String url = servUrl(port);
		HttpServClient httpClient = new HttpServClient();
		return httpClient.streamdown(url, req, localpath);
	}

	/**
	 * Ping port echo without session.
	 * @param funcUri
	 * @param errCtx 
	 * @return echo message
	 * @throws IOException 
	 * @throws AnsonException 
	 * @throws SemanticException 
	 * @since 0.4.35
	 */
	public static AnsonResp pingLess(String funcUri, OnError errCtx)
			throws SemanticException, AnsonException, IOException {
		EchoReq req = new EchoReq();
		req.a(A.echo);

		InsecureClient client = new InsecureClient(Clients.servRt);
		AnsonMsg<? extends AnsonBody> jmsg = client.<EchoReq>userReq(funcUri, AnsonMsg.Port.echo, req);

		AnsonResp resp = client.commit(jmsg, errCtx);

		return resp;
	}
}
