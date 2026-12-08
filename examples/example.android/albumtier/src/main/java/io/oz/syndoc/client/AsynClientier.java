package io.oz.syndoc.client;

import static io.odysz.common.LangExt.isNull;
import static io.odysz.common.LangExt.isblank;

import java.io.IOException;
import java.util.List;

import io.odysz.anson.AnsonException;
import io.odysz.jclient.Clients;
import io.odysz.jclient.Clients.OnLogin;
import io.odysz.jclient.syn.Doclientier;
import io.odysz.jclient.tier.ErrorCtx;
import io.odysz.semantic.jprotocol.AnsonHeader;
import io.odysz.semantic.jprotocol.AnsonMsg;
import io.odysz.semantic.jprotocol.AnsonMsg.MsgCode;
import io.odysz.semantic.jprotocol.AnsonResp;
import io.odysz.semantic.jprotocol.JProtocol.OnDocsOk;
import io.odysz.semantic.jprotocol.JProtocol.OnError;
import io.odysz.semantic.jprotocol.JProtocol.OnOk;
import io.odysz.semantic.jprotocol.JProtocol.OnProcess;
import io.odysz.semantic.tier.docs.Device;
import io.odysz.semantic.tier.docs.DocsException;
import io.odysz.semantic.tier.docs.DocsReq;
import io.odysz.semantic.tier.docs.DocsResp;
import io.odysz.semantic.tier.docs.ExpSyncDoc;
import io.odysz.semantic.tier.docs.IFileDescriptor;
import io.odysz.semantic.tier.docs.PathsPage;
import io.odysz.semantics.x.SemanticException;
import io.odysz.transact.x.TransException;
import io.oz.album.peer.AlbumReq;
import io.oz.album.peer.AlbumReq.A;
import io.oz.album.peer.SynDocollPort;

/**
 * A wrapper for the runtime requires background threads for networking, such as Android Activities.
 */
public class AsynClientier extends Doclientier {

	public AsynClientier(String sysuri, String synuri, OnError errCtx)
			throws SemanticException, IOException {
		super("h_photos", sysuri, synuri, errCtx);
	}

	public AsynClientier(String clienturi, OnError err) throws SemanticException, IOException {
		this(clienturi, clienturi, new ErrorCtx() {
			public void err(MsgCode code, String msg, String... device) { err.err(code, msg, device);}});
	}
	
	public AsynClientier asyLogin(String uid, String pswd, String device, OnLogin ok, OnError err) {
		Clients.asyLoginByUri(this.uri, uid, pswd, (client) -> {
			this.client = client;
			onLogin(client);
			ok.ok(client);
		}, err, device);

		return this;
	}

	/**
	 * Login a client device with {@link io.odysz.semantic.jsession.AnSessionReq.A#registLogin},
	 * see {@link Clients#asyRegistLogin(String, String, String, String, String, OnLogin, OnError)}.
	 *
	 * @param uid
	 * @param pswd
	 * @param deviceId null if the device is not registered yet in this domain
	 * @param devname can be null
	 * @param ok
	 * @param err
	 * @return this
	 * @since 0.7.6
	 */
	public AsynClientier asyRegistLogin(String uid, String pswd, String deviceId, String devname,
			OnLogin ok, OnError err) {
		Clients.asyRegistLogin(this.uri, uid, pswd, deviceId, devname, (client) -> {
			this.client = client;
			onLogin(client);
			ok.ok(client);
		}, err);

		return this;
	}

	public void asyPing(OnOk ok, OnError err) {
		new Thread(() -> {
			try {
				AnsonResp resp = Clients.pingLess(uri, err);
				ok.ok(resp);
			} catch (IOException e) {
				err.err(MsgCode.exIo, e.getMessage());
			} catch (TransException e) {
				err.err(MsgCode.exSemantic, e.getMessage());
			}
		}).start();
	}

