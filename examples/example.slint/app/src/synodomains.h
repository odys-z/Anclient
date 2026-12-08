#pragma once

/**
 * A client's settings per domain: the user, the sealed password and the device of each domain
 * logged in to, kept in DesktopSettings::domains.
 *
 * The C++ peer of io.oz.albumtier.Synodomains.
 *
 * Rules:
 * 1. A device can log in to synodes of different domains, each with its own users and devices.
 * 2. After a successful login, save() keeps the domain's credentials, with the password sealed.
 * 3. Selecting a synode logs in with its domain's credentials(), the domain known from the
 *    synode's last login reply.
 * 4. No credentials, or a password that can't be opened: the user enters the password in
 *    settings. The settings never keep a plain password.
 *
 * @since 0.7.6
 */

#include <map>
#include <optional>
#include <string>

#include "gen/app_settings.hpp"
#include "secret.h"

namespace anson {

struct Credentials {
    string uid;
    /** plain password, nullopt if it can't be opened */
    optional<string> pswd;
    string device;
};

class Synodomains {
public:
    /**
     * Save the domain's settings after a successful login.
     *
     * @param domains domain: settings, updated
     * @param prf the login reply
     * @param pswd plain password, sealed with secret
     * @param jserv the synode's jserv logged in to
     * @return the domain's settings, nullptr if the reply has no domain
     */
    static DomainSettings* save(std::map<string, DomainSettings>& domains, const DocProfile& prf,
            const string& uid, const string& pswd, const string& jserv, ISecret& secret) {
        if (prf.domain.empty())
            return nullptr;

        DomainSettings& d = domains[prf.domain];
        d.uid     = uid;
        d.pswd    = secret.seal(pswd).value_or(""); // not sealed: not saved
        d.synode  = prf.synode;
        d.profile = prf;
        if (!prf.synode.empty())
            d.jservs[prf.synode] = jserv;
        return &d;
    }

    /**
     * @param domain e.g. the domain of the synode to log in to, from its last login reply
     * @return the domain's credentials, or nullopt if never logged in to the domain.
     * The password is nullopt if it can't be opened.
     */
    static optional<Credentials> credentials(const std::map<string, DomainSettings>& domains,
            const string& domain, ISecret& secret) {
        auto it = domain.empty() ? domains.end() : domains.find(domain);
        if (it == domains.end())
            return std::nullopt;

        const DomainSettings& d = it->second;
        return Credentials{
            d.uid,
            d.pswd.empty() ? std::nullopt : secret.open(d.pswd),
            d.profile.device.id };
    }
};

} // namespace anson
