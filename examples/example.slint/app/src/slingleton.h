#pragma once

#include <algorithm>
#include <memory>

#include <ixwebsocket/IXNetSystem.h>
#include <ixwebsocket/IXWebSocket.h>

#include <io/odysz/utils.h>
#include <io/odysz/anson.h>
#include <io/odysz/entt_jserv.h>
#include <io/odysz/reflect.h>
#include <io/odysz/gen/doctier.hpp>
#include <io/odysz/gen/semantier.hpp>
#include <io/odysz/gen/registry.hpp>
#include <io/odysz/semantic/tier/docs.h>
#include <io/odysz/module/langstring.h>

#include "gen/app_settings.hpp"
#include "doclientier.h"
#include "ipcagent_manager.h"
#include "helper.h"
#include "keystore.h"
#include "secret.h"
#include "synodomains.h"

class Thumbnailer;   // thumbnailer.h
class ViewerLoader;  // thumbnailer.h

namespace anson {

  class Slingleton {

    static JsonOpt registry_opts;
    static AstMap  registry_asts;

    static Slingleton* instance;

    static AstMap  asts;
  public:
    static JsonOpt opts;

    Slingleton(const Slingleton&) = delete;
    Slingleton& operator=(const Slingleton&) = delete;
    Slingleton(Slingleton&&) = delete;
    Slingleton& operator=(Slingleton&&) = delete;

    static string settings_json;

    /** The settings file loaded by get_instance(), where a device replied by a login is saved. */
    inline static string settings_path;

    /**
     * Seals the passwords of DesktopSettings::domains, by the key of the OS key store
     * (keystore.h); no key store: nothing is sealed, and the user enters the password.
     */
    inline static GcmSecret secret{[]() { return keystore::key(); }};

    /** Desktop settings is shared accross multiple clients. */
    static DesktopSettings appsettings;

    JavaAgentController* agentController = nullptr;
    RegistryClient* registryClient = nullptr;

    AsynClienter* doclientier = nullptr;

    /**
     * Previews of the images in the media view (see thumbnailer.h), made in a worker thread.
     * The instance is never deleted: main() must reset() this after the event loop, before Slint
     * shuts down, so that the worker stops posting to the event loop.
     */
    std::unique_ptr<Thumbnailer> thumbnailer;

    /** Loads the picture of the explorer's viewer (see thumbnailer.h); reset() in main() as thumbnailer. */
    std::unique_ptr<ViewerLoader> viewer;

    string volume_path;
    connect_state constates;

    slint::ComponentWeakHandle<App> window_weak; // so registry callbacks can reach the UI thread

    queue<shared_ptr<AnsonResp>> synode_msgs;
    mutable std::mutex synode_mutex;

    // Both in slingleton.cpp, where Thumbnailer is complete: an inline constructor would also need
    // to destroy the unique_ptr member (if construction throws), in every file including this header.
    Slingleton();
    ~Slingleton();

    static Slingleton& get_instance(slint::ComponentWeakHandle<App>& appwin,
                      const string & settings_path) {
      if (instance == nullptr) {
        instance = new Slingleton();
        instance->window_weak = appwin;
        instance->setup_thumbnailer();
        instance->setup_viewer();
        register_jserv(&opts);
        register_semantier(&opts, "ast");
        register_doctier(&opts, "ast");
        register_anclient_cmake(&opts, "ast");
        register_qmltest(&opts, "ast");
        register_langstringAst(&opts);

        // settings, and validate as some fields is enforced for going on
        aninfo("Loading settings from: "s + EnvPath::replaceEnv(settings_path));
        Slingleton::settings_path = settings_path;
        instance->load_settings(settings_path, opts);
        instance->validsettings();

        if (auto err = validate_settings(appsettings))
          anwarn(std::format("App setings is invalid, file: {}, error: {}", settings_path, *err));
        else {
          aninfo("[***** DEVICE *****] "s + appsettings.device);
          anlog(std::format("org   : {}\ndomain: {}\ndevice: {}\nsynode: {}\njserv : {}\nregistry: {}",
              appsettings.org, appsettings.domain, appsettings.device,
              appsettings.synode_id, appsettings.synode_jserv, appsettings.regiserv));
        }

        // ipc
        instance->agentController = new JavaAgentController(appsettings);
        instance->agentController->start_agent(settings_path);

        // ix::initNetSystem();
        slint::invoke_from_event_loop([&appwin]() {
          anlog("[***** ix::initNetSystem *****] Initializing network subsystems after Slint event loop is spinning ...");
          ix::initNetSystem();
        });

        // doclientier
        instance->setup_doclientier(appwin, &opts);

        // registry client 
        register_jserv(&registry_opts);
        register_semantier(&registry_opts, "ast");
        register_centralclientier(&registry_opts, "ast/");
        instance->setup_regclient();

        anlog(std::format("Has volume: {}, {}: {}",
          instance->has_synode_vol(), appsettings.synode_id, appsettings.synode_vol));
      }
      return *instance;
    }