	/**
	 * Get this user's settings from port {@link SynDocollPort#docoll}.
	 *
	 * For album-jserv 0.6.50, the webroot is configured in org's field.
	 *
	 * port: album + A.getPrefs
	 *
	 * @return this
	 */
	/**
	 * @deprecated since 0.7.6, the profile is replied by the login, see AlbumContext#docProfile.
	 * Only for synodes before 0.8.4.
	 */
	@Deprecated
	public AsynClientier asyGetSettings(OnOk onOk, OnError... onErr) {
	  new Thread(() -> {
		try {
			AnsonHeader header = client
					.header()
					.act("album.java", "profile", "r/settings", "load profile");

			AlbumReq req = new AlbumReq(uri);
			req.a(A.getPrefs);
			AnsonMsg<AlbumReq> q = client
					.userReq(uri, SynDocollPort.docoll, req)
					.header(header); // ISSUE must be a bug, try .header(client.ssInfo())
			AnsonResp resp = client.commit(q, errCtx);
			onOk.ok(resp);
		} catch (IOException e) {
			if (isNull(onErr))
				errCtx.err(MsgCode.exIo, "%s\n%s", e.getClass().getName(), e.getMessage());
			else onErr[0].err(MsgCode.exIo, "%s\n%s", e.getClass().getName(), e.getMessage());
		} catch (DocsException e) {
			if (isNull(onErr))
				errCtx.err(MsgCode.ext, String.join(", ", e.reasons()), Clients.extArgs(e));
			else onErr[0].err(MsgCode.ext, String.join(", ", e.reasons()), Clients.extArgs(e));
		} catch (AnsonException | TransException e) {
			if (isNull(onErr))
				errCtx.err(MsgCode.exGeneral, "%s\n%s", e.getClass().getName(), e.getMessage());
			else onErr[0].err(MsgCode.exGeneral, "%s\n%s", e.getClass().getName(), e.getMessage());
		}
	  }).start();
	  return this;
	}

	/**
	 * Asynchronously query synchronizing records.
	 * @param page buffer (for performance?)
	 * @return this
	 */
	public <T extends IFileDescriptor> AsynClientier asynQueryDocs(List<T> files,
			   PathsPage page, OnOk onOk, OnError onErr) {
		new Thread(() -> {
			DocsResp resp = null;
			try {
				page.clear();
				for (int i = page.start(); i < page.end() & i < files.size(); i++) {
					ExpSyncDoc p = (ExpSyncDoc) files.get((int)i);
					if (!isblank(p.fullpath()))
						page.add(p.fullpath());
				}

				resp = synQueryPathsPage(page, SynDocollPort.docstier);
				try {
					onOk.ok(resp);
				} catch (AnsonException | SemanticException | IOException e) {
					e.printStackTrace();
				}
			} catch (IOException e) {
				onErr.err(MsgCode.exIo, e.getMessage(),
						e.getClass().getName(), resp == null ? null : resp.msg());
			} catch (AnsonException e) {
				onErr.err(MsgCode.exGeneral, e.getMessage(),
						e.getClass().getName(), resp == null ? null : resp.msg());
				e.printStackTrace();
			} catch (SemanticException e) {
				if (e.getMessage().startsWith("Code: exSession"))
					onErr.err(MsgCode.exSemantic, e.getMessage());
				else
					onErr.err(MsgCode.exSemantic, e.getMessage(),
						e.getClass().getName(), resp == null ? null : resp.msg());
			} catch (TransException e) {
				onErr.err(MsgCode.exTransct, e.getMessage(),
						e.getClass().getName(), resp == null ? null : resp.msg());
			}
		}).start();
		return this;
	}

	public AsynClientier asyAvailableDevices(OnOk ok, ErrorCtx... onErr)
			throws IOException, SemanticException {
		new Thread(() -> {
			try {
				AnsonHeader header = client.header()
						.act(synuri, "devices", "r/devices", "restore devices");

				DocsReq req = new DocsReq(uri);
				req.a(DocsReq.A.devices);
				AnsonMsg<DocsReq> q = client.userReq(uri, SynDocollPort.docoll, req)
						.header(header); // ISSUE must be a bug .header(client.ssInfo())
				q.body(0).synuri = synuri;
				AnsonResp resp = client.commit(q, errCtx);
				ok.ok(resp);
			} catch (IOException e) {
				if (isNull(onErr))
					errCtx.err(MsgCode.exIo, "%s\n%s", e.getClass().getName(), e.getMessage());
				else onErr[0].err(MsgCode.exIo, "%s\n%s", e.getClass().getName(), e.getMessage());
			} catch (AnsonException | TransException e) {
				if (isNull(onErr))
					errCtx.err(MsgCode.exGeneral, "%s\n%s", e.getClass().getName(), e.getMessage());
				else onErr[0].err(MsgCode.exGeneral, "%s\n%s", e.getClass().getName(), e.getMessage());
			}
		}).start();
		return this;
	}

