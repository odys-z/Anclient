#pragma once

#include <cstdlib>
#include <string>
#include <optional>
#include <algorithm>
#include <memory>
#include <vector>
#include <filesystem>
#include <unordered_set>
#include "app-window.h"
#include "gen/app_settings.hpp"
#include "synodomains.h"
#include "qrcode.h"
#include "ipcagent_manager.h"

#if defined(_WIN32) || defined(_WIN64)
#include <shellapi.h>   // ShellExecuteW; windows.h comes with ipcagent_manager.h
#else
#include <spawn.h>
#include <sys/wait.h>
#include <thread>
extern char** environ;
#endif

/**
 * Opens a file with the system's default application, e.g. a video in the default player.
 * No shell is involved, so a file name with quotes, spaces or other special characters is passed as is.
 */
inline static void open_with_default_app(const std::string& path) {
#if defined(_WIN32) || defined(_WIN64)
    const std::wstring wpath = std::filesystem::path(path).wstring();
    ShellExecuteW(nullptr, L"open", wpath.c_str(), nullptr, nullptr, SW_SHOWNORMAL);
#else
#  if defined(__APPLE__)
    const char* opener = "open";
#  else
    const char* opener = "xdg-open";
#  endif
    char* argv[] = {const_cast<char*>(opener), const_cast<char*>(path.c_str()), nullptr};
    pid_t pid;
    if (posix_spawnp(&pid, opener, nullptr, nullptr, argv, environ) == 0)
        std::thread([pid] { waitpid(pid, nullptr, 0); }).detach();   // reap it: no zombie process
#endif
}

inline static void open_browser(const std::string& url) {
#if defined(_WIN32) || defined(_WIN64)
    // Windows
    std::string command = "start " + url;
    std::system(command.c_str());
#elif defined(__APPLE__)
    // macOS
    std::string command = "open " + url;
    std::system(command.c_str());
#elif defined(__linux__)
    // Linux
    std::string command = "xdg-open " + url;
    std::system(command.c_str());
#endif
}

inline static void open_file_explorer(std::string path) {
    path = anson::EnvPath::replaceEnv(path);
#if defined(_WIN32) || defined(_WIN64)
    // Windows: Open explorer at the specific path
    std::replace(path.begin(), path.end(), '/', '\\');
    std::string formatted_path = path;
    std::string command = "explorer.exe \"" + formatted_path + "\"";
    std::system(command.c_str());
#elif defined(__APPLE__)
    // macOS: Open Finder at the specific path
    std::string command = "open \"" + path + "\"";
    std::system(command.c_str());
#elif defined(__linux__)
    // Linux: Open the default file manager
    std::string command = "xdg-open \"" + path + "\"";
    std::system(command.c_str());
#endif
}

/**
 * The album web page, i.e. the root path of every web url, for JServUrl(url, jprotocol).
 * Users never type it; whatever path is in a url is replaced by this one, and shown.
 */
inline static const anson::JProtocol web_protocol{"webview.html", nullptr};

/**
 * A web url, i.e. a JServUrl with web_protocol, scheme://host:port/webview.html, whatever path is typed.
 *
 * JServUrl::valid() also requires jprotocol.ctx (a JsonOpt for serializing), which web_protocol hasn't,
 * so every web url, typed or pinged, was rejected. WebUrl::valid() doesn't check it.
 */
class WebUrl : public anson::JServUrl {
public:
    explicit WebUrl(const string& url) : anson::JServUrl(anson::LangExt::trim(url), web_protocol) {}

    /**
     * @param port_only a port, e.g. "8900" (the legacy album_web)
     * @param on_jserv the jserv whose scheme and host the port is replaced with for guessing the web-url
     */
    WebUrl(const string& port_only, const string& on_jserv) : WebUrl(on_jserv) {
        port = std::stoi(anson::LangExt::trim(port_only));
    }

    /** Hides JServUrl::valid(): the same checks, but jprotocol.ctx, and only http(s). */
    bool valid() const {
        return !host.empty()
            && (scheme == "http" || scheme == "https")
            && anson::validUrlPort(port, {1, 65535})
            && urlValidator.isValid(jserv());
    }
};

/**
 * @param url http(s)://host[:port][/path], host[:port], or a port only, e.g. "8900".
 * @param on_jserv the jserv whose scheme and host a port-only url is taken on.
 * @return normalized url, scheme://host:port/webview.html, or "" if not valid.
 */