    /**
     * The port the IPC agent is listening at, found from appsettings.wsport upwards.
     * Blocks until the agent reports it.
     * @return 0 if the agent is not running or didn't report it in time.
     */
    static int ipc_port() {
      return instance && instance->agentController ? instance->agentController->wait_wsport() : 0;
    }

    bool has_synode_vol() {
      return !LangExt::isblank(appsettings.synode_id)
           && std::filesystem::exists(EnvPath::replaceEnv(appsettings.synode_vol));
    }

    bool open_volume() {
      if (has_synode_vol()) {
        open_file_explorer(appsettings.synode_vol);
        return true;
      }
      return false;
    }

    bool load_settings(const string& settings_json, const JsonOpt& opts);

    void setup_regclient();

    void setup_doclientier(const slint::ComponentWeakHandle<App> &appwin, const JsonOpt* ctx = &opts) ;

    /** Starts the preview worker, which delivers to the window of window_weak. */
    void setup_thumbnailer();

    /** Starts the viewer's picture loader, which delivers to ExplorerState.view_image of window_weak. */
    void setup_viewer();

    void query_orgdoms(const string & orgid) {
      slint::invoke_from_event_loop([this]() {
        if (auto app = window_weak.lock()) {
          auto profile = (*app)->global<UserProfile>().get_model();
          profile.detail_label = "Loading organization domains ...";
          profile.org_name = appsettings.org_name;
          (*app)->global<UserProfile>().set_model(profile);
        }
      });

      registryClient->asyquery_orgdoms(orgid,
        [this](AnsonResp& resp) {
            RegistResp& r = static_cast<RegistResp&>(resp); // no copy
            anlog("asyquery_orgdoms() resp: "s + r.toBlock(registry_opts));
            insert_synstatus(window_weak, std::format("Loaded org: {}", r.diction.org.orgId));
            on_org_domains(r); },
        [this](MsgCode::Code c, const string& e, const vector<string>& args) {
            AsynClienter::onErr(c, e, args);          // keep the log line
            clear_domains("Failed to load domains.");
            slint::invoke_from_event_loop([this]() {
              if (auto app = window_weak.lock()) {
                auto profile = (*app)->global<UserProfile>().get_model();
                profile.regist_busy = false;
                (*app)->global<UserProfile>().set_model(profile);
              }
            });
        });
    }

    void clear_domains(const string& label) {
      slint::invoke_from_event_loop([this, label]() {
        if (auto app = window_weak.lock()) {
          auto p = (*app)->global<UserProfile>().get_model();
          auto empty = [] { return std::make_shared<slint::VectorModel<slint::SharedString>>(); };
          p.domains_list        = empty();
          p.domain_selected     = "";
          p.domain_selected_idx = -1;
          p.synodes_list        = empty();   // nodes of a domain we no longer have
          p.jserv_list          = empty();
          p.synode_selected     = "";
          p.synode_selected_idx = -1;
          p.detail_label        = slint::SharedString(label);
          (*app)->global<UserProfile>().set_model(p);
        }
      });
    }

