#include "knownpath.h"

#include <algorithm>
#include <cstdlib>
#include <fstream>
#include <system_error>
#include <vector>

#include <io/odysz/anson.h>

#include "app-window.h"
#include "folder_lists.h"
#include "thumbnailer.h"

namespace anson {

namespace fs = std::filesystem;

std::string get_home_dir() {
#ifdef _WIN32
    if (const char* p = std::getenv("USERPROFILE"); p && *p) return p;
    if (const char* h = std::getenv("HOME"); h && *h) return h;
#else
    if (const char* h = std::getenv("HOME"); h && *h) return h;
#endif
    return ".";
}

std::string expand_tilde(const std::string& p) {
    if (p.empty() || p[0] != '~') {
        return p;
    }
    std::string home = anson::Anson::posix_path(anson::get_home_dir());
    if (p.size() == 1) {
        return home;
    }
    if (p[1] == '/' || p[1] == '\\') {
        return home + p.substr(1);
    }
    return p;
}

std::string normalize_path(const fs::path& raw, bool require_exists) {
    if (raw.empty()) return {};

    std::error_code ec;
    fs::path p = raw;
    std::string s = anson::Anson::posix_path(p.string());
    if (!s.empty() && s[0] == '~') {
        std::string home = anson::Anson::posix_path(get_home_dir());
        if (s.size() == 1) {
            p = fs::path(home);
        } else if (s[1] == '/') {
            p = fs::path(home) / s.substr(2);
        }
    }

    if (require_exists && !fs::exists(p, ec)) {
        return {};
    }

    fs::path resolved = fs::weakly_canonical(fs::absolute(p, ec), ec);
    if (resolved.empty()) {
        resolved = fs::absolute(p, ec);
    }
    return anson::Anson::posix_path(resolved.string());
}

#ifndef _WIN32
namespace {

std::string xdg_dir(const char* xdg_key, const std::string& home, const char* fallback_sub) {
    const char* xdg_cfg_env = std::getenv("XDG_CONFIG_HOME");
    fs::path cfg = (xdg_cfg_env && *xdg_cfg_env)
        ? (fs::path(xdg_cfg_env) / "user-dirs.dirs")
        : (fs::path(home) / ".config/user-dirs.dirs");

    std::ifstream ifs(cfg);
    std::string line;
    while (ifs && std::getline(ifs, line)) {
        auto pos = line.find('=');
        if (pos == std::string::npos) continue;
        std::string key = line.substr(0, pos);
        while (!key.empty() && (key.front() == ' ' || key.front() == '\t')) key.erase(key.begin());
        while (!key.empty() && (key.back() == ' ' || key.back() == '\t')) key.pop_back();
        if (key != xdg_key) continue;

        std::string val = line.substr(pos + 1);
        while (!val.empty() && (val.front() == ' ' || val.front() == '\t' || val.front() == '"'))
            val.erase(val.begin());
        while (!val.empty() && (val.back() == ' ' || val.back() == '\t' || val.back() == '"' || val.back() == '\r'))
            val.pop_back();

        std::string home_posix = anson::Anson::posix_path(home);
        for (const std::string& tok : {std::string("${HOME}"), std::string("$HOME")}) {
            size_t idx = 0;
            while ((idx = val.find(tok, idx)) != std::string::npos) {
                val.replace(idx, tok.size(), home_posix);
                idx += home_posix.size();
            }
        }
        if (!val.empty()) return val;
    }
    return (fs::path(home) / fallback_sub).string();
}

} // namespace

DesknownPaths collect_known_paths(bool require_exists) {
    DesknownPaths out;
    std::string home = get_home_dir();

    out.home = normalize_path(fs::path(home), require_exists);
    out.desktop_settings = normalize_path(fs::path("settings/app-settings.json"), require_exists);
    out.desktop   = normalize_path(xdg_dir("XDG_DESKTOP_DIR",   home, "Desktop"),   require_exists);
    out.documents = normalize_path(xdg_dir("XDG_DOCUMENTS_DIR", home, "Documents"), require_exists);
    out.download  = normalize_path(xdg_dir("XDG_DOWNLOAD_DIR",  home, "Downloads"), require_exists);
    out.pictures  = normalize_path(xdg_dir("XDG_PICTURES_DIR",  home, "Pictures"),  require_exists);
    out.music     = normalize_path(xdg_dir("XDG_MUSIC_DIR",     home, "Music"),     require_exists);
    out.video     = normalize_path(xdg_dir("XDG_VIDEOS_DIR",    home, "Videos"),    require_exists);

    return out;
}
#endif

#ifndef _WIN32
namespace {

/** /proc/self/mounts escapes space, tab, newline and backslash as \ooo. */
std::string unescape_mount(const std::string& s) {
    const auto is_octal = [](char c) { return c >= '0' && c <= '7'; };
    std::string out;
    for (std::size_t i = 0; i < s.size(); ++i) {
        if (s[i] == '\\' && i + 3 < s.size() && is_octal(s[i+1]) && is_octal(s[i+2]) && is_octal(s[i+3])) {
            out += static_cast<char>(std::stoi(s.substr(i + 1, 3), nullptr, 8));
            i += 3;
        } else out += s[i];
    }
    return out;
}

bool starts_with_dir(const std::string& p, const std::string& dir) {
    return p.size() > dir.size() && p.compare(0, dir.size(), dir) == 0;
}

} // namespace

std::vector<Volume> list_volumes() {
    std::vector<Volume> out{{"/", "File System", "Local"}};
    std::error_code ec;
#ifdef __APPLE__
    for (const auto& e : fs::directory_iterator("/Volumes", ec)) {
        if (e.is_symlink(ec)) continue;   // the boot volume links to "/"
        if (e.is_directory(ec)) out.push_back({e.path().string(), e.path().filename().string(), "Removable"});
    }
#else
    std::ifstream in("/proc/self/mounts");
    for (std::string device, mnt, rest; in >> device >> mnt && std::getline(in, rest); ) {
        mnt = unescape_mount(mnt);
        if (!(starts_with_dir(mnt, "/media/") || starts_with_dir(mnt, "/run/media/") || starts_with_dir(mnt, "/mnt/")))
            continue;
        if (std::find_if(out.begin(), out.end(), [&](const Volume& v) { return v.path == mnt; }) != out.end())
            continue;
        out.push_back({mnt, fs::path(mnt).filename().string(), starts_with_dir(mnt, "/mnt/") ? "Local" : "Removable"});
    }
#endif
    return out;
}
#endif

// The Quick Access drawer

namespace {

FolderList& favorites() {
    static const fs::path dir = default_preview_dir();
    static FolderList list(dir.empty() ? fs::path{} : dir / "favorites");
    return list;
}

FolderList& history() {
    static const fs::path dir = default_preview_dir();
    static FolderList list(dir.empty() ? fs::path{} : dir / "history", 20);
    return list;
}

std::shared_ptr<slint::VectorModel<PathItemData>> rows_of(const FolderList& list) {
    auto rows = std::make_shared<slint::VectorModel<PathItemData>>();
    for (const auto& p : list.items()) {
        std::string label = fs::path(p).filename().string();
        if (label.empty()) label = p;   // a drive or root
        rows->push_back(PathItemData {
            .is_folder = true,
            .indent = {},
            .fname{label},
            .size = "",
            .type = "Folder",
            .fullpath{p},
            .iselected = false,
            .syncicon = SyncingIcon::Invisible,
            .kind = FileKind::Folder});
    }
    return rows;
}

} // namespace

void load_quick_access(ExplorerModel& explorer) {
    // A folder that doesn't exist stays empty, which greys its entry out.
    const auto kp = collect_known_paths(true);
    auto& k = explorer.knowpaths;   // the Slint struct of DesknownPaths
    k.home             = kp.home;
    k.desktop_settings = kp.desktop_settings;
    k.desktop          = kp.desktop;
    k.documents        = kp.documents;
    k.download         = kp.download;
    k.pictures         = kp.pictures;
    k.music            = kp.music;
    k.video            = kp.video;

    load_drives(explorer);
    explorer.favorites = rows_of(favorites());
    explorer.history   = rows_of(history());
}

void load_drives(ExplorerModel& explorer) {
    auto rows = std::make_shared<slint::VectorModel<PathItemData>>();
    for (const auto& v : list_volumes())
        rows->push_back(PathItemData {
            .is_folder = true,
            .indent = {},
            .fname{v.label},
            .size = "",
            .type{v.kind},
            .fullpath{v.path},
            .iselected = false,
            .syncicon = SyncingIcon::Invisible,
            .kind = FileKind::Folder});
    explorer.drives = rows;
}

bool add_favorite(ExplorerModel& explorer, const std::string& path) {
    if (!favorites().add(path)) return false;
    explorer.favorites = rows_of(favorites());
    return true;
}

void add_history(ExplorerModel& explorer, const std::vector<std::string>& folders) {
    history().push_front(folders);
    explorer.history = rows_of(history());
}

} // namespace anson
