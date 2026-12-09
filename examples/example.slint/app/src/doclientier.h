#pragma once

#include <io/odysz/clients.h>
#include <io/odysz/common.h>
#include <io/odysz/jprotocol.h>

#include <io/odysz/jprotocol.h>
#include <io/odysz/jclient/syn.h>
#include <io/odysz/gen/doctier.hpp>
#include <io/odysz/gen/doctier.hpp>
#include <io/odysz/semantic/tier/docs.h>
#include <gen/app_settings.hpp>

#include <atomic>

#include "app-window.h"
#include "helper.h"
#include "wsclients.h"

namespace anson {

class AsynClienter : public Doclientier {
protected:
    DesktopSettings& appsettings;

    OnMsg onmsg = [this]() -> void {
        if (!wsclient->block_poll(200)) return;

        AnsonMsg<DocsResp> rep = wsclient->pop_envelope<DocsResp>();
        if (rep.body.empty()) {
            anlog("on DocsResp: empty response body.");
            return;
        }

        if (rep.code == MsgCode::Code::ok) {
            anlog(rep.Body().m);
            string proc_report = format_proc_report(rep.Body());
            anlog(proc_report);
            insert_synstatus(window_weak, proc_report);
        }
        else if (rep.code == MsgCode::Code::_sentinel_) {
            // show be the ws connection reports
            // anlog("Show be the ws connection report ...");
        }
        else { //if (!rep.body.empty()) {
            string clientpath_state = map2str(rep.Body().syncingPage.clientPaths, *client.jserv.jprotocol.ctx);
            string status_txt = std::format("on DocsResp, msg: {}\n    {}", rep.Body().m, clientpath_state);
            anlog(status_txt);
            insert_synstatus(window_weak, status_txt);
            // Don't leave it in the status list only, where it is covered by the next message.
            show_dlg(window_weak, "Upload failed", upload_err_text(rep.Body()));
        }

        // ui_query_synchings();
        slint::invoke_from_event_loop([this]() {
            if (auto handle = window_weak.lock()) {
                anlog("querying page ...");
                (*handle)->invoke_query_syncflags();
            }
        });
    };

    const slint::ComponentWeakHandle<App> window_weak;

public:
    std::unique_ptr<WSClient> wsclient;

    inline static OnError onErr = [](MsgCode c, const string& e, const vector<string> &a) {
        anerror(std::format("[ERROR code {}], error: {}", c.to_string(c.valeur), e));
    };

    inline static OnProgress onprogress = [](const string& m, const string &a) {
        aninfo(std::vformat(m, std::make_format_args(a)));
    };

    explicit AsynClienter(const slint::ComponentWeakHandle<App>& appwin, DesktopSettings& desksets, const JServUrl& jserv, OnLink onlink)
        : Doclientier("h_photos", desksets, jserv, onlink, onErr), window_weak(appwin), appsettings(desksets) {}

    explicit AsynClienter(const slint::ComponentWeakHandle<App>& appwin, DesktopSettings& desksets, const JServUrl& jserv, OnLink onlink, OnError err)
        : Doclientier("h_photos", desksets, jserv, onlink, err), window_weak(appwin), appsettings(desksets) {}

    void reconnect_ipc();

    void push_files(const map<string, vector<LangExt::VarType>>& paths,
                    const Port& port);                          // should be SynDocollPort, FIXME untill fixing java version

    void push_files(const map<string, vector<LangExt::VarType>>& paths,
                    const string& port_code = Port::docstier) { // should be SynDocollPort, FIXME untill fixing java version
        push_files(paths, Port{client.jserv.jprotocol.ctx, port_code});
    }

    void query_synode(vector<std::string> paths) {
        std::cout << "'''''''''''''''''''''''''''''''''''''''''''''''";
    }

    /**
     * The message of a login error for the user: a coded rejection, a DocsException in
     * AnsonResp::ex, in words, the same as Android's AlbumApp.loginRejection(); otherwise msg.
     */
    static string login_err_text(MsgCode::Code c, const string& msg, const shared_ptr<SemanticException>& ex) {
        auto dx = std::dynamic_pointer_cast<DocsException>(ex);
        if (dx) {
            auto r = [&dx](size_t i) { return i < dx->reasons.size() ? dx->reasons[i] : ""s; };
            if (dx->excode == DocsExcode::UpgradeClient)
                return "This version of the app is no longer supported by the synode. Please upgrade the app.";
            if (dx->excode == DocsExcode::DeviceNotSynced)
                return std::format("This device ({0}) is registered at synode {1}, and is not synchronized here yet. "
                                   "Please try again later, or log in to {1}.", r(0), r(1));
            if (dx->excode == DocsExcode::DeviceUnknown)
                return std::format("This device ({}) is not registered in domain {}. "
                                   "Please wait for synchronization and try again, or reset the device in Settings "
                                   "to register it again.", r(0), r(1));
            if (dx->excode == DocsExcode::DevnameUsed)
                return std::format("The device name {} is used by another user of {}. "
                                   "Please choose another name in Settings.", r(0), r(1));
        }
        return msg.empty() ? std::format("Login failed ({}).", MsgCode::to_string(c)) : msg;
    }