    void on_org_domains(RegistResp& res) {
      //
      anlog("on_org_domains(): \n"s + res.toBlock(registry_opts));

      vector<string> domains(res.orgDomains.begin(), res.orgDomains.end());

      string configured = appsettings.domain;
      if (!configured.empty() && std::find(domains.begin(), domains.end(), configured) == domains.end())
        domains.insert(domains.begin(), configured);

      string selected = !configured.empty() ? configured : (domains.empty() ? "" : domains.front());
      int selectIx = LangExt::ix(domains, selected);

      slint::invoke_from_event_loop([this, domains, selected, selectIx]() {
        if (auto app = window_weak.lock()) {
          auto profile = (*app)->global<UserProfile>().get_model();
          vector<slint::SharedString> sl;
          for (auto& d : domains) sl.push_back(slint::SharedString(d));

          profile.regist_busy = false;
          profile.domains_list = std::make_shared<slint::VectorModel<slint::SharedString>>(sl);
          profile.domain_selected = slint::SharedString(selected);
          profile.domain_selected_idx = selectIx;
          profile.detail_label = domains.empty() ? "No domains found." : "Loading synodes ...";
          bind_domain(profile, appsettings, selected, secret);
          (*app)->global<UserProfile>().set_model(profile);

          if (!selected.empty())
            // TODO FIXME to be verified (why it's working?)
            // passes the domain as the org argument. It should probably be profile.org_selected.
            // query_domnodes(string{profile.domain_selected}, selected);
            query_domnodes(string{profile.org_selected}, selected);
        }
      });

    }

    void query_domnodes(const string & org, const string& domain) {
      registryClient->asyquery_domconfig(org, domain,
        [this](AnsonResp& resp) { on_domnodes(static_cast<RegistResp&>(resp)); },
        [this](MsgCode::Code c, const string& e, const vector<string>& args) {
            AsynClienter::onErr(c, e, args);
            slint::invoke_from_event_loop([this]() {
              if (auto app = window_weak.lock()) {
                auto profile = (*app)->global<UserProfile>().get_model();
                profile.detail_label = "Failed to load synodes.";
                profile.regist_busy = false;
                (*app)->global<UserProfile>().set_model(profile);
              }
            });
        });
    }

    void on_domnodes(RegistResp& res) {
      anlog("on_domnodes(), handling: "s + res.toBlock(registry_opts));
      vector<string> synodes;
      for (auto& peer : res.diction.peers) synodes.push_back(peer.synid);

      string configured = appsettings.synode_id;
      string selected = synodes.empty() ? "" : synodes.front();

      for (auto& s : synodes) if (s == configured) { selected = s; break; }
      int selectIx = LangExt::ix(synodes, selected);

      string jserv;
      for (auto& peer : res.diction.peers) if (peer.synid == selected) {
        jserv = peer.jserv;
      }

      // The saved (possibly user-forced) jserv of the configured synode overrides the registry's.
      if (selected == configured && !appsettings.synode_jserv.empty())
        jserv = appsettings.synode_jserv;

      vector<Synode> peers = res.diction.peers;

      slint::invoke_from_event_loop([this, synodes, peers, selected, selectIx, jserv]() {
        if (auto app = window_weak.lock()) {
          auto profile = (*app)->global<UserProfile>().get_model();
          vector<slint::SharedString> sl;
          vector<slint::SharedString> jservlst;
          for (auto& p : peers) {
              sl.push_back(slint::SharedString(p.synid));
              jservlst.push_back(slint::SharedString(p.jserv));
          }
          profile.jserv_list = std::make_shared<slint::VectorModel<slint::SharedString>>(jservlst);
          profile.synodes_list = std::make_shared<slint::VectorModel<slint::SharedString>>(sl);
          profile.synode_selected = slint::SharedString(selected);
          profile.synode_selected_idx = selectIx;
          profile.detail_label = synodes.empty() ? "No synodes found in domain." : "Ready.";

          if (!jserv.empty())
              profile.synode_jserv = jserv;
          album::bind_qr(profile, selected, string{profile.synode_jserv});

          (*app)->global<UserProfile>().set_model(profile);
        }
      });
    }

    void on_select_synode(const slint::SharedString synid) {
        slint::invoke_from_event_loop([this, synid]() {
            if (auto app = window_weak.lock()) {

                auto profile = (*app)->global<UserProfile>().get_model();
                slint::SharedString jserv_select;
                for (int i = 0; i < profile.synodes_list->row_count(); i++)
                    if (synid == profile.synodes_list->row_data(i).value()) {
                        jserv_select = profile.jserv_list->row_data(i).value();
                        anlog(std::format("profile.synodes_list[{:d}] = {}, jserv_list[{}] : {}; ",
                                          i, std::string_view(synid), i, std::string_view(jserv_select)));
                        break;
                    }
                profile.synode_jserv = jserv_select;
                album::bind_qr(profile, string{synid}, string{jserv_select});
                (*app)->global<UserProfile>().set_model(profile);
            }
        });
    }

