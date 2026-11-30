#pragma once

#include <filesystem>
#include <string>
#include <vector>

#include "gen/app_settings.hpp"

class ExplorerModel;   // ui/models.slint, generated into app-window.h

namespace anson {

std::string get_home_dir();
std::string expand_tilde(const std::string& p);
std::string normalize_path(const std::filesystem::path& raw, bool require_exists);
DesknownPaths collect_known_paths(bool require_exists);

/** A disk volume (Windows drive, or mount point elsewhere) to switch to. */
struct Volume {
    std::string path;    // root of the volume, posix style: "D:/", "/media/ody/USB"
    std::string label;   // e.g. "Data (D:)", "USB"
    std::string kind;    // "Local", "Removable", "Network" or "CD": the drawer picks the icon by it
};

/**
 * The volumes of this computer: on Windows the drive letters (a removable or CD drive without media
 * is skipped), on Linux "/" and the mounts under /media, /run/media and /mnt, on macOS "/" and /Volumes.
 */
std::vector<Volume> list_volumes();

/*
 * The explorer's Quick Access drawer: this user's known folders, the drives, the favorites and the history
 * (the last 20 folders files were uploaded from). The two lists are kept in the cache folder of the previews
 * (default_preview_dir()), one path per line; each change below is saved at once.
 * The explorer model is only filled in: the caller sets it to ExplorerState.
 */

/** Fills the known folders, favorites and history of the drawer. */
void load_quick_access(ExplorerModel& explorer);

/** Fills, or refreshes, the drives of the drawer (list_volumes()). */
void load_drives(ExplorerModel& explorer);

/** Appends a folder to the favorites. @return false if it already was one: the model is unchanged. */
bool add_favorite(ExplorerModel& explorer, const std::string& path);

/**
 * Puts the folders of a confirmed upload at the top of the history, the first one the latest.
 * Duplicates are added once; the list is saved once.
 */
void add_history(ExplorerModel& explorer, const std::vector<std::string>& folders);

} // namespace anson
