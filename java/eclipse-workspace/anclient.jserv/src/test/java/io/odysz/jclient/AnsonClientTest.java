package io.odysz.jclient;

import static org.junit.jupiter.api.Assertions.*;

import static io.odysz.common.Utils.turngreen;
import static io.odysz.common.Utils.turnred;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import io.odysz.anson.Anson;
import io.odysz.anson.AnsonException;
import io.odysz.common.AESHelper2;
import io.odysz.common.Radix64;
import io.odysz.common.Utils;
import io.odysz.jclient.tier.ErrorCtx;
import io.odysz.module.rs.AnResultset;
import io.odysz.semantic.jprotocol.AnsonBody;
import io.odysz.semantic.jprotocol.AnsonHeader;
import io.odysz.semantic.jprotocol.AnsonMsg;
import io.odysz.semantic.jprotocol.AnsonMsg.MsgCode;
import io.odysz.semantic.jprotocol.AnsonMsg.Port;
import io.odysz.semantic.jprotocol.AnsonResp;
import io.odysz.semantic.jserv.R.AnQueryReq;
import io.odysz.semantic.jserv.U.AnInsertReq;
import io.odysz.semantic.jserv.U.AnUpdateReq;
import io.odysz.semantic.jserv.echo.EchoReq;
import io.odysz.semantic.jserv.echo.EchoReq.A;
import io.odysz.jsample.SampleUser;
import io.odysz.semantic.jsession.AnSessionReq;
import io.odysz.semantic.tier.docs.DocsException;
import io.odysz.semantics.x.SemanticException;
import io.oz.jsample.SampleApp;

/**
 * Unit test for sample App. 
 */
public class AnsonClientTest {
	public static final String testUriClient = "test/anclient";
	
//	private static String jserv = "http://localhost:8080/jserv-sample";

	private static String pswd = "123456";
	private static String filename = "src/test/res/Sun_Yat-sen_2.jpg";
	
	private SessionClient client;
	private static ErrorCtx errCtx;

	static boolean[] can_quit = new boolean[] {false};
	static Thread sampleApp;

	@BeforeAll
	public static void init() throws InterruptedException {
		turnred(can_quit);
		sampleApp = SampleApp.startSampleServ(can_quit);

		Utils.printCaller(false);

		AnsonMsg.understandPorts(AnsonMsg.Port.echo);

		String jserv = SampleApp.jserv();
    	Clients.init(jserv);
    	errCtx = new ErrorCtx() {
    		public void err(MsgCode code, String resp, String ...args ) {
    			fail(String.format("code: %s\nmsg: %s", resp));
    		}
    	};
    }

	@AfterAll
	public static void close() throws InterruptedException {
		turngreen(can_quit);
		sampleApp.join();
	}

	/**
	 * regist_login rejected by the server with a DocsException, replied by AnSession with
	 * errx(MsgCode.ext, e) in AnsonResp.ex, and thrown by HttpServClient.post() as it is
	 * deserialized with the reply, without parsing the message.
	 * SampleUser (jserv-sample 1.5.10) rejects the device {@link SampleUser#unknownDevice}.
	 * @since 0.5.28
	 */
	@Test
	public void registLoginRejected() throws Exception {
		String jserv = SampleApp.jserv();
		SemanticException x = assertThrows(SemanticException.class, () ->
			SessionClient.loginAct(jserv, testUriClient, AnSessionReq.A.registLogin,
					"ody", pswd, SampleUser.unknownDevice, null));

		assertTrue(x instanceof DocsException, x.getClass().getName());
		assertEquals(DocsException.DeviceUnknown, x.excode());
		assertArrayEquals(new String[] {SampleUser.unknownDevice, "jsample"}, ((DocsException) x).reasons());
		assertEquals(MsgCode.ext, x.ex().get(HttpServClient.EXCODE_KEY));

		// the same with Clients.asyRegistLogin(), OnErrx
		CompletableFuture<Object[]> err = new CompletableFuture<Object[]>();
		Clients.asyRegistLogin(testUriClient, "ody", pswd, SampleUser.unknownDevice, null,
				(c) -> err.complete(new Object[] {MsgCode.ok, null}),
				(code, e) -> err.complete(new Object[] {code, e}));
		Object[] codex = err.get(10, TimeUnit.SECONDS);
		assertEquals(MsgCode.ext, codex[0]);
		assertTrue(codex[1] instanceof DocsException);
		assertEquals(DocsException.DeviceUnknown, ((DocsException) codex[1]).excode());

		// another device logs in
		SessionClient c = SessionClient.loginAct(jserv, testUriClient, AnSessionReq.A.registLogin,
				"ody", pswd, "anclient.java.test", null);
		assertEquals("ody", c.ssInfo().uid());
	}