    /**
     * The Login button of Settings: checks the user on the synode being set up.
     * @param device the device id of the selected domain, "" for none (a domain never logged in,
     *        or a device being named): never the current domain's id, which another domain rejects.
     */
    void on_test_synlogin(const slint::ComponentHandle<App>& ui,
                          const string& uid, const string& pswd, const string& pswd2, const string& synjserv,
                          const string& device) {

        if (auto err = validate_jserv(synjserv)) {
            insert_status(ui, err.value());
            return;
        }
        if (auto err = validate_token(pswd)) {
            insert_status(ui, err.value());
            return;
        }
        if (pswd != pswd2) {
            insert_status(ui, "The password and teh confirm are not the same.");
            return;
        }

        std::string msg{std::format("login {} -> {}", uid, synjserv)};
        insert_status(ui, msg);

        SessionClient ssclient{JServUrl{synjserv, &opts}, {}, {}};

        try {
            // checks the user only: this device's id if registered (verified), otherwise none,
            // as a device that is not found is rejected, see AnSessionReq.A.registLogin
            ssclient.loginWithUri(appsettings.sysuri, uid, pswd, device,
                              [ui, this](MsgCode::Code c, const string& e, const vector<string>& args) {
            insert_status(ui, e);
            });

            if (!ssclient.ssInf.ssid.empty()) {
                insert_status(ui, "Ok!");
                auto p = ui->global<UserProfile>().get_model();
                album::bind_qr(p, string{p.synode_selected}, synjserv);
                ui->global<UserProfile>().set_model(p);
            }
        }
        catch (SemanticException e) {
            anerror(e.what());
            AsynClienter::onErr(MsgCode::Code::exIo, "Network or server failed. "s + e.what(), {});
        }
        catch (exception e) {
            anerror(e.what());
            AsynClienter::onErr(MsgCode::Code::exGeneral, e.what(), {});
        }
    }

    /**
     * Web url from a ping response of EchoReq::A::pubConfig. The synode (Echo.pubConfg()) replies
     * <pre>new AnsonResp().msg(String.format("%s:%s", appSettings.reverseIp(), appSettings.reversedWebPort(syncfg.https)))</pre>
     * i.e. resp.m = "ip:port", e.g. "192.168.0.2:8900". Tolerated:
     * - a bare IPv6 ip, "fe80::1:8900" (the port is after the last ':'), which is bracketed;
     * - a blank or "null" ip (Java formats null as "null"): the port is taken on the pinged jserv's host.
     * The scheme isn't in the response; it follows the pinged jserv's, as the port does on the server side.
     *
     * ISSUE MERGE-WEBROOT, see issues/i-2026-10-03.md
     *
     * @param resp
     * @param ui_jserv the jserv being pinged
     * @return normalized web url, or "" if resp.m has no usable port.
     */
    static string weburl_of(const AnsonResp& resp, const string& ui_jserv) {
        anlog(std::format("[ping pubConfig] resp.m: [{}]", resp.m));
        string m = LangExt::trim(resp.m);

        size_t colon = m.rfind(':');
        if (colon == string::npos) return "";

        string ip   = LangExt::trim(m.substr(0, colon));
        string port = m.substr(colon + 1);
        if (!JServUrl::valid_port(port)) return "";

        WebUrl pinged{ui_jserv};

        if (ip.empty() || ip == "null")
            m = port; // port-only, on the pinged host
        else {
            if (ip.find(':') != string::npos && ip.front() != '[')
                ip = "[" + ip + "]"; // bare IPv6
            m = std::format("{}://{}:{}", pinged.https ? "https" : "http", ip, port);
        }

        return resolve_album_weburl(m, ui_jserv);
    }

