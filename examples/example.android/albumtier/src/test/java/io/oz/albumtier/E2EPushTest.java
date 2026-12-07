package io.oz.albumtier;

import static io.odysz.common.LangExt.isblank;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import io.odysz.jclient.Clients;
import io.odysz.jclient.SessionClient;
import io.odysz.jclient.syn.Doclientier;
import io.odysz.jclient.syn.IFileProvider;
import io.odysz.semantic.jprotocol.AnsonMsg.MsgCode;
import io.odysz.semantic.jprotocol.AnsonResp;
import io.odysz.semantic.tier.docs.Device;
import io.odysz.semantic.tier.docs.DocProfile;
import io.odysz.semantic.tier.docs.DocsException;
import io.odysz.semantic.tier.docs.DocsResp;
import io.odysz.semantic.tier.docs.ExpSyncDoc;
import io.odysz.semantic.tier.docs.ShareFlag;
import io.odysz.semantics.x.SemanticException;

/**
 * End-to-end device login and push of a photo to a running synode, the way the Android app does it:
 * {@link AlbumContext#init(String, String, String, String, String)},
 * {@link AlbumContext#login(io.odysz.jclient.Clients.OnLogin, io.odysz.semantic.jprotocol.JProtocol.OnError)},
 * which logs in with {@link io.odysz.semantic.jsession.AnSessionReq.A#registLogin},
 * then a push through {@link AlbumContext#tier} into h_photos.
 *
 * <p>Device logins tested, see AnSessionReq.A#registLogin:</p>
 * <ol>
 * <li>regist_login without a device id: registered, the id prefixed with the synode's id,
 *     with the profile, including the album web root and the synode's jserv;</li>
 * <li>regist_login with the replied id: the same device;</li>
 * <li>regist_login without an id, with the same device name: the same device, restored;</li>
 * <li>regist_login with an id issued by no synode: MsgCode.ext, DocsException.DeviceUnknown;</li>
 * <li>login (legacy) with an unknown device id: rejected;</li>
 * <li>login (legacy) with the registered id: accepted.</li>
 * </ol>
 *
 * <p>Skipped unless SYNODE_E2E_JSERV is set. Run by semantic-jserv
 * .github/workflows/synodes-windows-closed-test.yml, which then checks h_photos of every synode.</p>
 *
 * Env:
 * <pre>
 * SYNODE_E2E_JSERV   jserv root of the synode, e.g. http://127.0.0.1:8961/jserv-album (required)
 * SYNODE_E2E_PSWD    password of the user, i.e. the domain token (required)
 * SYNODE_E2E_USER    default admin
 * SYNODE_E2E_ORG     the user's org (AlbumContext family), default closed-test
 * SYNODE_E2E_DEVICE  device name prefix, default ci-android; each run registers a new device,
 *                    named &lt;prefix&gt;-&lt;nonce&gt;
 * SYNODE_E2E_OUT     optional, a file to write the pushed doc's name into
 * </pre>
 *
 * The pushed file is a copy of src/test/res/64x48.png, named 64x48_e2e_&lt;time&gt;_&lt;nonce&gt;.png,
 * with a unique trailer, so that every run pushes a new document.
 */
class E2EPushTest {
	static final String doctbl = "h_photos";
	static final String res = "src/test/res/64x48.png";

	static String env(String name, String deflt) {
		String v = System.getenv(name);
		return isblank(v) ? deflt : v;
	}

