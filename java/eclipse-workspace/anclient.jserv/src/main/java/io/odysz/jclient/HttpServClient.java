package io.odysz.jclient;

import static io.odysz.common.LangExt._0;
import static io.odysz.common.LangExt.eq;
import static io.odysz.common.LangExt.f;
import static io.odysz.common.LangExt.isblank;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.SQLException;

import org.apache.commons.io.IOUtils;

import io.odysz.anson.Anson;
import io.odysz.anson.AnsonException;
import io.odysz.common.AESHelper2;
import io.odysz.common.FilenameUtils;
import io.odysz.common.Utils;
import io.odysz.semantic.jprotocol.AnsonBody;
import io.odysz.semantic.jprotocol.AnsonMsg;
import io.odysz.semantic.jprotocol.AnsonMsg.MsgCode;
import io.odysz.semantic.jprotocol.AnsonResp;
import io.odysz.semantic.jprotocol.JProtocol;
import io.odysz.semantic.jprotocol.JProtocol.OnOk;
import io.odysz.semantic.jprotocol.JProtocol.OnProcess;
import io.odysz.semantic.tier.docs.Docs206;
import io.odysz.semantic.tier.docs.DocsReq;
import io.odysz.semantics.x.ExchangeException;
import io.odysz.semantics.x.SemanticException;
import io.odysz.transact.x.TransException;
import io.oz.syn.ExessionAct;

/**
 * Semantic.jserv client, java version.
 * 
 * @author Ody
 *
 */
public class HttpServClient {
	protected static final String USER_AGENT = "Anclient.java/0.5.18";
	
	/** Must be multiple of 12. Default 3 MiB */
	static int bufsize = 3 * 1024 * 1024;

	/**
	 * HttpServClient use this to put message code into exception object.
	 * Upper layer use this to get exception code (SemanticException must
	 * carry multiple error handled differently at client side)
	 * 
	 * FIXME This is a design error, will be eliminated in the future version, Enveloparser.py. 
	 */
	public static String EXCODE_KEY = "io.odysz.jclient.HttpServClient#ex-code";
	
	/**
	 * @See {@link #EXCODE_KEY}
	 */
	public static String EXMSG_KEY = "io.odysz.jclient.HttpServClient#ex-msg";

	/**
	 * Post in synchronized style. Call this within a worker thread.<br>
	 * See {@link AnsonClientTest} for a query example.<br>
	 * IMPORTANT onResponse is called synchronized.
	 * <p>
	 * @deprecated Replaced by {@link #post(String, AnsonMsg)}.
	 * As this is a synchronized function, why use asynchronize style of function signature?</p>
	 * @param url
	 * @param jreq
	 * @param onResponse
	 * @throws IOException
	 * @throws SQLException 
	 * @throws TransException 
	 */
	public void post(String url, AnsonMsg<? extends AnsonBody> jreq,
			// SCallbackV11 onResponse)
			OnOk onResponse)
			throws IOException, SQLException, AnsonException, TransException {
		URL obj = new URL(url);
		HttpURLConnection con = (HttpURLConnection) obj.openConnection();

		//add reuqest header
		con.setRequestMethod("POST");
		con.setRequestProperty("User-Agent", USER_AGENT);
		con.setRequestProperty("Accept-Language", "en-US,en;q=0.5");
		con.setRequestProperty("Content-Type", "text/plain"); 
	    con.setRequestProperty("charset", "utf-8");

		// Send post request
		con.setDoOutput(true);

		jreq.toBlock(con.getOutputStream());

		if (Clients.verbose) Utils.logi("[Clients.verbose] %s", url);

		int responseCode = con.getResponseCode();
		
		if (responseCode == 206) {
			// since 0.4.28
			Utils.warn("\nFatal Warning\n\nAnclient.java/Clients is not supposed to support ranged resourse query. Resoponse code of 206 is forced to change to 200 at client side.\n\n");
			responseCode = 200;
		}

		if (responseCode == 200) {

			if (con.getContentLengthLong() == 0)
				throw new SemanticException("Error: server return null at %s ", url);

			@SuppressWarnings("unchecked")
			AnsonMsg<AnsonResp> x = (AnsonMsg<AnsonResp>) Anson.fromJson(con.getInputStream());
			if (Clients.verbose) {
				Utils.printCaller(false);
				Utils.logi("[Clients.verbose]\n%s", x.toString());
			}

			// onResponse.onCallback(x.code(), x.body(0));
			onResponse.ok(x.body(0));
		}
		else {
			Utils.warn("HTTP ERROR: code: %s", responseCode);
			throw new IOException("HTTP ERROR: code: " + responseCode + "\n" + url);
		}
	}

