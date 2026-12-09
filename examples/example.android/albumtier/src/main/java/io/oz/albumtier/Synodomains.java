package io.oz.albumtier;

import static io.odysz.common.LangExt.isblank;

import java.util.HashMap;
import java.util.Map;

import io.odysz.semantic.tier.docs.DocProfile;
import io.oz.anclient.app.DomainSettings;

/**
 * A client's settings per domain: the user, the sealed password and the device of each domain
 * logged in to, see {@link DomainSettings}.
 *
 * <p>A device can log in to synodes of different domains, each with its own users and
 * doc_devices. After a successful login, {@link #save(Map, DocProfile, String, String, String, ISecret)}
 * keeps the domain's credentials; selecting a synode then logs in with its domain's ones,
 * {@link #credentials(Map, String, ISecret)}.</p>
 *
 * @since 0.7.6
 */
public class Synodomains {

	/** User id, password (plain) and device id, for logging in to a domain. */
	public static class Credentials {
		public final String uid;
		public final String pswd;
		public final String device;

		public Credentials(String uid, String pswd, String device) {
			this.uid = uid;
			this.pswd = pswd;
			this.device = device;
		}
	}

	/**
	 * Save the domain's settings after a successful login.
	 *
	 * @param domains domain: settings, updated
	 * @param prf the login reply
	 * @param uid
	 * @param pswd plain password, sealed with secret
	 * @param jserv the synode's jserv logged in to
	 * @param secret
	 * @return the domain's settings, null if the reply has no domain
	 */
	public static DomainSettings save(Map<String, DomainSettings> domains, DocProfile prf,
			String uid, String pswd, String jserv, ISecret secret) {
		if (domains == null || prf == null || isblank(prf.domain))
			return null;

		DomainSettings d = domains.get(prf.domain);
		if (d == null) {
			d = new DomainSettings();
			domains.put(prf.domain, d);
		}
		d.uid     = uid;
		d.pswd    = secret.seal(pswd);
		d.synode  = prf.synode;
		d.profile = prf;
		if (!isblank(prf.synode)) {
			if (d.jservs == null) d.jservs = new HashMap<>();
			d.jservs.put(prf.synode, jserv);
		}
		return d;
	}

	/**
	 * @param domains
	 * @param domain e.g. the domain of the synode to log in to, from its last login reply
	 * @param secret
	 * @return the domain's credentials, or null if never logged in to the domain.
	 * The password is null if it can't be opened.
	 */
	public static Credentials credentials(Map<String, DomainSettings> domains, String domain, ISecret secret) {
		DomainSettings d = domains == null || isblank(domain) ? null : domains.get(domain);
		if (d == null)
			return null;

		String device = d.profile == null || d.profile.device == null ? null : d.profile.device.id;
		return new Credentials(d.uid, isblank(d.pswd) ? null : secret.open(d.pswd), device);
	}

	/**
	 * Clear the device id of a domain, e.g. after the synode rejected it (DocsException.DeviceUnknown),
	 * so that the next regist_login registers the device again, keeping the device name.
	 * The user and the sealed password are kept.
	 *
	 * @param domains
	 * @param domain
	 * @return the domain's settings, or null if never logged in to the domain
	 */
	public static DomainSettings resetDevice(Map<String, DomainSettings> domains, String domain) {
		DomainSettings d = domains == null || isblank(domain) ? null : domains.get(domain);
		if (d != null && d.profile != null && d.profile.device != null)
			d.profile.device.id = null;
		return d;
	}
}