inline static string resolve_album_weburl(const string& url, const string& on_jserv) {
    if (anson::LangExt::isblank(url)) return "";
    WebUrl web = anson::JServUrl::valid_port(url) ? WebUrl{url, on_jserv} : WebUrl{url};
    return web.valid() ? web.jserv() : "";
}

/**
 * @return DesktopSettings::album_web, normalized by normalize_weburl(), i.e.
 * scheme://host:port/webview.html, whatever path is typed; a port-only value, e.g. "8900"
 * (also the legacy album_web), is taken on synode_jserv's host. "" if no valid host and port.
inline static string resolve_album_web(const anson::DesktopSettings& s) {
    return normalize_weburl(s.album_web, s.synode_jserv);
}
 */

/**
 * A device is locked in Settings once it has an id, named or not (settings of older versions
 * have no name); it can be reset in Settings, e.g. after the synode rejected the id.
 */
inline static bool device_locked(const anson::DesktopSettings& s) {
    return !s.device.empty();
}

/**
 * The device shown in Settings: "name [id]", or "[id]" without a name; the name being typed
 * for a device without an id.
 */
inline static string device_label(const anson::DesktopSettings& s) {
    if (s.device.empty()) return s.devname;
    return s.devname.empty() ? std::format("[{}]", s.device) : std::format("{} [{}]", s.devname, s.device);
}

/**
 * The settings of a domain to log in to: the flat settings for the current domain (s.domain),
 * otherwise the domain's credentials saved by a login, see Synodomains; a domain never logged in
 * has no password and no device id (regist_login restores the user's device of devname, or registers it).
 * After an upgrade drops DesktopSettings::domains, the current domain still works; others need
 * the password again.
 */
inline static anson::DesktopSettings domain_settings(const anson::DesktopSettings& s,
        const string& domain, anson::ISecret& secret) {
    anson::DesktopSettings d{s};
    d.domain = domain;
    if (domain == s.domain)
        return d;

    auto c = anson::Synodomains::credentials(s.domains, domain, secret);
    if (c) {
        if (!c->uid.empty()) d.admin = c->uid;
        d.domain_token = c->pswd.value_or("");   // can't be opened: the user enters it
        d.device = c->device;
        const string& name = s.domains.at(domain).profile.device.devname;
        if (!name.empty()) d.devname = name;
    }
    else {
        d.domain_token = "";
        d.device = "";
    }
    return d;
}

/**
 * Show the user, password and device of the domain selected in Settings.
 */
inline static void bind_domain(UserProfileModel& p, const anson::DesktopSettings& s,
        const string& domain, anson::ISecret& secret) {
    anson::DesktopSettings d = domain_settings(s, domain, secret);
    p.user_id_text = d.admin;
    p.password_text = d.domain_token;
    p.confirm_password_text = d.domain_token;
    p.device = device_label(d);
    p.is_device_locked = device_locked(d);
}

/**
 * jserv_list is not bind here (populated later via query_domnodes/on_domnodes,
 * it isn't shown in a ComboBox so it doesn't need the same startup seeding).
 * domains_list and synodes_list are seeded with just the configured value so
 * their ComboBoxes have a consistent (model, current-value) pair immediately;
 * on_org_domains()/on_domnodes() replace them with the full registry-provided
 * lists once those async calls return, and re-assert the configured value as
 * selected there too.
 * @brief bind_profile
 * @param p
 * @param s
 * @return true if the regiserv is different
 */
inline static bool bind_profile(UserProfileModel& p, const anson::DesktopSettings& s) {
    bool refresh =  string{p.regiserv} != s.regiserv;

    p.market_name = s.market_name;
    p.device = device_label(s);
    p.is_device_locked = device_locked(s);
    p.regiserv = s.regiserv;
    p.regist_uid  = s.centralUid.empty() ? "admin" : s.centralUid;
    p.regist_pswd = s.centralPswd;
    p.synode_jserv = s.synode_jserv;
    p.synode_web = resolve_album_weburl(s.album_web, s.synode_jserv);
    p.domains_list = std::make_shared<slint::VectorModel<slint::SharedString>>(
        std::vector<slint::SharedString>{slint::SharedString(s.domain)});
    p.domain_selected = s.domain;
    p.org_selected = s.org;
    p.synodes_list = std::make_shared<slint::VectorModel<slint::SharedString>>(
        std::vector<slint::SharedString>{slint::SharedString(s.synode_id)});
    p.jserv_list = std::make_shared<slint::VectorModel<slint::SharedString>>(
        std::vector<slint::SharedString>{slint::SharedString(s.synode_jserv)});
    p.synode_selected = s.synode_id;
    album::bind_qr(p, s.synode_id, s.synode_jserv);
    p.user_id_text = s.admin;
    p.password_text = s.domain_token;
    p.confirm_password_text = s.domain_token;
    return refresh;
}