    /**
     * Ping the synode at ui_jserv (a temp jserv, not doclientier's).
     * If UserProfile.model.link_weburl is checked, the web url it reports replaces UserProfile.model.synode_web,
     * otherwise the user's text is left alone.
     * Must be called on the Slint event loop thread, as UI callbacks are.
     * @return the web url the synode reports, normalized (empty if none or not recognizable),
     *         or nullopt if the ping failed.
     */
    std::optional<string> ping_synode(const slint::ComponentHandle<App>& ui,
                     const string& org, const string& domain, const string& synid, const string& ui_jserv) {
        insert_status(ui, std::format("Pinging {}/{}/{} : {}", org, domain, synid, ui_jserv));
        // Error popped here because there is no wrapper like asyquery_domconfig() etc.
        string weburl;
        try {
            AnsonResp resp = Clients::pingLess(JServUrl{ui_jserv, &opts},
                                      appsettings.sysuri, "ping by slingleton", AsynClienter::onErr, EchoReq::A::pubConfig);
            weburl = weburl_of(resp, ui_jserv);
            insert_status(ui, "Synode web url: "s + (weburl.empty() ? "(none)"s : weburl));
        }
        catch (const SemanticException& e) {
            // Thrown by SessionClient::commit() after it has already reported through AsynClienter::onErr.
            anerror(e.what());
            return std::nullopt;
        }
        catch (const std::exception& e) {
            anerror(e.what());
            AsynClienter::onErr(MsgCode::Code::exIo, e.what(), {});
            return std::nullopt;
        }
        catch (...) {
            anerror("Caught unknown exception.");
            AsynClienter::onErr(MsgCode::Code::exGeneral, "Internal Error.", {});
            return std::nullopt;
        }

        insert_status(ui, "Pinging OK: "s + ui_jserv);

        auto profile = ui->global<UserProfile>().get_model();
        if (profile.link_weburl) {
            if (weburl.empty())
                insert_status(ui, "The synode reported no recognizable web url. Web Url is not changed.");
            else {
                profile.synode_web = slint::SharedString(weburl);
                ui->global<UserProfile>().set_model(profile);
            }
        }
        return weburl;
    }

    /**
     * To covert returns to DocsResp:
     * 
     * std::dynamic_pointer_cast<DocsResp>(returns);
     * 
     */
    shared_ptr<AnsonResp> dequeue_synode() {
      std::lock_guard<std::mutex> lock(synode_mutex);
      if (synode_msgs.size() > 0) {
        auto ret = synode_msgs.front();
        synode_msgs.pop();
        return ret;
      }
      else return nullptr;
    }

    /**
     * It's the caller's responsibility to correctly cast and retrieve the object type. Say:
     * 
     * slingle.enqueue_synode(std::make_shared<DocsResp>(msg.Body())); // allocate and copy
     * slingle.enqueue_synode(std::dynamic_cast<DocsResp>(msg.Body())); // cast to actual type at runtime, using vtable
     * 
     * shared_ptr<AnsonResp> qryptr = slingle.dequeue_synode();
     * if (!qryptr) return;
     * shared_ptr<DocsResp> qry = std::dynamic_pointer_cast<DocsResp>(qryptr);
     */
    void enqueue_synode(shared_ptr<AnsonResp> msg) {
      std::lock_guard<std::mutex> lock(synode_mutex);
      anlog("Enqueuing: "s + msg->toBlock(opts));
      synode_msgs.push(msg);
    }

    /**
     * Apply registry url & central account from the UI.
     * Re-creates the registry client only when the account changed.
     */
    std::optional<std::string> update_registry(const string& url, const string& uid, const string& pswd) {
        if (auto err = validate_jserv(url)) return err;
        if (LangExt::isblank(uid)) return "Registry user id is empty.";
        if (pswd.size() < 6 || pswd.size() > 32) return "Registry password length must be in [6, 32].";

        bool relogin = uid != appsettings.centralUid || pswd != appsettings.centralPswd;

        appsettings.regiserv    = url;
        appsettings.centralUid  = uid;
        appsettings.centralPswd = pswd;

        if (relogin) setup_regclient();
        else registryClient->setjserv(url);
        return std::nullopt;
    }