	/**
	 * Rebuild the exception replied by the server with MsgCode.ext, e.g. AnSession's
	 * <pre>err(MsgCode.ext, e.toBlock())</pre>
	 *
	 * @param m the response's message, escaped
	 * @return the exception, e.g. a DocsException with excode and reasons,
	 * or null if m is not a serialized SemanticException
	 * @since 0.5.27
	 */
	static SemanticException rebuildExt(String m) {
		if (isblank(m)) return null;
		try {
			Object ex = Anson.fromJson(Anson.unescape(m));
			return ex instanceof SemanticException ? (SemanticException) ex : null;
		} catch (Exception e) {
			if (Clients.verbose)
				Utils.warn("[HttpServClient] Not a semantic exception:\n%s", m);
			return null;
		}
	}

	/**
	 * Post in synchronized style. Call this within a worker thread.<br>
	 * See {@link AnsonClientTest} for a query example.<br>
	 * @param url serv-root/port-pattern
	 * @param jreq
	 * @return response if succeed
	 * @throws IOException connection error
	 * @throws SemanticException jserv replied with error message
	 * (since 1.4.39, a code return by jserv is also included in the exception object;
	 * since 0.5.27, for MsgCode.ext, the exception replied by jserv, e.g. a DocsException
	 * with its excode, see {@link #rebuildExt(String)})
	 * @throws AnsonException
	 */
	public AnsonMsg<AnsonResp> post(String url, AnsonMsg<? extends AnsonBody> jreq)
			throws IOException, SemanticException, AnsonException {
		URL obj = new URL(url);
		HttpURLConnection con = (HttpURLConnection) obj.openConnection();

		//add reuqest header
		con.setRequestMethod("POST");
		con.setRequestProperty("User-Agent", USER_AGENT);
		con.setRequestProperty("Accept-Language", "en-US,en;q=0.5");
		con.setRequestProperty("Content-Type", "text/plain"); 
	    con.setRequestProperty("charset", "utf-8");

		// Send post request
		con.setDoOutput(true);

		jreq.toBlock(con.getOutputStream());

		if (Clients.verbose) Utils.logi("[Clients.verbose] %s", url);

		int responseCode = con.getResponseCode();
		if (responseCode == 206) {
			// since 0.4.28
			Utils.warn("\nFatal Warning\n"
					+ "Anclient.java/Clients is not supposed to support ranged resourse query. "
					+ "Resoponse code of 206 is forced to change to 200 at client side.\n");
			responseCode = 200;
		}

		if (responseCode == 200) {

			if (con.getContentLengthLong() == 0)
				throw new SemanticException("Error: server return null at %s ", url);

			@SuppressWarnings("unchecked")
			AnsonMsg<AnsonResp> x = (AnsonMsg<AnsonResp>) Anson.fromJson(con.getInputStream());
			if (Clients.verbose) {
				Utils.printCaller(false);
				Utils.logi("[Clients.verbose]\n%s", x);
			}

			if (x.code() != MsgCode.ok) {
				// @since 0.5.27, a coded exception, e.g. DocsException, replied with
				// err(MsgCode.ext, e.toBlock()), is rebuilt and thrown with its excode.
				if (x.code() == MsgCode.ext) {
					SemanticException ext = rebuildExt(x.body(0).msg());
					if (ext != null) throw ext;
				}

				SemanticException ex = new SemanticException(
						"Code: %s, mesage:\n%s", x.code().name(), x.body(0).msg());

				// @since 1.4.39, semantic exception can be handled differently for different errors, this used for save error code at client.
				ex.ex().put(EXCODE_KEY, x.code())
						.put(EXMSG_KEY, x.body(0).msg());
				throw ex;
			}

			return x;
		}
		else {
			InputStream i = con.getInputStream();
	        String res = String.format("%d\n%s\n", responseCode, url);
	        InputStreamReader in = new InputStreamReader(i);
	        BufferedReader br = new BufferedReader(in);
	        String output;
	        while ((output = br.readLine()) != null) {
	            res += (output);
	        }

			Utils.warn(res);
			throw new IOException(res);
		}
	}