/**
 * The kind of a file, by its extension, for the icons of the media view.
 * Only images, videos and audios are media; everything else (svg included) is a doc.
 */
inline static FileKind file_kind(const std::filesystem::path& p, bool is_dir) {
    if (is_dir) return FileKind::Folder;

    std::string ext = p.extension().string();
    std::transform(ext.begin(), ext.end(), ext.begin(), [](unsigned char c) { return std::tolower(c); });

    static const std::unordered_set<std::string> images {
        ".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp", ".tif", ".tiff", ".heic", ".heif", ".avif",
        ".dng", ".cr2", ".cr3", ".nef", ".arw", ".raf", ".orf", ".rw2" };
    static const std::unordered_set<std::string> videos {
        ".mp4", ".m4v", ".mov", ".avi", ".mkv", ".webm", ".3gp", ".mts", ".m2ts", ".wmv", ".flv", ".mpg", ".mpeg" };
    static const std::unordered_set<std::string> audios {
        ".mp3", ".m4a", ".aac", ".wav", ".flac", ".ogg", ".oga", ".opus", ".wma", ".amr", ".aiff", ".aif" };

    if (images.contains(ext)) return FileKind::Image;
    if (videos.contains(ext)) return FileKind::Video;
    if (audios.contains(ext)) return FileKind::Audio;
    return FileKind::Doc;
}

inline static void insert_synstatus(slint::ComponentWeakHandle<App> weak_ui, std::string s) {
    slint::invoke_from_event_loop([weak_ui, s = std::move(s)]() {
        if (auto ui = weak_ui.lock()) {
            auto data = (*ui)->global<ExplorerState>().get_model();
            auto status_model = data.syncing_status;
            auto vec_model = std::dynamic_pointer_cast<slint::VectorModel<slint::SharedString>>(status_model);
            if (vec_model) {
                vec_model->insert(0, slint::SharedString(s));
                while (vec_model->row_count() > 1024) {
                    vec_model->erase(vec_model->row_count() - 1);
                }
                (*ui)->global<ExplorerState>().set_model(data);
            }
        }
    });
}

inline static void insert_status(const slint::ComponentHandle<App>& ui, std::string s) {
    slint::ComponentWeakHandle<App> ui_weak = ui;
    insert_synstatus(ui_weak, s);
}

/**
 * Pops up the modal message box (App.msg-dlg). Safe to call from any thread.
 */
inline static void show_dlg(slint::ComponentWeakHandle<App> weak_ui, const string& title, const string& inform) {
    slint::invoke_from_event_loop([weak_ui, title, inform]() {
        if (auto ui = weak_ui.lock()) {
            (*ui)->invoke_show_message(slint::SharedString(title), slint::SharedString(inform));
        }
    });
}

/**
 * Validate the device name typed by the user, without changing it. A device must be named
 * before any login with regist_login. Brackets are not allowed, as the name is shown with
 * the device id, "name [id]".
 *
 * @brief validate_devname
 * @param name
 * @return the reason the name is not valid, or nullopt
 */
inline static std::optional<string> validate_devname(const string& name) {
    if (anson::LangExt::trim(name).empty())
        return "Please name this device in Settings before logging in.";
    if (name != anson::LangExt::trim(name))
        return "The device name can't start or end with spaces.";
    if (name.find_first_of("[]") != string::npos)
        return "The device name can't contain '[' or ']'.";
    if (std::any_of(name.begin(), name.end(), [](unsigned char c) { return c < 0x20 || c == 0x7f; }))
        return "The device name can't contain control characters.";
    return std::nullopt;
}

/**
 * A device without an id must be named before logging in, which registers it; a device with
 * an id logs in with it, its name, if any, still valid (the synode replies the name it has).
 */
inline static std::optional<string> validate_device(const anson::DesktopSettings& s) {
    if (s.device.empty() || !s.devname.empty())
        return validate_devname(s.devname);
    return std::nullopt;
}