	@Test
	void testPushPhoto() throws Exception {
		String jserv = env("SYNODE_E2E_JSERV", null);
		assumeTrue(jserv != null, "SYNODE_E2E_JSERV is not set.");

		String pswd   = env("SYNODE_E2E_PSWD", null);
		String uid    = env("SYNODE_E2E_USER", "admin");
		String org    = env("SYNODE_E2E_ORG", "closed-test");
		String nonce  = UUID.randomUUID().toString().substring(0, 8);
		String devname= String.format("%s-%s", env("SYNODE_E2E_DEVICE", "ci-android"), nonce);
		assertNotNull(pswd, "SYNODE_E2E_PSWD is not set.");

		// 1. regist_login without a device id: registered
		AlbumContext ctx = loginDevice(org, uid, pswd, null, devname, jserv);
		assertEquals(AlbumContext.ConnState.Online, ctx.state());
		String device = ctx.device.id;
		assertFalse(isblank(device), "No device id is replied.");

		DocProfile prf = ctx.docProfile;
		assertNotNull(prf, "No DocProfile is replied.");
		assertNotNull(prf.device);
		assertEquals(device, prf.device.id);
		assertEquals(devname, prf.device.devname);
		assertEquals(prf.synode, prf.device.synode0);
		assertTrue(device.startsWith(prf.synode),
				String.format("Device id %s is not prefixed with synode %s.", device, prf.synode));
		assertFalse(isblank(prf.domain));
		// merged from album Profiles (r/prefs), required by the app
		assertFalse(isblank(prf.servroot), "No servroot in the profile.");
		assertFalse(isblank(prf.webroot), "No webroot in the profile.");
		System.out.printf("[E2E] registered device %s (%s) at %s, domain %s%n",
				device, devname, prf.synode, prf.domain);

		// 2. regist_login with the replied id: the same device
		assertEquals(device, loginDevice(org, uid, pswd, device, null, jserv).device.id);

		// 3. regist_login without an id, the same name: restored
		assertEquals(device, loginDevice(org, uid, pswd, null, devname, jserv).device.id);

		// 3b. regist_login with an id issued by no synode: a coded rejection, DocsException.DeviceUnknown
		String[] rejected = new String[1];
		MsgCode[] rejcode = new MsgCode[1];
		CountDownLatch done = new CountDownLatch(1);
		Clients.asyRegistLogin(AlbumContext.sysuri, uid, pswd, "unknown-" + nonce, null,
			(client) -> done.countDown(),
			(code, msg, args) -> {
				rejcode[0]  = code;
				rejected[0] = args == null || args.length == 0 ? null : args[0];
				done.countDown();
			});
		assertTrue(done.await(30, TimeUnit.SECONDS), "regist_login timeout: " + jserv);
		assertEquals(MsgCode.ext, rejcode[0]);
		assertEquals(DocsException.DeviceUnknown, (int) Double.parseDouble(rejected[0]));

		// 4. legacy login with an unknown device id: rejected
		SemanticException ex = assertThrows(SemanticException.class, () ->
			SessionClient.loginWithUri(jserv, AlbumContext.sysuri, uid, pswd, "unknown-" + nonce));
		assertTrue(ex.getMessage().contains("not registered"), ex.getMessage());

		// 5. legacy login with the registered id: accepted
		assertEquals(device,
			SessionClient.loginWithUri(jserv, AlbumContext.sysuri, uid, pswd, device).ssInfo().device);

		// 6. push a new photo as the registered device
		String[] err = new String[1];
		ctx.errCtx = (code, msg, args) -> {
			if (err[0] == null) err[0] = String.format("%s: %s", code, msg);
		};
		Path photo = uniqueCopy(Paths.get(res));
		ctx.tier.fileProvider(new IFileProvider() {});

		Device dev = new Device(device, null, devname).folder("ci-e2e");
		AnsonResp[] pushed = new AnsonResp[1];

		@SuppressWarnings("deprecation")
		ExpSyncDoc xdoc = Doclientier.videoUpByApp(ctx.tier, dev, photo.toAbsolutePath().toString(),
				doctbl, ShareFlag.publish, (rep) -> pushed[0] = rep, null);

		assertNull(err[0], err[0]);
		assertNotNull(xdoc, "No document is pushed.");
		assertNotNull(xdoc.recId(), "The pushed document has no id.");

		// 7. read it back from the synode
		DocsResp rp = ctx.tier.selectDoc(doctbl, xdoc.recId());
		assertNull(err[0], err[0]);
		assertNotNull(rp.xdoc, "The pushed document is not found: " + xdoc.recId());
		assertEquals(device, rp.xdoc.device());
		assertEquals(photo.getFileName().toString(), rp.xdoc.pname);

		System.out.printf("[E2E] pushed %s, id %s, to %s%n", rp.xdoc.pname, xdoc.recId(), jserv);

		String out = env("SYNODE_E2E_OUT", null);
		if (out != null)
			Files.write(Paths.get(out), rp.xdoc.pname.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * Log in as the app does, with regist_login, and wait for it.
	 * @param device null for a device not registered yet
	 * @param devname null for keeping the registered name
	 */
	static AlbumContext loginDevice(String org, String uid, String pswd,
			String device, String devname, String jserv) throws Exception {
		String[] err = new String[1];
		AlbumContext ctx = new AlbumContext();
		ctx.errCtx = (code, msg, args) -> {
			if (err[0] == null) err[0] = String.format("%s: %s", code, msg);
		};
		ctx.init(org, uid, pswd, device, jserv).devname(devname);

		CountDownLatch logged = new CountDownLatch(1);
		ctx.login((client) -> logged.countDown(),
				  (code, msg, args) -> {
					  err[0] = String.format("login %s: %s", code, msg);
					  logged.countDown();
				  });
		assertTrue(logged.await(30, TimeUnit.SECONDS), "Login timeout: " + jserv);
		assertNull(err[0], err[0]);
		assertEquals(AlbumContext.ConnState.Online, ctx.state());
		return ctx;
	}

	/**
	 * Copy the resource as 64x48_e2e_&lt;time&gt;_&lt;nonce&gt;.png, with a trailer making its content unique.
	 */
	static Path uniqueCopy(Path src) throws IOException {
		String nonce = UUID.randomUUID().toString().substring(0, 8);
		String time  = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
		String name  = src.getFileName().toString().replaceFirst("\\.png$", "");

		Path dir = Files.createTempDirectory("synode-e2e");
		Path dst = dir.resolve(String.format("%s_e2e_%s_%s.png", name, time, nonce));
		Files.copy(src, dst);
		Files.write(dst, String.format("synode-e2e:%s:%s", time, nonce).getBytes(StandardCharsets.UTF_8),
					StandardOpenOption.APPEND);
		return dst;
	}
}
