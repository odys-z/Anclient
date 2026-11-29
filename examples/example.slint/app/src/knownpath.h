#pragma once

#include <filesystem>
#include <string>

#include "gen/app_settings.hpp"

class ExplorerModel;   // ui/models.slint, generated into app-window.h

namespace anson {

std::string get_home_dir();
std::string expand_tilde(const std::string& p);
std::string normalize_path(const std::filesystem::path& raw, bool require_exists);
DesknownPaths collect_known_paths(bool require_exists);

/*
 * The explorer's Quick Access drawer: this user's known folders, the favorites and the history
 * (the last 20 opened folders). The two lists are kept in the cache folder of the previews
 * (default_preview_dir()), one path per line; each change below is saved at once.
 * The explorer model is only filled in: the caller sets it to ExplorerState.
 */

/** Fills the known folders, favorites and history of the drawer. */
void load_quick_access(ExplorerModel& explorer);

/** Appends a folder to the favorites. @return false if it already was one: the model is unchanged. */
bool add_favorite(ExplorerModel& explorer, const std::string& path);

/** Puts an opened folder at the top of the history. */
void add_history(ExplorerModel& explorer, const std::string& path);

} // namespace anson