	public AsynClientier asyRegisterDevice(String device, String devname, OnOk ok, OnError... onErr) {
		new Thread(() -> {
			try {
				AnsonHeader header = client.header()
						.act(uri, "devices", "r/devices", "restore devices");

				DocsReq req = new DocsReq(uri)
						.device(new Device(device, null, devname));
				req.a(DocsReq.A.registDev);
				AnsonMsg<DocsReq> q = client.userReq(uri, SynDocollPort.docoll, req)
						.header(header); // ISSUE must be a bug .header(client.ssInfo())
				q.body(0).synuri = synuri;
				AnsonResp resp = client.commit(q, errCtx);
				ok.ok(resp);
			} catch (IOException e) {
				if (isNull(onErr))
					errCtx.err(MsgCode.exIo, "%s\n%s", e.getClass().getName(), e.getMessage());
				else onErr[0].err(MsgCode.exIo, "%s\n%s", e.getClass().getName(), e.getMessage());
			} catch (AnsonException | TransException e) {
				if (isNull(onErr))
					errCtx.err(MsgCode.exGeneral, "%s\n%s", e.getClass().getName(), e.getMessage());
				else onErr[0].err(MsgCode.exGeneral, "%s\n%s", e.getClass().getName(), e.getMessage());
			}
		}).start();
		return this;
	}

	/**
	 * Push up videos (larg files) with
	 * {@link #startPushs(ExpSyncDoc, String, List, OnProcess, OnDocsOk, OnError...)}.
     *
	 * @return this (handle events with callbacks)
	 */
	@SuppressWarnings("unchecked")
	public <T extends IFileDescriptor> AsynClientier asyVideos(ExpSyncDoc template, List<T> videos,
					   OnProcess proc, OnDocsOk docsOk, OnError ... onErr) {
		new Thread(() -> {
			try {
				startPushs(template, doctbl, (List<IFileDescriptor>) videos, proc, docsOk, onErr);
			} catch (DocsException e) {
				if (!isNull(onErr))
					onErr[0].err(MsgCode.ext, String.join(", ", e.reasons()), Clients.extArgs(e));
			} catch (TransException e) {
				e.printStackTrace();
				if (!isNull(onErr))
					onErr[0].err(MsgCode.exTransct, e.getMessage(), e.getClass().getName());
			} catch (IOException e) {
				e.printStackTrace();
				if (!isNull(onErr))
					onErr[0].err(MsgCode.exIo, e.getMessage(), e.getClass().getName());
			} catch (Exception e) {
				e.printStackTrace();
				if (!isNull(onErr))
					onErr[0].err(MsgCode.exGeneral, e.getMessage(), e.getClass().getName());
			}
		}).start();
		return this;
	}

	public DocsResp del(String device, String clientpath) {
		DocsReq req = (DocsReq) new AlbumReq(doctbl)
				.device(device)
				.a(A.del);
		req.doc.clientpath(clientpath);

		DocsResp resp = null;
		try {
			String[] act = AnsonHeader.usrAct("synclient.java", "del", "d/photo", "");
			AnsonHeader header = client.header().act(act);
			AnsonMsg<DocsReq> q = client.<DocsReq>userReq(uri, SynDocollPort.docoll, req)
										.header(header); // ISSUE must be a bug .header(client.ssInfo())

			resp = client.commit(q, errCtx);
		} catch (AnsonException | SemanticException e) {
			e.printStackTrace();
			errCtx.err(MsgCode.exSemantic, e.getMessage() + " " + (e.getCause() == null ? "" : e.getCause().getMessage()));
		} catch (IOException e) {
			errCtx.err(MsgCode.exIo, e.getMessage() + " " + (e.getCause() == null ? "" : e.getCause().getMessage()));
		}
		return resp;
	}
}