    /**
     * Log in this device, appsettings.device named appsettings.devname, with regist_login.
     * Synchronous. Errors go to the status list.
     * @return true if logged in
     */
    /**
     * Called after a login with the replied device and profile (a DocProfile), e.g. the name the
     * synode has for a device of older settings, or a new id. Set by Slingleton, which saves them,
     * and the domain's credentials (sealed), see Synodomains.
     */
    std::function<void(const string& device_id, const string& devname, shared_ptr<DocProfile> prf)> on_logged_in;

    /** The device replied by the last login: [id, name], the name from the DocProfile. */
    std::pair<string, string> replied_device() {
        string name;
        if (auto prf = std::dynamic_pointer_cast<DocProfile>(client.profile))
            name = prf->device.devname;
        return {client.ssInf.device, name};
    }

    bool login_device() noexcept {
        if (auto e = validate_device(appsettings)) {
            insert_synstatus(window_weak, *e);
            return false;
        }
        try {
            anlog("''''''''''''''''''' login: "s + client.jserv.jserv() + " ''''''''''''''''''''''");
            bool ok = regist_login(appsettings.admin, appsettings.domain_token, appsettings.devname,
                [this](MsgCode::Code c, const string& m, const shared_ptr<SemanticException>& ex) {
                    string t = login_err_text(c, m, ex);
                    anerror(t);
                    insert_synstatus(window_weak, t);
                });
            if (ok && on_logged_in) {
                auto [id, name] = replied_device();
                on_logged_in(id, name, std::dynamic_pointer_cast<DocProfile>(client.profile));
            }
            return ok;
        } catch (const std::exception& e) {
            anerror(e.what());
            insert_synstatus(window_weak, e.what());
            return false;
        }
    }

    /**
     * Log in with regist_login in a thread, for Settings: registers the device if device_id is
     * empty, or restores it and updates its name, see AnSessionReq.A.registLogin.
     * The uri is copied, as the temporary client's settings may be gone when the thread runs.
     * @param ok with the replied device id, name and profile (a DocProfile, or null)
     */
    void asy_regist_login(const string& uid, const string& pswd, const string& device_id, const string& devname,
                          std::function<void(const string& device_id, const string& devname, shared_ptr<DocProfile> prf)> ok,
                          OnErrx err);

    void asy_echows(const string& echo = "Echo by Asynclientier from C++");

    void query_syncflags(const map<string, vector<LangExt::VarType>>& syncing_paths, OnOk ok);

    /**
     * FIXME move to syn.h?
     * @brief bringup_synlink
     * @param sets_inst
     * @return
     */
    bool bringup_synlink() {
        if (LangExt::isblank(client.ssInf.ssid) || !client.heartbeating) {
            anlog("Login to "s + appsettings.synode_jserv);
            if (!login_device()) return false;
            client.openLink(appsettings.sysuri);
        }

        if (LangExt::isblank(client.ssInf.ssid) || !client.heartbeating) {
            return false;
        }
        if (!client.heartbeating) {
            client.openLink(appsettings.sysuri);
            return false;
        }
        return true;
    }

    void turndown_synlink() {
        client.stopbeat();
    }

private:
    /** Single flight for query_syncflags(), see doclientier.cpp. */
    std::atomic<bool> querying{false};
    std::atomic<bool> query_pending{false};

    /** "Code: exSemantic, mesage:\nWhy started again?" -> "Why started again?" + file */
    static string upload_err_text(const DocsResp& resp) {
        string m = resp.m;
        if (auto nl = m.find('\n'); nl != string::npos && m.starts_with("Code: "))
            m = m.substr(nl + 1);
        if (!resp.xdoc.clientpath.empty())
            m += "\n\n" + resp.xdoc.clientpath;
        return m.empty() ? "Unknown error, see the log for details." : m;
    }

    string format_proc_report(const DocsResp& resp) {
        std::vector<std::string_view> report = LangExt::split(resp.m, ',');
        if (report.size() >= 4) {
            int current_row   = std::stoi(std::string(report[0]));
            int total_rows    = std::stoi(std::string(report[1]));
            int current_block = std::stoi(std::string(report[2]));
            int total_blocks  = std::stoi(std::string(report[3]));

            if (total_blocks > 0) {
                // reports: start (block 0), after each block (1..n), end (n)
                float percentage = std::min(100.0f, static_cast<float>(current_block) / total_blocks * 100.0f);
                return std::format("File {}/{}, {:.0f}% [{}]", current_row + 1, total_rows, percentage, resp.xdoc.clientpath);
            }
        }
        return resp.m;
    }
};

}
