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

#include <algorithm>
#include <map>
#include <optional>
#include <set>
#include <string>
#include <utility>
#include <vector>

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

/**
 * A row of the synode list (the [i] page), flattened for Slint: an org's section header,
 * a domain's group header, or a synode.
 */
struct SynodeListRow {
    enum class Kind { org_row, domain_row, synode_row };
    Kind kind;
    /** "" for synodes whose org is not known, listed last, see SynodeGroups::unknownOrg */
    string org;
    string domain;
    string synid;
    string jserv;
    /** the synode of the flat settings, i.e. the one the desktop logs in to */
    bool current = false;
};

/**
 * Synodes known by the desktop, sectioned by org, then grouped by domain: the C++ peer of
 * io.oz.albumtier.SynodeGroups, for the synode list page, the desktop's synode selecting.
 *
 * The desktop knows a synode from its settings: the flat synode_id of the current domain, and
 * the synodes logged in to, DesktopSettings::domains[domain].jservs, the org learned from the
 * login reply (DocProfile.orgId). The current synode's org and domain come first; a synode
 * without a known org goes into the last section, org "".
 *
 * @since 0.1.5
 */
class SynodeGroups {
public:
    static std::vector<SynodeListRow> rows(const DesktopSettings& s) {
        struct Entry { string org, domain, synid, jserv; bool current; };
        std::vector<Entry> entries;
        std::set<std::pair<string, string>> seen; // (domain, synid)

        auto add = [&](const string& org, const string& dom, const string& synid, const string& jserv, bool cur) {
            if (synid.empty() || !seen.insert({dom, synid}).second) return;
            entries.push_back({org, dom, synid, jserv, cur});
        };

        auto org_of = [&](const string& dom, const DomainSettings& ds) {
            return !ds.profile.orgId.empty() ? ds.profile.orgId : (dom == s.domain ? s.org : "");
        };

        // the current synode, with the saved (possibly user-forced) jserv
        add(s.org, s.domain, s.synode_id, s.synode_jserv, true);

        // the current domain's other synodes, then the other domains
        if (auto it = s.domains.find(s.domain); it != s.domains.end())
            for (const auto& [synid, jserv] : it->second.jservs)
                add(org_of(s.domain, it->second), s.domain, synid, jserv, false);
        for (const auto& [dom, ds] : s.domains)
            for (const auto& [synid, jserv] : ds.jservs)
                add(org_of(dom, ds), dom, synid, jserv, false);

        // orgs and domains in the order of first appearance, the unknown org last
        std::vector<string> orgs;
        for (const auto& e : entries)
            if (!e.org.empty() && std::find(orgs.begin(), orgs.end(), e.org) == orgs.end())
                orgs.push_back(e.org);
        orgs.push_back("");

        std::vector<SynodeListRow> rows;
        for (const string& org : orgs) {
            std::vector<string> doms;
            for (const auto& e : entries)
                if (e.org == org && std::find(doms.begin(), doms.end(), e.domain) == doms.end())
                    doms.push_back(e.domain);
            if (doms.empty()) continue;

            rows.push_back({SynodeListRow::Kind::org_row, org, "", "", "", false});
            for (const string& dom : doms) {
                rows.push_back({SynodeListRow::Kind::domain_row, org, dom, "", "", false});
                for (const auto& e : entries)
                    if (e.org == org && e.domain == dom)
                        rows.push_back({SynodeListRow::Kind::synode_row, org, dom, e.synid, e.jserv, e.current});
            }
        }
        return rows;
    }
};

} // namespace anson
