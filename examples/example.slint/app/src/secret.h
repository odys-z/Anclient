#pragma once

/**
 * Sealing secrets, e.g. users' passwords, saved in the client's settings.
 *
 * The C++ peer of io.oz.albumtier.ISecret and the Android KeystoreSecret.
 *
 * Rules:
 * 1. The settings keep only sealed text; the key is never in the settings.
 * 2. A key is 256 bits, kept by the OS (Windows Credential Manager, macOS Keychain,
 *    Linux Secret Service), see the key stores of each platform (step 2).
 * 3. Sealed text is AES-256-GCM, "base64(iv):base64(ciphertext + tag)", 12-byte iv and
 *    16-byte tag, the same format as Android's KeystoreSecret (javax.crypto appends the tag).
 * 4. Any failure, e.g. no key store or the key lost, gives no value (std::nullopt):
 *    nothing is saved, or the user enters the password again. There is no fallback.
 *
 * @since 0.7.6
 */

#include <functional>
#include <optional>
#include <string>
#include <vector>

#include <openssl/evp.h>
#include <openssl/rand.h>

namespace anson {

using std::string;
using std::optional;
using std::vector;

class ISecret {
public:
    virtual ~ISecret() = default;

    /** @return the sealed text to be saved, or nullopt if failed. */
    virtual optional<string> seal(const string& plain) = 0;

    /** @return the plain text, or nullopt if it can't be opened, e.g. the key is lost. */
    virtual optional<string> open(const string& sealed) = 0;
};

/**
 * Seals with AES-256-GCM, by a key provided by a key store.
 * Platform independent; only the key provider is per OS.
 */
class GcmSecret : public ISecret {
public:
    static constexpr int keylen = 32;
    static constexpr int ivlen  = 12;
    static constexpr int taglen = 16;

    /** @return the 32-byte key, or nullopt if the key store is not available. */
    using KeyProvider = std::function<optional<vector<unsigned char>>()>;

    explicit GcmSecret(KeyProvider key) : key_(std::move(key)) {}

    optional<string> seal(const string& plain) override {
        auto key = key_ ? key_() : std::nullopt;
        if (!key || key->size() != keylen) return std::nullopt;

        vector<unsigned char> iv(ivlen);
        if (RAND_bytes(iv.data(), ivlen) != 1) return std::nullopt;

        vector<unsigned char> cipher_tag(plain.size() + taglen);
        int len = 0, fin = 0;
        EVP_CIPHER_CTX* ctx = EVP_CIPHER_CTX_new();
        bool ok = ctx
            && EVP_EncryptInit_ex(ctx, EVP_aes_256_gcm(), nullptr, nullptr, nullptr) == 1
            && EVP_CIPHER_CTX_ctrl(ctx, EVP_CTRL_GCM_SET_IVLEN, ivlen, nullptr) == 1
            && EVP_EncryptInit_ex(ctx, nullptr, nullptr, key->data(), iv.data()) == 1

            // EVP_EncryptUpdate(ctx, out, &len, in, inlen) encrypts a piece of input and writes the result to out, setting len to how many bytes it wrote.
            // You can call it many times, for example to encrypt a large file in chunks. Each call continues where the last one stopped.
            && EVP_EncryptUpdate(ctx, cipher_tag.data(), &len,
                    reinterpret_cast<const unsigned char*>(plain.data()), (int)plain.size()) == 1

            // EVP_EncryptFinal_ex(ctx, out + len, &fin) ends the encryption and writes any output still pending, setting fin to its length.
            // What "pending" means depends on the mode:
            // block mode with padding, e.g. AES-CBC: update keeps back an incomplete last block. Final pads it and writes it, so fin can be up to 16 bytes.
            // GCM encrypts byte by byte, like a stream cipher, so Update has already written everything and fin is always 0.
            && EVP_EncryptFinal_ex(ctx, cipher_tag.data() + len, &fin) == 1

            && EVP_CIPHER_CTX_ctrl(ctx, EVP_CTRL_GCM_GET_TAG, taglen, cipher_tag.data() + len + fin) == 1;

        EVP_CIPHER_CTX_free(ctx);
        if (!ok) return std::nullopt;

        cipher_tag.resize(len + fin + taglen);
        return b64(iv) + ":" + b64(cipher_tag);
    }

    optional<string> open(const string& sealed) override {
        auto i = sealed.find(':');
        if (i == string::npos || i == 0) return std::nullopt;

        auto iv = unb64(sealed.substr(0, i));
        auto ct = unb64(sealed.substr(i + 1));
        if (!iv || iv->size() != ivlen || !ct || ct->size() < taglen) return std::nullopt;

        auto key = key_ ? key_() : std::nullopt;
        if (!key || key->size() != keylen) return std::nullopt;

        int n = (int)ct->size() - taglen;
        vector<unsigned char> plain(n + 1); // +1: not empty for data()
        int len = 0, fin = 0;
        EVP_CIPHER_CTX* ctx = EVP_CIPHER_CTX_new();
        bool ok = ctx
            && EVP_DecryptInit_ex(ctx, EVP_aes_256_gcm(), nullptr, nullptr, nullptr) == 1
            && EVP_CIPHER_CTX_ctrl(ctx, EVP_CTRL_GCM_SET_IVLEN, ivlen, nullptr) == 1
            && EVP_DecryptInit_ex(ctx, nullptr, nullptr, key->data(), iv->data()) == 1
            && EVP_DecryptUpdate(ctx, plain.data(), &len, ct->data(), n) == 1
            && EVP_CIPHER_CTX_ctrl(ctx, EVP_CTRL_GCM_SET_TAG, taglen, ct->data() + n) == 1
            && EVP_DecryptFinal_ex(ctx, plain.data() + len, &fin) == 1; // fails if the tag mismatches
        EVP_CIPHER_CTX_free(ctx);
        if (!ok) return std::nullopt;

        return string(reinterpret_cast<const char*>(plain.data()), len + fin);
    }

    /** Base64, standard alphabet with padding, no new lines (Android's Base64.NO_WRAP). */
    static string b64(const vector<unsigned char>& bytes) {
        string s(4 * ((bytes.size() + 2) / 3), '\0');
        int n = EVP_EncodeBlock(reinterpret_cast<unsigned char*>(s.data()), bytes.data(), (int)bytes.size());
        s.resize(n);
        return s;
    }

    /** @return nullopt if not valid base64. */
    static optional<vector<unsigned char>> unb64(const string& s) {
        if (s.empty() || s.size() % 4 != 0) return std::nullopt;
        vector<unsigned char> bytes(s.size() / 4 * 3);
        int n = EVP_DecodeBlock(bytes.data(), reinterpret_cast<const unsigned char*>(s.data()), (int)s.size());
        if (n < 0) return std::nullopt;
        // EVP_DecodeBlock keeps the padding bytes
        if (s[s.size() - 1] == '=') n--;
        if (s[s.size() - 2] == '=') n--;
        bytes.resize(n);
        return bytes;
    }

private:
    KeyProvider key_;
};

} // namespace anson
