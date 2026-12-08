/**
 * Credentials kept per domain, and sealing passwords with AES-256-GCM.
 * The C++ peer of io.oz.albumtier.SynodomainsTest. No key store needed: test keys are in memory.
 */
#include <gtest/gtest.h>

#include "../app/src/secret.h"
#include "../app/src/synodomains.h"
#include "../app/src/keystore.h"

namespace anson {

namespace {

/** A test secret: reversing, so that the sealed text differs from the plain. */
class Reverse : public ISecret {
public:
    optional<string> seal(const string& plain) override { return string(plain.rbegin(), plain.rend()); }
    optional<string> open(const string& sealed) override { return string(sealed.rbegin(), sealed.rend()); }
};

DocProfile profile(const string& domain, const string& synode, const string& device) {
    DocProfile p;
    p.domain = domain;
    p.synode = synode;
    p.device = Device(device, synode, "desktop");
    return p;
}

GcmSecret::KeyProvider key_of(unsigned char b) {
    return [b]() { return optional<vector<unsigned char>>(vector<unsigned char>(GcmSecret::keylen, b)); };
}

} // namespace

TEST(T04_Synodomains, Domains) {
    std::map<string, DomainSettings> domains;
    Reverse reverse;

    Synodomains::save(domains, profile("zsu", "X", "X0001"), "ody", "8964", "http://x:8964/jserv-album", reverse);
    Synodomains::save(domains, profile("ura", "Y", "Y0002"), "syrskyi", "slava", "http://y:8964/jserv-album", reverse);

    // sealed
    ASSERT_NE("8964", domains["zsu"].pswd);

    auto c = Synodomains::credentials(domains, "zsu", reverse);
    ASSERT_TRUE(c);
    ASSERT_EQ("ody", c->uid);
    ASSERT_EQ("8964", c->pswd.value_or(""));
    ASSERT_EQ("X0001", c->device);

    c = Synodomains::credentials(domains, "ura", reverse);
    ASSERT_TRUE(c);
    ASSERT_EQ("syrskyi", c->uid);
    ASSERT_EQ("slava", c->pswd.value_or(""));
    ASSERT_EQ("Y0002", c->device);

    // another synode of zsu: same domain settings, both jservs kept
    Synodomains::save(domains, profile("zsu", "Z", "X0001"), "ody", "8964", "http://z:8964/jserv-album", reverse);
    ASSERT_EQ(2, domains["zsu"].jservs.size());
    ASSERT_EQ("Z", domains["zsu"].synode);

    // never logged in
    ASSERT_FALSE(Synodomains::credentials(domains, "unknown", reverse));
    ASSERT_FALSE(Synodomains::credentials(domains, "", reverse));

    // no domain in the reply: nothing saved
    ASSERT_EQ(nullptr, Synodomains::save(domains, profile("", "W", "W0003"), "ody", "8964", "http://w", reverse));
    ASSERT_EQ(2, domains.size());
}

TEST(T04_Synodomains, GcmSecret) {
    GcmSecret secret(key_of(1));

    string plain = "Слава Україні!";
    auto sealed = secret.seal(plain);
    ASSERT_TRUE(sealed);
    ASSERT_EQ(string::npos, sealed->find(plain));
    ASSERT_NE(string::npos, sealed->find(':'));
    ASSERT_EQ(plain, secret.open(*sealed).value_or(""));

    // a new iv each time
    ASSERT_NE(*sealed, *secret.seal(plain));

    // empty password
    ASSERT_EQ("", secret.open(*secret.seal("")).value_or("x"));

    // another key, e.g. the key store reset: can't be opened
    GcmSecret other(key_of(2));
    ASSERT_FALSE(other.open(*sealed));

    // tampered or garbage
    string t = *sealed;
    t[t.size() - 3] = t[t.size() - 3] == 'A' ? 'B' : 'A';
    ASSERT_FALSE(secret.open(t));
    ASSERT_FALSE(secret.open("not sealed"));
    ASSERT_FALSE(secret.open(":"));
    ASSERT_FALSE(secret.open("AAAA:AAAA"));
    ASSERT_FALSE(secret.open("!!!!:****"));

    // no key store: nothing sealed, nothing opened
    GcmSecret nokey([]() { return optional<vector<unsigned char>>(); });
    ASSERT_FALSE(nokey.seal(plain));
    ASSERT_FALSE(nokey.open(*sealed));
}

TEST(T04_Synodomains, DomainsGcm) {
    std::map<string, DomainSettings> domains;
    GcmSecret secret(key_of(7));

    Synodomains::save(domains, profile("zsu", "X", "X0001"), "ody", "8964", "http://x:8964/jserv-album", secret);
    ASSERT_EQ(string::npos, domains["zsu"].pswd.find("8964"));
    ASSERT_EQ("8964", Synodomains::credentials(domains, "zsu", secret)->pswd.value_or(""));

    // the key lost: credentials without password, device kept
    GcmSecret lost(key_of(8));
    auto c = Synodomains::credentials(domains, "zsu", lost);
    ASSERT_TRUE(c);
    ASSERT_FALSE(c->pswd);
    ASSERT_EQ("X0001", c->device);

    // the key store unavailable when saving: no password saved
    GcmSecret nokey([]() { return optional<vector<unsigned char>>(); });
    Synodomains::save(domains, profile("ura", "Y", "Y0002"), "syrskyi", "slava", "http://y", nokey);
    ASSERT_EQ("", domains["ura"].pswd);
    ASSERT_FALSE(Synodomains::credentials(domains, "ura", secret)->pswd);
}

/**
 * The OS key store, with a test key name, removed afterwards (never the app's key).
 * Skipped on Linux without a Secret Service, e.g. a headless CI.
 */
TEST(T04_Synodomains, OsKeystore) {
    const string name = "io.oz.album/pswd-key-test";
    bool removed = keystore::remove(name);
#if !defined(_WIN32) && !defined(__APPLE__)
    if (!removed) GTEST_SKIP() << "No Secret Service (GNOME Keyring, KWallet) running.";
#endif
    ASSERT_TRUE(removed);

    auto k1 = keystore::key(name);   // created
    ASSERT_TRUE(k1);
    ASSERT_EQ(keystore::keylen, k1->size());
    ASSERT_EQ(*k1, *keystore::key(name)); // found, the same

    GcmSecret secret([&name]() { return keystore::key(name); });
    auto sealed = secret.seal("8964");
    ASSERT_TRUE(sealed);
    ASSERT_EQ("8964", secret.open(*sealed).value_or(""));

    // the key removed, e.g. the user cleared the Credential Manager: a new key, can't open
    ASSERT_TRUE(keystore::remove(name));
    ASSERT_FALSE(secret.open(*sealed));
    ASSERT_TRUE(keystore::remove(name));
}

} // namespace anson
