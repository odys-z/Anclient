package io.odysz.jclient;

import io.odysz.anson.Anson;

/**
 */
public class AnclientSettings extends Anson {
	/**
	 * Not used in docsync.jserv and album.jserv, but can
	 * not ignored since the fields is need here by synode.py3 0.8.0.
	 */
	public String market_id;

	/**
	 * Not used in docsync.jserv and album.jserv, but can
	 * not ignored since the fields is need here by synode.py3 0.8.0.
	 */
	public String market_name;

    public String sysuri;
    public String synuri;
    public String jserv;
    public String jprotocolpath;
    public String domain;
    public String admin;
    public String domain_token;
    public String regiserv;
    public String centralUid;
    public String centralPswd;
    public String regiprotopath;
    
    public AnclientSettings(String jprotocol_rootpath) {
    	jprotocolpath = jprotocol_rootpath;
    }

    public AnclientSettings() {
    	this(null);
    }
}