    /**
     * TODO We need a better setting validator based on semantics, maybe one generated by parser.
     */
    bool validsettings() {
        // can only be hacked
        LangExt::mustnonull(appsettings.market_id, "Market ID must not be empty!");
        LangExt::mustnonull(appsettings.synuri, "Synuri must not be empty!");
        LangExt::mustnonull(appsettings.sysuri, "Sysuri must not be empty!");
        LangExt::mustnonull(appsettings.java_path, "Java-path must not be empty!");
        LangExt::mustnonull(appsettings.wsagent_jar, "IPC-agent jar must not be empty!");
        LangExt::mustnonull(appsettings.wshost, "IPC host must not be empty!");
        LangExt::mustin(appsettings.wsport, 1024, 65536, "Starting port wsport must be in [1024, 65535]!");
        LangExt::mustnonull(appsettings.regiserv, "Registry-jserv must not be empty!");

        return !appsettings.synode_jserv.empty()
            && !appsettings.device.empty()
            && !appsettings.org.empty()
            && !Regex::asJserv(appsettings.synode_jserv).empty()
            && !appsettings.admin.empty()
            && !appsettings.domain_token.empty() && appsettings.domain_token.size() >= 4
            ;
    }

    void settings(const DesktopSettings& s) { this->appsettings = std::move(s); }

    /**
     * After a login of the doclientier (on the UI thread): save the replied device, e.g. the name the
     * synode has for a device of older settings, and the domain's credentials, with the password
     * sealed (Synodomains), then show the device in Settings as "name [id]".
     */
    void logged_in(const string& device_id, const string& devname, shared_ptr<DocProfile> prf) {
        bool changed = false;
        if (!device_id.empty() && device_id != appsettings.device) {
            appsettings.device = device_id;
            changed = true;
        }
        if (!devname.empty() && devname != appsettings.devname) {
            appsettings.devname = devname;
            changed = true;
        }
        if (prf) {
            DocProfile p{*prf};
            p.device.id = appsettings.device;
            if (p.device.devname.empty()) p.device.devname = appsettings.devname;
            if (Synodomains::save(appsettings.domains, p, appsettings.admin, appsettings.domain_token,
                                  appsettings.synode_jserv, secret))
                changed = true;
        }
        if (auto app = window_weak.lock()) {
            auto p = (*app)->global<UserProfile>().get_model();
            if (string{p.domain_selected} == appsettings.domain) {
                album::bind_qr(p, appsettings.synode_id, appsettings.synode_jserv);
                if (changed) {
                    p.device = device_label(appsettings);
                    p.is_device_locked = device_locked(appsettings);
                }
                (*app)->global<UserProfile>().set_model(p);
            }
        }
        if (!changed) return;

        if (!settings_path.empty())
            save_settings(settings_path);
        insert_synstatus(window_weak, "Device: "s + device_label(appsettings));
    }

    void save_settings(const string& pth) {
        anlog(std::format(R"("saving settings:
        market: {}, market_name: {}
        sysuri: {}, synuri: {}")",
            appsettings.market_id, appsettings.market_name,
            appsettings.sysuri, appsettings.synuri
        ));
        appsettings.to_file(pth, &opts);
    }

    /**
     * There is a validation pattern issue in slint.
     * See https://claude.ai/share/a00185d7-3a8d-460f-9c35-5fa8189b0c1f
     */
    static std::optional<std::string> validate_settings(DesktopSettings s) {
      return [&]() -> std::optional<std::string> {
            if (auto err = validate_device(s)) return err;
            if (s.market_id.empty())	return "market id is empty";
            if (s.domain.empty()) 	return "domain id is mepty";
            if (s.org.empty())		return "org id is empty";
            if (s.synode_id.empty())	return "synode id is empty";
            if (s.java_path.empty())    return "Java path cannot be empty";
            if (s.synode_jserv.empty()) return "Synode Jserv cannot be empty";
            if (s.admin.empty())        return "Admin field cannot be empty";
            if (auto err = validate_jserv(s.synode_jserv)) return err;
            if (auto err = validate_token(s.domain_token)) return err;
            return std::nullopt;
          }();
    }

    static std::optional<std::string> validate_jserv(const std::string& jservstr) {
      return Regex::asJserv(jservstr).empty() 
           ? std::optional<std::string>{"Invalid Jserv"} 
           : std::nullopt;
    }

    static std::optional<std::string> validate_token(const std::string& t) {
      return t.empty() || t.length() > 32 || t.length() < 4 
           ? std::optional<std::string>{"Invalid Token Length"} 
           : std::nullopt;
    }
  };
}