	/**
	 * [Synchronouse / Wait]
	 * @param url serv-root/port-pattern 
	 * @return localpath
	 * @throws IOException 
	 * @throws SQLException 
	 * @throws TransException 
	 * @throws AnsonException 
	 */
 	public static Path download206(String urlport, AnsonMsg<? extends DocsReq> jreq, long startByte,
 			Path localpath, OnProcess ... progressCallback) throws IOException, AnsonException, TransException, SQLException {

 		URL url = new URL(f("%s?anson64=%s", urlport, escapeUrlParam(jreq)));
		 
		HttpURLConnection connection = (HttpURLConnection) url.openConnection();
		try {

			// Get total file size
			connection.setRequestMethod("GET");
			connection.setRequestProperty("Range", "bytes=" + startByte + "-");
			
 		    //
			int responseCode = connection.getResponseCode();
			if (responseCode != HttpURLConnection.HTTP_OK && responseCode != HttpURLConnection.HTTP_PARTIAL) {
				Utils.warn("Downlaod206(): response code: %s", responseCode);
				if (responseCode == 416) { // Range not satisfiable
					Files.deleteIfExists(localpath);
					startByte = 0;
					connection.disconnect();
					return download206(urlport, jreq, 0, localpath, progressCallback); // Retry from start
				}
				else if (responseCode == 409) {
					String reason = connection.getHeaderField(JProtocol.Headers.Reason);
					String reqmsg = connection.getHeaderField(JProtocol.Headers.AnsonReq);
					if (eq(reason, Docs206.reason_doc_ref))
						throw new ExchangeException(ExessionAct.ext_docref, null,
								f("%s\n%s", reason, reqmsg));
				}

				throw new IOException(f("HTTP error code: %s\nHeader.error:%s",
						responseCode, connection.getHeaderField("error")));
			}

			long receivedLength = startByte;
			String lenstr = connection.getHeaderField(JProtocol.Headers.Content_length);
			long totalSize = isblank(lenstr) ? 0 : Long.valueOf(lenstr);

			// Open file for appending or creating
			Utils.touchDir(FilenameUtils.getFullPath(localpath));

			try (InputStream inputStream = connection.getInputStream();
				 OutputStream outputStream = Files.newOutputStream(localpath,
						 startByte == 0 ? StandardOpenOption.CREATE : StandardOpenOption.APPEND)) {

				byte[] buffer = new byte[bufsize];
				int bytesRead;

				// Download and write to file
				while ((bytesRead = inputStream.read(buffer)) != -1) {
					outputStream.write(buffer, 0, bytesRead);
					outputStream.flush();
					receivedLength += bytesRead;

					// Report progress
					if (progressCallback != null) {
						// Save progress
						if (_0(progressCallback).proc(-1, -1, (int)receivedLength, (int)totalSize, null))
							break;
					}
				}
			}
			} finally { connection.disconnect(); }

 		return localpath;
 	}
	
 	/**
 	 * Replace '+' with '%2B'.
 	 * See https://docs.microfocus.com/OMi/10.62/Content/OMi/ExtGuide/ExtApps/URL_encoding.htm
 	 * @param jreq
 	 * @return value of parameter anson64
 	 * @throws AnsonException
 	 * @throws IOException
 	 */
	public static String escapeUrlParam(AnsonMsg<? extends DocsReq> jreq) throws AnsonException, IOException {
		return AESHelper2.encode64(jreq.toBlock().getBytes()).replaceAll("\\+", "%2B");
	}

	/**
	 * @deprecated this cannot support breakup point resuming, and is replaced by {@link #download206(String, AnsonMsg, String)}
	 * 
	 * @param url
	 * @param jreq
	 * @param localpath
	 * @return localpath
	 * @throws IOException
	 * @throws AnsonException
	 * @throws SemanticException
	 */
	@SuppressWarnings("unchecked")
 	public static String streamdown(String url, AnsonMsg<? extends DocsReq> jreq, String localpath)
			throws IOException, AnsonException, SemanticException {
		URL obj = new URL(url);
		HttpURLConnection con = (HttpURLConnection) obj.openConnection();

		//add reuqest header
		con.setRequestMethod("POST");
		con.setRequestProperty("User-Agent", USER_AGENT);
		con.setRequestProperty("Accept-Language", "en-US,en;q=0.5");
		con.setRequestProperty("Content-Type", "text/plain"); 
	    con.setRequestProperty("charset", "utf-8");

		// Send post request
		con.setDoOutput(true);

		jreq.toBlock(con.getOutputStream());

		if (Clients.verbose) Utils.logi(url);

		InputStream ins = con.getInputStream();
		
		String folder = FilenameUtils.getFullPath(localpath);
		new File(folder).mkdirs();
		File yourFile = new File(localpath);
		yourFile.createNewFile(); // if file already exists will do nothing 

		FileOutputStream ofs = new FileOutputStream(localpath);  
		IOUtils.copy(ins, ofs);
		ofs.close();

		AnsonMsg<AnsonResp> s = null;
		String type = null; 
		try {
			if (localpath.endsWith(".json"))
				type = "json";
		}
		catch (Exception e) {
			return localpath;
		}

		if (type != null && type.startsWith("json")) {
			FileInputStream ifs = new FileInputStream(localpath);
			try {
				s = (AnsonMsg<AnsonResp>) Anson.fromJson(ifs);
			}
			catch (Exception e) {
				return localpath;
			}
			finally { ifs.close(); }
			throw new SemanticException("Code: %s\nmsg: %s", s.code(), s.body(0).msg());
		}

		return localpath;
	}
	
}