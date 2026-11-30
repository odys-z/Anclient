#pragma once

/**
 * Folder lists of the explorer's Quick Access drawer (favorites, history): one path per line in a
 * text file of the cache folder (default_preview_dir(), see thumbnailer.h), next to the previews.
 */

#include <algorithm>
#include <filesystem>
#include <fstream>
#include <string>
#include <system_error>
#include <utility>
#include <vector>

class FolderList {
public:
    /**
     * Loads the list from file, if it exists.
     * @param file empty: kept in memory only
     * @param max_items 0: no limit; else the oldest entries beyond it are dropped
     */
    explicit FolderList(std::filesystem::path file, std::size_t max_items = 0)
        : file(std::move(file)), max_items(max_items) { load(); }

    const std::vector<std::string>& items() const { return paths; }

    /** Appends a path that isn't in the list yet, and saves. @return false if it was already there. */
    bool add(const std::string& path) {
        if (path.empty() || std::find(paths.begin(), paths.end(), path) != paths.end()) return false;
        paths.push_back(path);
        trim_back();
        save();
        return true;
    }

    /** Moves a path to the top, adding it if new, drops the oldest beyond max_items, and saves. */
    void push_front(const std::string& path) {
        if (path.empty()) return;
        if (!paths.empty() && paths.front() == path) return;   // already the latest: nothing to write
        paths.erase(std::remove(paths.begin(), paths.end(), path), paths.end());
        paths.insert(paths.begin(), path);
        trim_back();
        save();
    }

    /**
     * Moves the paths to the top, in their order (the first ends up the latest), adding the new ones,
     * drops the oldest beyond max_items, and saves once. Duplicates and empty paths are skipped.
     */
    void push_front(const std::vector<std::string>& batch) {
        std::vector<std::string> top;
        for (const auto& p : batch)
            if (!p.empty() && std::find(top.begin(), top.end(), p) == top.end()) top.push_back(p);
        if (top.empty()) return;
        if (paths.size() >= top.size() && std::equal(top.begin(), top.end(), paths.begin())) return;

        std::erase_if(paths, [&top](const std::string& p) {
            return std::find(top.begin(), top.end(), p) != top.end(); });
        paths.insert(paths.begin(), top.begin(), top.end());
        trim_back();
        save();
    }

private:
    void trim_back() {
        if (max_items > 0 && paths.size() > max_items) paths.resize(max_items);
    }

    void load() {
        if (file.empty()) return;
        std::ifstream in(file, std::ios::binary);
        for (std::string line; std::getline(in, line); ) {
            if (!line.empty() && line.back() == '\r') line.pop_back();   // written on Windows
            if (!line.empty() && std::find(paths.begin(), paths.end(), line) == paths.end())
                paths.push_back(std::move(line));
        }
        trim_back();
    }

    /** Rewrites the file with the current list. Errors are ignored: the list stays in memory. */
    void save() const {
        if (file.empty()) return;
        std::error_code ec;
        std::filesystem::create_directories(file.parent_path(), ec);

        std::ofstream out(file, std::ios::binary | std::ios::trunc);
        for (const auto& p : paths) out << p << '\n';
    }

    std::filesystem::path file;
    std::size_t max_items;
    std::vector<std::string> paths;
};
