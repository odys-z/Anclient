#include <algorithm>
#include <memory>
#include <string>
#include <io/odysz/anserializer.h>
#include "app-window.h"
#include "webview-ext.h"

// webview-ext.h -> webview.h -> gtk.h:
// `#define Status int`, which clashes with cpr::ThreadPool's `enum Status`
// So undefine Status, as gtk is done.
#ifdef Status
#undef Status
#endif

#include "slingleton.h"

// This order is to avoid compile error
#include "helper.h"
#include "knownpath.h"
#include "thumbnailer.h"
#include "window_fit.h"
#include "router.h"

int main(int argc, char **argv) {
    using namespace anson;
    using ss = slint::SharedString;

    // TODO move to synching list
    map<string, vector<LangExt::VarType>> fileselection;

    auto ui = App::create();
    slint::ComponentWeakHandle<App> ui_weak = ui;

    string settings_path = argc > 1 ? string{argv[1]} : "settings/app-settings.json";
    Slingleton& slingle = Slingleton::get_instance(ui_weak, settings_path);

    {
        auto data = ui->global<AppState>().get_model();
        data.window_title = "Portfolio Desktop";
        data.enable_vol = slingle.has_synode_vol();
        ui->global<AppState>().set_model(data);
    }

    // The Quick Access drawer: known folders, favorites and history (see knownpath.h).
    {
        auto explorer = ui->global<ExplorerState>().get_model();
        load_quick_access(explorer);
        ui->global<ExplorerState>().set_model(explorer);
    }
    ui->on_add_favorite([&](ss path) {
        auto explorer = ui->global<ExplorerState>().get_model();
        if (add_favorite(explorer, string{path})) ui->global<ExplorerState>().set_model(explorer);
    });
    ui->on_refresh_drives([&]() {
        auto explorer = ui->global<ExplorerState>().get_model();
        load_drives(explorer);
        ui->global<ExplorerState>().set_model(explorer);
    });

    ui->window().set_maximized(false);
    fit_to_work_area(*ui);   // the initial size, within the screen minus the taskbar

    WebviewHost album_view;   // the album webview window, on its own thread

    /**
     * Fill the synode list (the [i] page, SynodesState) from the settings: the current synode and
     * the synodes logged in to, sectioned by org and grouped by domain, see SynodeGroups.
     */
    auto refresh_synodes = [ui_weak]() {
        auto app = ui_weak.lock();
        if (!app) return;
        const DesktopSettings& s = Slingleton::appsettings;

        auto rows = std::make_shared<slint::VectorModel<SynodeRow>>();
        for (const auto& r : SynodeGroups::rows(s)) {
            rows->push_back(SynodeRow{
                .kind = r.kind == SynodeListRow::Kind::org_row ? SynodeRowKind::Org
                      : r.kind == SynodeListRow::Kind::domain_row ? SynodeRowKind::Domain : SynodeRowKind::Synode,
                .org{r.org}, .domain{r.domain}, .synid{r.synid}, .jserv{r.jserv},
                .current = r.current});
        }

        auto m = (*app)->global<SynodesState>().get_model();
        m.rows = rows;
        m.detail = s.synode_id.empty()
            ? "No synode is selected. Click one to log in, or set one up in User settings."
            : std::format("Current: {} of domain {}, user {}. Click a synode to log in to it.",
                          s.synode_id, s.domain, s.admin);
        (*app)->global<SynodesState>().set_model(m);
    };

    /** Show the Home page, e.g. after logging in to a synode of the list. */
    auto go_home = [ui_weak]() {
        if (auto app = ui_weak.lock()) {
            auto a = (*app)->global<AppState>().get_model();
            a.menu_id = (*app)->global<IDs>().get_m_home();
            (*app)->global<AppState>().set_model(a);
        }
    };

    ui->on_menu_changed([&](slint::SharedString page_ix) {
        std::string menu_id = string{page_ix};
        anlog(std::format("Menu changed! ID: {}", menu_id));

        if (menu_id == menu_home && !ui->global<UserProfile>().invoke_closing()) {
            return;
        }

        if (menu_id == menu_user) {
            // UserProfile is a global and survives page switches; show what's saved, not stale edits.
            // menu-changed fires before the conditional User page is instantiated (and its init queries orgs).
            auto p = ui->global<UserProfile>().get_model();
            bind_profile(p, slingle.appsettings);
            ui->global<UserProfile>().set_model(p);
        }

        if (menu_id == menu_edge)
            refresh_synodes();

        if (menu_id == menu_album) {
            album_view.open(ui_weak, slingle.appsettings);   // returns at once; raises an open window
        }
        else if (menu_id == menu_volume) {
            anlog("Launching volume explorer");
            slingle.open_volume();
        }
    });

    ui->on_echows([&](slint::SharedString msg) {
        slingle.doclientier->asy_echows(string{msg});
    });

    ui->on_pingws([&](std::shared_ptr<slint::Model<slint::SharedString>> files) {
        anlog("Ping IPC Agent clicked!");
        map<string, vector<LangExt::VarType>> filemap;

        slint::SharedString status{ShareFlag::pushing};
        for (int i = 0; i < files->row_count(); ++i) {
            auto f = files->row_data(i);
            if (!f.has_value())
                continue;

            std::string file_str(*f);
            filemap.emplace(file_str, std::vector<LangExt::VarType>{"syncing"});

            std::string updated_status = std::string(std::string_view(status)) + std::string(std::string_view(*f));
            status = slint::SharedString(" "s + updated_status);
        }

        insert_status(ui, "Ping: placing tasks ...");
        slingle.doclientier->push_files(filemap, Port::ping);
    });

    ui->on_load_folder([&](slint::SharedString pth) {
        if (pth == ".")
            pth = fs::absolute(fs::path{string{pth}}).string();

        anlog(std::format("load folder: {}, selected files: {}", std::string(pth), fileselection.size()));

        auto table_model = std::make_shared<slint::VectorModel<PathItemData>>();
        fs::path root{std::string(pth)};
        try {
            if (root.has_parent_path() && root != root.root_path()) {
                PathItemData p { true, {}, "..", "", "", slint::SharedString(root.parent_path().string()),
                                 false, SyncingIcon::Invisible, FileKind::Folder };
                table_model->push_back(p);
            }

            int media_count = 0;
            fs::directory_iterator syncpage = fs::directory_iterator(root);
            for (const auto& entry : syncpage) {
                std::string type = entry.is_directory() ? "Folder" : (entry.is_regular_file() ? "File" : "Other");
                // A folder this user can't list: marked, as opening it would fail.
                std::error_code denied_ec;
                const bool denied = entry.is_directory() && (fs::directory_iterator(entry.path(), denied_ec), bool(denied_ec));
                PathItemData row {
                    .is_folder = entry.is_directory(),
                    .indent = {},
                    .fname{entry.path().filename().string()},
                    .size{denied ? "No permission" : entry.is_regular_file() ? std::to_string(entry.file_size()) : "-"},
                    .type{type},
                    .fullpath{entry.path().string()},
                    .iselected = fileselection.find(string{row.fullpath}) != fileselection.end(),
                    .syncicon = SyncingIcon::Invisible,
                    .kind = file_kind(entry.path(), entry.is_directory()),
                    .thumb = {},
                    .denied = denied};

                if (row.kind == FileKind::Image || row.kind == FileKind::Video || row.kind == FileKind::Audio)
                    media_count++;
                table_model->push_back(row);
            }

            // Build the breadcrumb trail: one crumb per ancestor folder of `root`,
            // from the filesystem root down to the folder just loaded.
            auto crumbs_model = std::make_shared<slint::VectorModel<PathItemData>>();
            {
                fs::path abs_root = fs::absolute(root);
                std::vector<fs::path> ancestors{abs_root};
                for (fs::path walk = abs_root; walk.has_parent_path() && walk != walk.parent_path(); ) {
                    walk = walk.parent_path();
                    ancestors.push_back(walk);
                }
                std::reverse(ancestors.begin(), ancestors.end());

                for (const auto& p : ancestors) {
                    std::string label = p.filename().string();
                    if (label.empty())
                        label = p.string(); // filesystem root, e.g. "/" or "C:\"

                    PathItemData crumb {
                        .is_folder = true,
                        .indent = {},
                        .fname{label},
                        .size = "",
                        .type = "Folder",
                        .fullpath{p.string()},
                        .iselected = false,
                        .syncicon = SyncingIcon::Invisible};
                    crumbs_model->push_back(crumb);
                }
            }

            {
                auto data = ui->global<ExplorerState>().get_model();
                data.synfilelist = table_model;
                data.current_path = pth;
                data.path_crumbs = crumbs_model;
                data.media_count = media_count;
                ui->global<ExplorerState>().set_model(data);
            }

            // Previews for the images of this folder; replaces the queue of the previous folder.
            {
                std::vector<Thumbnailer::Job> jobs;
                for (std::size_t i = 0; i < table_model->row_count(); ++i)
                    if (auto r = table_model->row_data(i); r && r->kind == FileKind::Image)
                        jobs.push_back({i, string{r->fullpath}});
                slingle.thumbnailer->submit(std::move(jobs));
            }

            ui->invoke_query_syncflags();
        } catch (const fs::filesystem_error& e) {
            // e.g. a folder without permission, from the favorites, the history or a drive without media
            anerror("Filesystem error: "s + e.what());
            insert_synstatus(ui_weak, e.code() == std::errc::permission_denied
                ? "No permission to open " + string{pth}
                : "Cannot open " + string{pth} + ": " + e.code().message());
        }
    });

    ui->on_select_file([&](PathItemData fileitem, bool selected) {
        if (!selected)
            fileselection.erase(string{fileitem.fullpath});
        else
            fileselection.emplace(string{fileitem.fullpath}, std::vector<LangExt::VarType>{"syncing"});
        
        string status = std::format("Total selected files: \n{}.", map2str(fileselection, Slingleton::opts));
        anlog(status);
    });

    // The explorer's viewer shows a clicked file: load the full picture of images.
    ui->on_view_file([&](PathItemData item) {
        if (item.kind == FileKind::Image)
            slingle.viewer->request(string{item.fullpath});
    });

    // Shift-click in the explorer: mark the selectable files of rows from..to, added to the marks.
    // Each newly marked file goes through select_file(), as a click on it would.
    ui->on_select_range([&](int from, int to) {
        auto rows = ui->global<ExplorerState>().get_model().synfilelist;
        if (!rows || rows->row_count() == 0) return;
        const int last = static_cast<int>(rows->row_count()) - 1;
        const int a = std::clamp(std::min(from, to), 0, last);
        const int b = std::clamp(std::max(from, to), 0, last);
        for (int i = a; i <= b; ++i) {
            auto row = rows->row_data(i);
            if (!row || row->is_folder || row->syncicon != SyncingIcon::Invisible || row->iselected) continue;
            row->iselected = true;
            rows->set_row_data(i, *row);
            ui->invoke_select_file(*row, true);
        }
    });

    // e.g. a double-clicked video, in the system's default player
    ui->on_open_external([](slint::SharedString path) {
        open_with_default_app(string{path});
    });

    // Upload clicked: list the selected files (of every folder) for the user to confirm.
    ui->on_upload_files([&]() {
        static const auto kind_label = [](FileKind k) -> const char* {
            switch (k) {
                case FileKind::Image: return "Image";
                case FileKind::Video: return "Video";
                case FileKind::Audio: return "Audio";
                default:              return "Document";
            }
        };
        auto list = std::make_shared<slint::VectorModel<PathItemData>>();
        for (const auto& [path, flags] : fileselection) {
            const fs::path p{path};
            std::error_code ec;
            const auto size = fs::file_size(p, ec);
            const FileKind kind = file_kind(p, false);
            PathItemData row {
                .is_folder = false,
                .indent = {},
                .fname{path},               // the upload list shows full paths
                .size{ec ? "-" : std::to_string(size)},
                .type{kind_label(kind)},
                .fullpath{path},
                .iselected = true,
                .syncicon = SyncingIcon::Invisible,
                .kind = kind};
            list->push_back(row);
        }
        if (list->row_count() == 0) {
            insert_synstatus(ui, "No file is selected for upload.");
            return;
        }
        auto data = ui->global<ExplorerState>().get_model();
        data.upload_list = list;
        ui->global<ExplorerState>().set_model(data);
        ui->invoke_show_upload();
    });

    // Upload confirmed: files unchecked in the list leave the selection (and lose their mark if they
    // are in the folder shown); the others are uploaded, and their folders go into the history.
    ui->on_confirm_upload([&]() {
        auto data = ui->global<ExplorerState>().get_model();
        if (!data.upload_list) return;

        std::vector<string> folders;   // of the checked rows, in list order; add_history() drops duplicates
        for (std::size_t i = 0; i < data.upload_list->row_count(); ++i) {
            auto row = data.upload_list->row_data(i);
            if (!row) continue;
            const string path{row->fullpath};
            if (row->iselected) {
                folders.push_back(fs::path{path}.parent_path().string());
                continue;
            }
            fileselection.erase(path);

            if (data.synfilelist)
                for (std::size_t j = 0; j < data.synfilelist->row_count(); ++j)
                    if (auto r = data.synfilelist->row_data(j); r && r->iselected && string{r->fullpath} == path) {
                        r->iselected = false;
                        data.synfilelist->set_row_data(j, *r);
                    }
        }

        if (fileselection.empty()) {
            insert_synstatus(ui, "Nothing to upload.");
            return;
        }

        add_history(data, folders);
        ui->global<ExplorerState>().set_model(data);

        slingle.doclientier->push_files(fileselection);
    });

    ui->on_query_syncflags([&]() {
        fs::path root = fs::absolute(fs::path{string{ui->global<ExplorerState>().get_model().current_path}});

        map<string, vector<LangExt::VarType>> pthpage{};
        try {
            fs::directory_iterator syncpage = fs::directory_iterator(root);
            for (const auto& entry : syncpage) {
                pthpage.emplace(Anson::posix_path(entry.path().string()),
                                vector<LangExt::VarType>{ShareFlag::pushing});
            }

            slingle.doclientier->query_syncflags(pthpage, [ui_weak, &slingle, root](AnsonResp& resp) {
                // slingle.enqueue_synode(std::make_shared<DocsResp>(resp));
                if (auto* docs = dynamic_cast<DocsResp*>(&resp)) {
                    slingle.enqueue_synode(std::make_shared<DocsResp>(std::move(*docs)));
                } else {
                    anwarn("query_syncflags: unexpected response type, dropping");
                    return;
                }
                // The user may have left this folder while the query was running. Only one
                // query is in flight (AsynClienter::query_syncflags), so the queue holds just
                // this response: drop it, the follow-up query for the new folder is pending.
                slint::invoke_from_event_loop([ui_weak, &slingle, qried = root.string()]() {
                    if (auto handle = ui_weak.lock()) {
                        fs::path now = fs::absolute(fs::path{string{(*handle)->global<ExplorerState>().get_model().current_path}});
                        if (now.string() != qried) {
                            anlog("Dropping sync-flags of a folder already left: " + qried);
                            slingle.dequeue_synode();
                            return;
                        }
                        anlog("querying page ...");
                        (*handle)->invoke_update_syncflags();
                    }
                });
            });
        } catch (const fs::filesystem_error& e) {
            anerror("Querying syncing page error: "s + e.what());
        }
    });

    ui->on_update_syncflags([&, ui]() {
        // TODO: drop the query results silently if current folder changed while querying.
        shared_ptr<AnsonResp> qryptr = slingle.dequeue_synode();
        if (!qryptr) return;
        shared_ptr<DocsResp> qry = std::dynamic_pointer_cast<DocsResp>(qryptr);
        if (!qry) {
            anwarn("Dropping expected DocsResp ===========");
            anwarn(qryptr->toBlock(Slingleton::opts));
            return;
        }

        auto data = ui->global<ExplorerState>().get_model();
        auto filelist = std::dynamic_pointer_cast<slint::VectorModel<PathItemData>>(data.synfilelist);

        if (filelist) {
            std::size_t count = filelist->row_count();
            
            for (std::size_t i = 0; i < count; ++i) {
                if (auto row_opt = filelist->row_data(i)) {
                    PathItemData row = *row_opt;

                    #ifdef _WIN32
                    const string posixpath{Anson::posix_path(string{row.fullpath})};
                    #else
                    const string posixpath{row.fullpath};
                    #endif
                    // anlog(posixpath);
                    if (!qry->syncingPage.clientPaths.contains(posixpath)) continue;

                    string icon = LangExt::var_str(qry->syncingPage.clientPaths[posixpath][1]).value_or("");
                    anlog(std::format("updating sync-flag {} : {}", posixpath, icon));

                    // map string icon to SyncingIcon enum/value
                    if (icon == ShareFlag::pushing || icon == "pushing")
                        row.syncicon = SyncingIcon::Pushing;
                    else if (icon == ShareFlag::publish || icon == "publish")
                        row.syncicon = SyncingIcon::Publish;
                    else if (icon == ShareFlag::prv || icon == "prv")
                        row.syncicon = SyncingIcon::Private;
                    // else if (slingle.constates.synlink == connect_state::online)
                    //     row.syncicon = SyncingIcon::Ready4sync;
                    else
                        row.syncicon = SyncingIcon::Invisible;

                    filelist->set_row_data(i, row);
                }
            }

            // filelist rows were mutated in place on the same model instance
            // referenced by data.synfilelist, but we still round-trip through
            // set_model() (matching the original set_filelist(filelist) call)
            // in case something downstream relies on ExplorerState.model-changed firing.
            data.synfilelist = filelist;
            ui->global<ExplorerState>().set_model(data);
        }
    });

    /**
     * Open web page to a link.
     */
    ui->on_open_web([](slint::SharedString url) {
        open_browser(std::string(url));
    });

    ui->on_open_volume([&slingle]() {
        slingle.open_volume();
    });

    // user
    ui->on_query_orgdoms([&ui, &slingle](const slint::SharedString& org) {
        auto profile = ui->global<UserProfile>().get_model();

        if (auto err = slingle.update_registry(string{profile.regiserv},
                                               string{profile.regist_uid},
                                               string{profile.regist_pswd})) {
            insert_status(ui, *err);

            profile.regist_busy = false;
            ui->global<UserProfile>().set_model(profile);
            return;
        }

        slingle.query_orgdoms(string{org});
    });

    ui->on_query_domnodes([&ui, &slingle](const ss& org, const ss& domain) {
        auto profile = ui->global<UserProfile>().get_model();
        slingle.appsettings.regiserv = profile.regiserv;
        // the domain's user, password and device, see domain_settings()
        bind_domain(profile, slingle.appsettings, string{domain}, Slingleton::secret);
        ui->global<UserProfile>().set_model(profile);
        slingle.query_domnodes(string{org}, string{domain});
    });

    // ISSUE MERGE-WEBROOT, see issues/i-2026-10-03.md
    ui->on_ping_synode([&ui, &slingle](const ss& org, const ss& domain, const ss& synid, const ss& jserv) {
        auto profile = ui->global<UserProfile>().get_model();
        slingle.ping_synode(ui, string{org}, string{domain}, string{synid}, string{jserv});
    });

    ui->on_select_synode([&ui, &slingle](const ss& synid) {
        auto profile = ui->global<UserProfile>().get_model();
        slingle.on_select_synode(synid);
    });

    ui->on_test_synlogin([&ui, &slingle](const ss& uid, const ss& pswd, const ss& pswd2){
        // create a temp ssclient & a temp jserv for test login
        auto profile = ui->global<UserProfile>().get_model();
        // the selected domain's device, not the current one's; none if the device is being (re)named
        string device = profile.is_device_locked
            ? domain_settings(slingle.appsettings, string{profile.domain_selected}, Slingleton::secret).device
            : "";
        slingle.on_test_synlogin(ui, string{uid}, string{pswd}, string{pswd2}, string{profile.synode_jserv}, device);
    });

    /**
     * Commit, persist and apply settings. Must run on the Slint event loop thread:
     * setup_doclientier() deletes the live doclientier and appsettings is read by UI callbacks.
     */
    auto commit_settings = [&slingle, &settings_path, ui_weak](const DesktopSettings& s, const string& msg) {
        slingle.settings(s);
        slingle.save_settings(settings_path);
        slingle.setup_doclientier(ui_weak);
        if (auto app = ui_weak.lock()) {
            auto p = (*app)->global<UserProfile>().get_model();
            p.synode_jserv = slint::SharedString(s.synode_jserv);
            p.synode_web   = slint::SharedString(s.album_web);
            album::bind_qr(p, s.synode_id, s.synode_jserv);
            p.device = device_label(s);
            p.is_device_locked = device_locked(s);
            (*app)->global<UserProfile>().set_model(p);
        }
        anlog("saved: "s + settings_path);
        insert_synstatus(ui_weak, "Saved! "s + msg);
    };

    /**
     * Reset the device, e.g. after the synode rejected its id (DeviceUnknown): the name becomes
     * editable, and saving the settings registers this device again. Nothing is saved until then.
     */
    ui->on_reset_device([&ui, &slingle]() {
        auto p = ui->global<UserProfile>().get_model();
        p.device = slint::SharedString(slingle.appsettings.devname);
        p.is_device_locked = false;
        ui->global<UserProfile>().set_model(p);
        insert_status(ui, "Name this device and save the settings to register it again.");
    });

    /**
     * A synode clicked in the synode list (the [i] page), as Android's SynodePicker: log in to it
     * with its domain's credentials (domain_settings()), and on success make it the current synode
     * and show Home. The current synode, online, just shows Home.
     * A domain whose password isn't saved, or can't be opened, is logged in to in User settings.
     */
    ui->on_switch_synode([&ui, ui_weak, &slingle, commit_settings, refresh_synodes, go_home](
            const ss& org, const ss& domain, const ss& synid, const ss& jserv) {
        if (!string{ui->global<SynodesState>().get_model().busy}.empty())
            return;   // a login is running

        const DesktopSettings& cur = slingle.appsettings;
        const string dom{domain}, sid{synid}, js{jserv};

        if (dom == cur.domain && sid == cur.synode_id && js == cur.synode_jserv
                && ui->global<ExplorerState>().get_model().synode_linked) {
            go_home();
            return;
        }

        // kept alive by the callbacks, as the temp client keeps a reference
        auto s = std::make_shared<DesktopSettings>(domain_settings(cur, dom, Slingleton::secret));
        s->synode_id = sid;
        s->synode_jserv = js;
        if (!org.empty()) s->org = string{org};

        if (s->domain_token.empty()) {
            show_dlg(ui_weak, "Password needed",
                std::format("The password of domain {} is not saved on this computer, or can't be opened.\n"
                            "Select the domain and synode {} in User settings, enter the password and save.", dom, sid));
            return;
        }
        if (auto err = Slingleton::validate_settings(*s)) {
            show_dlg(ui_weak, "Can't log in to "s + sid, *err);
            return;
        }

        auto busy = [ui_weak](const string& synode, const string& detail) {
            if (auto app = ui_weak.lock()) {
                auto m = (*app)->global<SynodesState>().get_model();
                m.busy = slint::SharedString(synode);
                if (!detail.empty()) m.detail = slint::SharedString(detail);
                (*app)->global<SynodesState>().set_model(m);
            }
        };
        busy(sid, std::format("Logging in to {} ({}) ...", sid, js));
        insert_status(ui, std::format("Logging in to {} of domain {}: {}", sid, dom, js));

        auto temp = std::make_shared<AsynClienter>(ui_weak, *s, JServUrl{js, &Slingleton::opts},
                [](connect_state) { anlog("Temp-link should never be openned"); });

        temp->asy_regist_login(s->admin, s->domain_token, s->device, s->devname,
            [ui_weak, s, temp, js, commit_settings, refresh_synodes, go_home, busy](
                    const string& devid, const string& devname, shared_ptr<DocProfile> prf) {
                // network thread: the synode's web url, as Settings' Ping (EchoReq::A::pubConfig)
                string weburl;
                try {
                    AnsonResp r = Clients::pingLess(JServUrl{js, &Slingleton::opts}, s->sysuri,
                            "ping by synode list", AsynClienter::onErr, EchoReq::A::pubConfig);
                    weburl = Slingleton::weburl_of(r, js);
                } catch (const std::exception& e) {
                    anwarn("Synode list, pinging web url: "s + e.what());
                } catch (...) {
                    anwarn("Synode list, pinging web url failed.");
                }

                slint::invoke_from_event_loop([ui_weak, s, devid, devname, prf, weburl,
                                               commit_settings, refresh_synodes, go_home, busy]() {
                    busy("", "");
                    if (devid.empty()) {
                        show_dlg(ui_weak, "Login failed", "Logged in, but the synode returned no device id.");
                        refresh_synodes();
                        return;
                    }
                    DesktopSettings s2{*s};
                    s2.device  = devid;
                    s2.devname = devname;
                    if (!weburl.empty())
                        s2.album_web = weburl;
                    else if (s2.synode_id != Slingleton::appsettings.synode_id)
                        s2.album_web = "";   // the old synode's: set it in User settings
                    if (prf) {
                        DocProfile p{*prf};
                        p.device.id = devid;
                        p.device.devname = devname;
                        Synodomains::save(s2.domains, p, s2.admin, s2.domain_token, s2.synode_jserv,
                                          Slingleton::secret);
                    }
                    commit_settings(s2, std::format("Logged in to {} of domain {}.", s2.synode_id, s2.domain));
                    if (s2.album_web.empty())
                        insert_synstatus(ui_weak, "The synode reported no web url: set it in User settings.");
                    refresh_synodes();
                    go_home();
                });
            },
            [ui_weak, temp, refresh_synodes, busy](MsgCode::Code c, const string& m, const shared_ptr<SemanticException>& ex) {
                string t = AsynClienter::login_err_text(c, m, ex);
                anerror(t);
                slint::invoke_from_event_loop([ui_weak, t, refresh_synodes, busy]() {
                    busy("", "");
                    refresh_synodes();
                    insert_synstatus(ui_weak, "Login failed. "s + t);
                    show_dlg(ui_weak, "Login failed", t);
                });
            });
    });

    ui->on_save_userinfo([&ui, &ui_weak, &slingle, commit_settings]() {
        UserProfileModel p = ui->global<UserProfile>().get_model();

        anlog("on_save_userinfo(): jserv = "s + string{p.synode_jserv});

        // We need a better validation pattern. See https://claude.ai/share/a00185d7-3a8d-460f-9c35-5fa8189b0c1f
        if (string{p.password_text} != string{p.confirm_password_text}) {
            insert_status(ui, "Domain Token doesn't match with confirming text.");
            return;
        }

        DesktopSettings s {slingle.appsettings};
        s.regiserv = p.regiserv;
        s.centralUid  = string{p.regist_uid};
        s.centralPswd = string{p.regist_pswd};
        s.synode_id = p.synode_selected;
        s.domain = p.domain_selected;
        s.synode_jserv = p.synode_jserv;
        s.admin = string{p.user_id_text};
        s.domain_token = p.password_text;
        if (!p.is_device_locked) {
            // a new device, or one reset in Settings: registered again with this name
            s.devname = string{p.device};   // validated by validate_settings(), not changed
            s.device  = "";
        }
        else {
            // the selected domain's device, see domain_settings()
            DesktopSettings d = domain_settings(slingle.appsettings, s.domain, Slingleton::secret);
            s.device  = d.device;
            s.devname = d.devname;
        }
        s.album_web = string{p.synode_web};
        s.album_web = resolve_album_weburl(s.album_web, s.synode_jserv);
        if (s.album_web.empty() && !LangExt::isblank(string{p.synode_web})) {
            insert_status(ui, "Web Url is not recognizable: "s + string{p.synode_web});
            return;
        }

        optional<string> err = Slingleton::validate_settings(s);
        if (!err) {
            auto weburl = slingle.ping_synode(ui, string{p.org_selected}, string{p.domain_selected},
                                              string{p.synode_selected}, s.synode_jserv);
            if (!weburl) {
                insert_status(ui, "The synode is unreachable. Settings are not saved.");
                return;
            }

            if (p.link_weburl && !weburl->empty())
                s.album_web = *weburl;

            {
                auto profile = ui->global<UserProfile>().get_model();
                profile.synode_web = slint::SharedString(s.album_web);
                ui->global<UserProfile>().set_model(profile);
            }

            if (s.device.empty()) {
                // A new device, or one reset: regist_login registers it, or restores the user's
                // device of this name, see AnSessionReq.A.registLogin.
                shared_ptr temp_doclientier = std::make_shared<AsynClienter>(ui_weak, s, JServUrl{s.synode_jserv, &slingle.opts},
                        [ui_weak](connect_state connstates) {
                            anlog("Temp-link should never be openned");
                        });

                // Capture temp_doclientier in the lambdas to keep it alive until the network callback executes
                temp_doclientier->asy_regist_login(s.admin, s.domain_token, s.device, s.devname,
                    [ui_weak, s, commit_settings, temp_doclientier](const string& devid, const string& devname,
                                                                    shared_ptr<DocProfile> prf) {
                        // network thread -> UI thread
                        slint::invoke_from_event_loop([ui_weak, s, devid, devname, prf, commit_settings]() {
                            if (devid.empty()) {
                                insert_synstatus(ui_weak, "Logged in, but the synode returned no device id. Settings are not saved.");
                                return;
                            }
                            DesktopSettings s2 {s};
                            s2.device  = devid;
                            s2.devname = devname;
                            if (prf) {
                                // the domain's credentials, the password sealed, see Synodomains
                                DocProfile p{*prf};
                                p.device.id = devid;
                                p.device.devname = devname;
                                Synodomains::save(s2.domains, p, s2.admin, s2.domain_token, s2.synode_jserv,
                                                  Slingleton::secret);
                            }
                            commit_settings(s2, "");
                            show_dlg(ui_weak, "Saved",
                                     std::format("User: {}\n Device: {}\n Domain: {}",
                                                 s2.admin, device_label(s2), s2.domain));
                        });
                    },
                    [ui_weak, temp_doclientier](MsgCode::Code c, const string& m, const shared_ptr<SemanticException>& ex) {
                        string t = AsynClienter::login_err_text(c, m, ex);
                        anerror(t);
                        insert_synstatus(ui_weak, "Settings are not saved. "s + t);
                        show_dlg(ui_weak, "Login failed", t);
                    });
            }
            else {
                // device already registered
                commit_settings(s, "");
            }
        }
        else {
            anwarn(*err);
            insert_status(ui, *err);
        }
    });

    // Design Notes: call for a post load event callback API.
    auto data = ui->global<AppState>().get_model();
    data.window_title = "Portfolio Desktop";
    data.enable_vol = slingle.has_synode_vol();
    ui->global<AppState>().set_model(data);

    // Tip: syncing_status's default in slint is backed as an immutable array,
    // replace it with a VectorModel so that insert_status() can insert in place.
    {
        auto explorer = ui->global<ExplorerState>().get_model();
        explorer.syncing_status = std::make_shared<slint::VectorModel<slint::SharedString>>(
            std::vector<slint::SharedString>{"Ready"});
        ui->global<ExplorerState>().set_model(explorer);
    }

    slint::invoke_from_event_loop([&ui, &slingle, refresh_synodes]() {
        auto appstat = ui->global<AppState>().get_model();
        auto profile = ui->global<UserProfile>().get_model();

        bool reload = bind_profile(profile, slingle.appsettings);

        if (slingle.validsettings()) {
            // the synode list is the starting page, as Android's synode selecting at startup
            appstat.menu_id = menu_edge;
            refresh_synodes();
        } else {
            appstat.menu_id = menu_user;
            profile.detail_label = "Please check settings!";
        }

        ui->global<AppState>().set_model(appstat);
        ui->global<UserProfile>().set_model(profile);
    });

    try { ui->run();
    } catch(runtime_error e) {
        anerror(e.what());
    }
    album_view.close();           // close the webview window and join its thread
    slingle.thumbnailer.reset();  // stop and join the preview worker while Slint is still up
    slingle.viewer.reset();       // and the viewer's
    slingle.agentController->stop_agent();
    return 0;
}