	@Test
    public void queryTest() throws IOException,
    		SemanticException, SQLException, GeneralSecurityException, AnsonException {
    	Utils.printCaller(false);

    	String sys = "sys-sqlite";
    	
    	client = Clients.loginWithUri(testUriClient, "ody", pswd);
    	AnsonMsg<AnQueryReq> jreq = client.query(sys,
    			"a_users", "u",
    			-1, -1); // no paging

    	jreq.body(0)
    		.expr("userName", "uname")
    		.expr("userId", "uid")
    		.expr("r.roleId", "role")
    		.j("a_roles", "r", "u.roleId = r.roleId")
    		.where("=", "u.userId", "'admin'");

    	AnsonResp resp = client.commit(jreq, errCtx);
		List<AnResultset> rses = (List<AnResultset>) resp.rs();
		for (AnResultset rs : rses) {
			  rs.beforeFirst();
			  while(rs.next()) {
				  String uid0 = rs.getString("uid");
				  assertEquals("admin", uid0);
						  
				  String roleId = rs.getString("role");
				  getEcho("admin", roleId);

				  testUpload(client);
			  }
		}
    }

	private void getEcho(String string, String roleId)
			throws SemanticException, IOException, SQLException, AnsonException {
		String jserv = SampleApp.jserv();
		if (!jserv.contains("jserv-sample")) {
			Utils.warn("getEcho() can only work with jsample");
			Utils.warn(jserv);
		}
		EchoReq req = (EchoReq) new EchoReq().a(A.echo);

		String t = "menu";
		String[] act = AnsonHeader.usrAct("SemanticClientTest", "init", t, "test jclient.java getEcho()");

		AnsonMsg<? extends AnsonBody> jmsg = client.<EchoReq>userReq("test/echo", Port.echo, req);
		jmsg.header(client.ssInf, act);

		Anson.verbose = true;
		AnsonResp resp = client.commit(jmsg, errCtx);
		assertNotNull(resp.msg());
	}

	static void testUpload(SessionClient client)
			throws SemanticException, IOException, SQLException, AnsonException {
		Path p = Paths.get(filename);
		byte[] f = Files.readAllBytes(p);
		String b64 = AESHelper2.encode64(f);

		String furi = "test/Anclient";
		AnsonMsg<? extends AnsonBody> jmsg = client.update(furi, "a_users");
		((AnUpdateReq) jmsg.body(0))
			.nv("nationId", "CN")
			.whereEq("userId", "admin")
			.post(AnUpdateReq
				.formatDelReq(furi, null, "a_attaches")
				.whereEq("busiTbl", "a_users")
				.whereEq("busiId", "admin")
				.post((AnInsertReq
					.formatInsertReq(furi, null, "a_attaches")
					.cols("attName", "busiId", "busiTbl", "uri")
					.nv("attName", "'s Portrait")
					.nv("busiId", "admin")
					.nv("busiTbl", "a_users")
					.nv("uri", b64))));

		jmsg.header(client.ssInf);

		AnsonResp resp = client.commit(jmsg, errCtx);
		String aid = resp.resulvedata("a_attaches", "attId", 0);

		assertTrue( Radix64.validate(aid) );
	}
}
