#pragma once

/**
 * The key for sealing passwords (GcmSecret), kept by the OS, never in the settings.
 *
 * Rules:
 * 1. One 256-bit random key per OS user, created at the first use, under the name keystore::album.
 * 2. Windows: a generic credential of the Credential Manager, persisted on this machine only
 *    (CRED_PERSIST_LOCAL_MACHINE); Windows protects its blob with the user's logon secrets.
 * 3. macOS: a generic password of the login Keychain, on this device only
 *    (kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly), the key as its data.
 * 4. Linux: a password of the Secret Service (GNOME Keyring, KWallet) by libsecret, in the
 *    default collection (login), the key in base64 (libsecret passwords are text).
 *    No Secret Service running, e.g. WSL or a headless session: no key.
 * 5. Any failure gives no key (std::nullopt); never a fallback key, e.g. in a file. Then no
 *    password is saved and the user enters it in settings (GcmSecret's rule 4).
 * 6. Each platform implements read_key() and write_key() only; key() and remove() are the API.
 *
 * Usage: GcmSecret secret([]() { return keystore::key(); });
 *
 * @since 0.7.6
 */

#include <optional>
#include <string>
#include <vector>

#include <openssl/rand.h>

#if defined(_WIN32)
#include <windows.h>
#include <wincred.h>
#elif defined(__APPLE__)
#include <CoreFoundation/CoreFoundation.h>
#include <Security/Security.h>
#else
#include <libsecret/secret.h>
#include <io/odysz/common.h> // AESHelper2, base64
#endif

