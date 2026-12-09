package io.oz.albumtier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.HashMap;

import org.junit.jupiter.api.Test;

import io.odysz.semantic.tier.docs.Device;
import io.odysz.semantic.tier.docs.DocProfile;
import io.oz.albumtier.Synodomains.Credentials;
import io.oz.anclient.app.DomainSettings;

/**
 * Credentials kept per domain, after logins to synodes of two domains.
 */
class SynodomainsTest {

	/** A test secret: reversing, so that the sealed text differs from the plain. */
	static final ISecret reverse = new ISecret() {
		public String seal(String plain) { return plain == null ? null : new StringBuilder(plain).reverse().toString(); }
		public String open(String sealed) { return sealed == null ? null : new StringBuilder(sealed).reverse().toString(); }
	};

	static DocProfile profile(String domain, String synode, String device) {
		DocProfile p = new DocProfile();
		p.domain = domain;
		p.synode = synode;
		p.device = new Device(device, synode, "pixel");
		return p;
	}

	@Test
	void testDomains() {
		HashMap<String, DomainSettings> domains = new HashMap<String, DomainSettings>();

		Synodomains.save(domains, profile("zsu", "X", "X0001"), "ody", "8964", "http://x:8964/jserv-album", reverse);
		Synodomains.save(domains, profile("ura", "Y", "Y0002"), "syrskyi", "slava", "http://y:8964/jserv-album", reverse);

		// sealed
		assertNotEquals("8964", domains.get("zsu").pswd);

		Credentials c = Synodomains.credentials(domains, "zsu", reverse);
		assertEquals("ody", c.uid);
		assertEquals("8964", c.pswd);
		assertEquals("X0001", c.device);

		c = Synodomains.credentials(domains, "ura", reverse);
		assertEquals("syrskyi", c.uid);
		assertEquals("slava", c.pswd);
		assertEquals("Y0002", c.device);

		// another synode of zsu: same domain settings, both jservs kept
		Synodomains.save(domains, profile("zsu", "Z", "X0001"), "ody", "8964", "http://z:8964/jserv-album", reverse);
		assertEquals(2, domains.get("zsu").jservs.size());
		assertEquals("Z", domains.get("zsu").synode);

		// never logged in
		assertNull(Synodomains.credentials(domains, "unknown", reverse));
		assertNull(Synodomains.credentials(domains, null, reverse));
	}

	/** A device id rejected by the synode is cleared, the name and the credentials kept. */
	@Test
	void testResetDevice() {
		HashMap<String, DomainSettings> domains = new HashMap<String, DomainSettings>();
		Synodomains.save(domains, profile("zsu", "X", "X0001"), "ody", "8964", "http://x:8964/jserv-album", reverse);
		Synodomains.save(domains, profile("ura", "Y", "Y0002"), "syrskyi", "slava", "http://y:8964/jserv-album", reverse);

		Synodomains.resetDevice(domains, "zsu");

		Credentials c = Synodomains.credentials(domains, "zsu", reverse);
		assertNull(c.device);
		assertEquals("ody", c.uid);
		assertEquals("8964", c.pswd);
		assertEquals("pixel", domains.get("zsu").profile.device.devname);

		// other domains untouched
		assertEquals("Y0002", Synodomains.credentials(domains, "ura", reverse).device);

		// never logged in
		assertNull(Synodomains.resetDevice(domains, "unknown"));
	}
}
