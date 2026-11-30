#ifdef _WIN32

#ifndef NOMINMAX
#define NOMINMAX
#endif
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <shlobj.h>
#include <objbase.h>

#ifdef _MSC_VER
#pragma comment(lib, "Shell32.lib")
#pragma comment(lib, "Ole32.lib")
#endif

#include "knownpath.h"

#include <filesystem>
#include <string>
#include <vector>

namespace anson {

namespace fs = std::filesystem;

namespace {

std::string to_utf8(const wchar_t* wide) {
    int len = WideCharToMultiByte(CP_UTF8, 0, wide, -1, nullptr, 0, nullptr, nullptr);
    std::string utf8;
    if (len > 1) {
        utf8.resize(static_cast<size_t>(len - 1));
        WideCharToMultiByte(CP_UTF8, 0, wide, -1, utf8.data(), len - 1, nullptr, nullptr);
    }
    return utf8;
}

std::string windows_known_folder(const GUID& folder_id) {
    PWSTR wide_path = nullptr;
    HRESULT hr = SHGetKnownFolderPath(folder_id, KF_FLAG_DONT_VERIFY, nullptr, &wide_path);
    if (FAILED(hr) || !wide_path) {
        return {};
    }
    std::string utf8 = to_utf8(wide_path);
    CoTaskMemFree(wide_path);
    return utf8;
}

} // namespace

DesknownPaths collect_known_paths(bool require_exists) {
    DesknownPaths out;
    std::string home = get_home_dir();

    out.home = normalize_path(fs::path(home), require_exists);
    out.desktop_settings = normalize_path(fs::path("settings/app-settings.json"), require_exists);

    auto win_or = [&](const GUID& id, const char* fallback) {
        std::string kf = windows_known_folder(id);
        return normalize_path(kf.empty() ? (fs::path(home) / fallback) : fs::path(kf), require_exists);
    };

    out.desktop   = win_or(FOLDERID_Desktop,   "Desktop");
    out.documents = win_or(FOLDERID_Documents, "Documents");
    out.download  = win_or(FOLDERID_Downloads, "Downloads");
    out.pictures  = win_or(FOLDERID_Pictures,  "Pictures");
    out.music     = win_or(FOLDERID_Music,     "Music");
    out.video     = win_or(FOLDERID_Videos,    "Videos");

    return out;
}

std::vector<Volume> list_volumes() {
    std::vector<Volume> out;
    // No "There is no disk in the drive" box for an empty card reader or CD drive.
    DWORD old_mode = 0;
    SetThreadErrorMode(SEM_FAILCRITICALERRORS | SEM_NOOPENFILEERRORBOX, &old_mode);

    const DWORD mask = GetLogicalDrives();
    for (int i = 0; i < 26; ++i) {
        if (!(mask & (1u << i))) continue;
        const wchar_t root[] = { static_cast<wchar_t>(L'A' + i), L':', L'\\', L'\0' };
        const UINT type = GetDriveTypeW(root);
        if (type == DRIVE_UNKNOWN || type == DRIVE_NO_ROOT_DIR) continue;

        std::string name;
        // A disconnected network drive can block for long: its label isn't asked for.
        if (type != DRIVE_REMOTE) {
            wchar_t vol_name[MAX_PATH + 1] = {};
            if (GetVolumeInformationW(root, vol_name, MAX_PATH + 1, nullptr, nullptr, nullptr, nullptr, 0))
                name = to_utf8(vol_name);
            else if (type == DRIVE_REMOVABLE || type == DRIVE_CDROM)
                continue;   // no media
        }
        if (name.empty())
            name = type == DRIVE_REMOTE    ? "Network Drive"
                 : type == DRIVE_REMOVABLE ? "Removable Disk"
                 : type == DRIVE_CDROM     ? "CD Drive"
                 :                           "Local Disk";

        const std::string letter{ static_cast<char>('A' + i), ':' };
        const char* kind = type == DRIVE_REMOTE    ? "Network"
                         : type == DRIVE_REMOVABLE ? "Removable"
                         : type == DRIVE_CDROM     ? "CD"
                         :                           "Local";   // fixed disks, RAM disks
        out.push_back({.path=letter + "/",
                       .label=name + " (" + letter + ")",
                       .kind=kind });
    }

    SetThreadErrorMode(old_mode, nullptr);
    return out;
}

} // namespace anson

#endif // _WIN32