namespace anson {

namespace keystore {

using std::optional;
using std::string;
using std::vector;

/** The name of the album's key in the OS key store. */
inline const string album = "io.oz.album/pswd-key";

constexpr size_t keylen = 32;

/** Result of reading a key: found, not found (to be created), or the key store failed. */
struct Read {
    bool failed = false;
    optional<vector<unsigned char>> key;
};

#if defined(_WIN32)

/** The name is ASCII. */
inline std::wstring wide(const string& s) { return std::wstring(s.begin(), s.end()); }

inline Read read_key(const string& name) {
    PCREDENTIALW cred = nullptr;
    if (!CredReadW(wide(name).c_str(), CRED_TYPE_GENERIC, 0, &cred))
        return Read{ GetLastError() != ERROR_NOT_FOUND, std::nullopt };

    Read r;
    if (cred->CredentialBlobSize == keylen)
        r.key = vector<unsigned char>(cred->CredentialBlob, cred->CredentialBlob + keylen);
    else r.failed = true; // not a key
    CredFree(cred);
    return r;
}

inline bool write_key(const string& name, vector<unsigned char>& k) {
    std::wstring target = wide(name);
    CREDENTIALW c{};
    c.Type               = CRED_TYPE_GENERIC;
    c.TargetName         = target.data();
    c.Comment            = const_cast<LPWSTR>(L"Key sealing the passwords saved by Album");
    c.CredentialBlobSize = (DWORD)k.size();
    c.CredentialBlob     = k.data();
    c.Persist            = CRED_PERSIST_LOCAL_MACHINE;
    c.UserName           = const_cast<LPWSTR>(L"album");
    return CredWriteW(&c, 0);
}

inline bool remove(const string& name) {
    return CredDeleteW(wide(name).c_str(), CRED_TYPE_GENERIC, 0) || GetLastError() == ERROR_NOT_FOUND;
}

#elif defined(__APPLE__)

/** Releases a CoreFoundation object at the end of a scope. */
struct CF {
    CFTypeRef ref = nullptr;
    ~CF() { if (ref) CFRelease(ref); }
};

/** The query of the key: a generic password, service = name, account = "album". */
inline CFMutableDictionaryRef query(const string& name) {
    CFMutableDictionaryRef q = CFDictionaryCreateMutable(nullptr, 0,
            &kCFTypeDictionaryKeyCallBacks, &kCFTypeDictionaryValueCallBacks);
    CF service{ CFStringCreateWithCString(nullptr, name.c_str(), kCFStringEncodingUTF8) };
    CFDictionarySetValue(q, kSecClass, kSecClassGenericPassword);
    CFDictionarySetValue(q, kSecAttrService, service.ref);
    CFDictionarySetValue(q, kSecAttrAccount, CFSTR("album"));
    return q;
}

inline Read read_key(const string& name) {
    CF q{ query(name) };
    auto d = (CFMutableDictionaryRef)q.ref;
    CFDictionarySetValue(d, kSecReturnData, kCFBooleanTrue);
    CFDictionarySetValue(d, kSecMatchLimit, kSecMatchLimitOne);

    CF data;
    OSStatus s = SecItemCopyMatching(d, &data.ref);
    if (s != errSecSuccess)
        return Read{ s != errSecItemNotFound, std::nullopt };

    auto bytes = (CFDataRef)data.ref;
    if (CFDataGetLength(bytes) != (CFIndex)keylen)
        return Read{ true, std::nullopt }; // not a key
    const UInt8* p = CFDataGetBytePtr(bytes);
    return Read{ false, vector<unsigned char>(p, p + keylen) };
}

inline bool write_key(const string& name, vector<unsigned char>& k) {
    CF q{ query(name) };
    auto d = (CFMutableDictionaryRef)q.ref;
    CF data{ CFDataCreate(nullptr, k.data(), (CFIndex)k.size()) };
    CFDictionarySetValue(d, kSecValueData, data.ref);
    CFDictionarySetValue(d, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly);
    CFDictionarySetValue(d, kSecAttrLabel, CFSTR("Key sealing the passwords saved by Album"));
    OSStatus s = SecItemAdd(d, nullptr);
    return s == errSecSuccess || s == errSecDuplicateItem; // duplicate: another process first
}

inline bool remove(const string& name) {
    CF q{ query(name) };
    OSStatus s = SecItemDelete((CFDictionaryRef)q.ref);
    return s == errSecSuccess || s == errSecItemNotFound;
}

#else // Linux, libsecret

/** The key's schema: attribute "name". */
inline const SecretSchema* schema() {
    static const SecretSchema s = {
        "io.oz.album.Key", SECRET_SCHEMA_NONE,
        { { "name", SECRET_SCHEMA_ATTRIBUTE_STRING },
          { nullptr, SECRET_SCHEMA_ATTRIBUTE_STRING } } };
    return &s;
}

inline Read read_key(const string& name) {
    GError* err = nullptr;
    gchar* b64 = secret_password_lookup_sync(schema(), nullptr, &err, "name", name.c_str(), nullptr);
    if (err) { g_error_free(err); return Read{ true, std::nullopt }; } // e.g. no Secret Service
    if (!b64) return Read{ false, std::nullopt };

    vector<unsigned char> k = AESHelper2::decode64(b64);
    secret_password_free(b64);
    if (k.size() != keylen)
        return Read{ true, std::nullopt }; // not a key
    return Read{ false, k };
}

inline bool write_key(const string& name, vector<unsigned char>& k) {
    GError* err = nullptr;
    string b64 = AESHelper2::encode64(k);
    gboolean ok = secret_password_store_sync(schema(), SECRET_COLLECTION_DEFAULT,
            "Key sealing the passwords saved by Album", b64.c_str(), nullptr, &err,
            "name", name.c_str(), nullptr);
    if (err) { g_error_free(err); return false; }
    return ok;
}

inline bool remove(const string& name) {
    GError* err = nullptr;
    secret_password_clear_sync(schema(), nullptr, &err, "name", name.c_str(), nullptr);
    if (err) { g_error_free(err); return false; }
    return true; // cleared, or not found
}

#endif

/**
 * Get the key named name, created if not found.
 * @return nullopt if the key store fails, or isn't there.
 */
inline optional<vector<unsigned char>> key(const string& name = album) {
    Read r = read_key(name);
    if (r.failed) return std::nullopt;
    if (r.key) return r.key;

    vector<unsigned char> k(keylen);
    if (RAND_bytes(k.data(), (int)keylen) != 1 || !write_key(name, k))
        return std::nullopt;

    // read back: another process (e.g. a second app instance) may have written first
    return read_key(name).key;
}

} // namespace keystore

} // namespace anson
