#pragma once

/**
 * Background preview generation for the explorer's media view.
 *
 * A preview is the middle square of an image, scaled to 96 x 96 (the EXIF orientation is not applied:
 * the pixels are used as stored). Previews are looked up in memory first, then in the disk cache, and only made from the
 * image when both miss; a newly made preview is kept in both.
 *
 * Disk cache: the hidden folder ".portfolio" in the user's cache folder (see default_preview_dir()),
 * never next to the user's media. A preview file is named by the SHA1 of the image's path, modification
 * time and size (so the folder doesn't reveal file names, and an edited image gets a new preview), and
 * holds a small header plus the preview as a zlib-compressed JPEG. The folder is readable by its owner
 * only. Cleaning it up is left to a later step.
 *
 * Pure C++ (no Slint): finished previews go to a Deliver callback, in the worker thread; the app posts
 * them to the UI thread itself (see main.cpp, on_load_folder).
 */

#include <atomic>
#include <condition_variable>
#include <cstddef>
#include <cstdint>
#include <deque>
#include <filesystem>
#include <functional>
#include <list>
#include <memory>
#include <mutex>
#include <optional>
#include <stop_token>
#include <string>
#include <thread>
#include <unordered_map>
#include <utility>
#include <vector>

/** A preview: RGB8 pixels, rows packed without padding. */
struct ThumbImage {
    std::uint32_t width  = 0;
    std::uint32_t height = 0;
    std::vector<std::uint8_t> rgb;
};

/** Width and height of a preview, in pixels. */
inline constexpr std::uint32_t preview_side = 96;

/**
 * Makes the preview of an image file: decodes it, cuts the middle square and scales it to side x side
 * (smaller squares are scaled up). The EXIF orientation is not applied.
 * Transparent pixels are blended over the tiles' dark background.
 * Supports JPEG, PNG, BMP and GIF (first frame); nothing for other formats, unreadable or broken
 * files, and images over 100 megapixels.
 */
std::optional<ThumbImage> make_thumbnail(const std::filesystem::path& file, std::uint32_t side = preview_side);

/**
 * The disk cache folder of previews:
 * $XDG_CACHE_HOME/.portfolio or ~/.cache/.portfolio on Linux, %LOCALAPPDATA%\.portfolio on Windows,
 * ~/Library/Caches/.portfolio on macOS; the temp folder's .portfolio if none of these is known.
 */
std::filesystem::path default_preview_dir();

/** The preview file name of an image: hex SHA1 of its path, modification time, size and the preview format. */
std::string preview_key(const std::string& fullpath, std::int64_t mtime, std::uintmax_t size);

/** Encodes a preview as a disk cache file (header + zlib-compressed JPEG). */
std::vector<std::uint8_t> encode_preview_file(const ThumbImage& image);

/** Decodes a disk cache file; nothing if it isn't a valid preview file of the current format. */
std::optional<ThumbImage> decode_preview_file(const std::vector<std::uint8_t>& bytes);

class Thumbnailer {
public:
    struct Job {
        std::size_t index;      // row in the folder's model
        std::string fullpath;   // the row's fullpath, to check the row is still the same on delivery
    };

    struct Delivery {
        std::uint64_t generation;
        std::shared_ptr<const std::atomic<std::uint64_t>> current;
        Job job;
        std::shared_ptr<const ThumbImage> image;

        /** False once another folder has been submitted: then the result must be dropped. */
        bool is_current() const { return current->load() == generation; }
    };

    /** Called in the worker thread. */
    using Deliver = std::function<void(Delivery)>;

    /**
     * @param disk_dir the disk cache folder, created (owner only, hidden on Windows) if missing;
     *                 empty: no disk cache
     * @param memory_entries number of previews kept in memory
     */
    explicit Thumbnailer(Deliver deliver,
                         std::filesystem::path disk_dir = default_preview_dir(),
                         std::size_t memory_entries = 512);

    Thumbnailer(const Thumbnailer&) = delete;
    Thumbnailer& operator=(const Thumbnailer&) = delete;

    /** Stops and joins the worker; jobs still queued are dropped. */
    ~Thumbnailer() = default;

    /**
     * Replaces all pending jobs with the given ones, e.g. the images of a newly loaded folder.
     * Results of earlier submissions still being made are no longer current (Delivery::is_current).
     * @return the new generation
     */
    std::uint64_t submit(std::vector<Job> jobs);

private:
    using Entry = std::pair<std::string, std::shared_ptr<const ThumbImage>>;

    void run(std::stop_token stop);
    std::shared_ptr<const ThumbImage> memory_get(const std::string& key);
    void memory_put(const std::string& key, std::shared_ptr<const ThumbImage> image);
    std::shared_ptr<const ThumbImage> disk_get(const std::string& key);
    void disk_put(const std::string& key, const ThumbImage& image);

    const Deliver deliver;
    std::filesystem::path disk_dir;   // empty if the folder can't be used
    const std::size_t memory_entries;

    // Shared with the UI thread through Delivery::current.
    const std::shared_ptr<std::atomic<std::uint64_t>> generation = std::make_shared<std::atomic<std::uint64_t>>(0);

    std::mutex mtx;
    std::condition_variable_any cv;
    std::deque<Job> queue;   // guarded by mtx

    // LRU memory cache, used by the worker thread only.
    std::list<Entry> lru;
    std::unordered_map<std::string, std::list<Entry>::iterator> memory;

    // Last member: started after, and stopped and joined before, everything above.
    std::jthread worker;
};

// ---------------------------------------------------------------------------------------------
// The explorer's viewer panel: the full picture of the clicked image.

/** A picture for the viewer: RGBA8 pixels (not premultiplied), rows packed without padding. */
struct ViewImage {
    std::uint32_t width  = 0;
    std::uint32_t height = 0;
    std::vector<std::uint8_t> rgba;
};

/**
 * Loads an image file for the viewer, scaled down (box filter) so that neither side exceeds max_side;
 * smaller images are kept as they are. Same formats and limits as make_thumbnail(); not cached.
 */
std::optional<ViewImage> load_view_image(const std::filesystem::path& file, std::uint32_t max_side);

/**
 * Loads the viewer's picture in a worker thread. Only the latest request counts: a request replaces
 * the pending one, so clicking through a folder never queues up pictures.
 */
class ViewerLoader {
public:
    struct Delivery {
        std::string fullpath;
        std::shared_ptr<const ViewImage> image;   // null: the file can't be shown
    };

    /** Called in the worker thread. */
    using Deliver = std::function<void(Delivery)>;

    explicit ViewerLoader(Deliver deliver, std::uint32_t max_side = 2560);

    ViewerLoader(const ViewerLoader&) = delete;
    ViewerLoader& operator=(const ViewerLoader&) = delete;

    /** Stops and joins the worker. */
    ~ViewerLoader() = default;

    /** Loads this file next, replacing any request not started yet. */
    void request(std::string fullpath);

private:
    void run(std::stop_token stop);

    const Deliver deliver;
    const std::uint32_t max_side;

    std::mutex mtx;
    std::condition_variable_any cv;
    std::optional<std::string> pending;   // guarded by mtx

    // Last member: started after, and stopped and joined before, everything above.
    std::jthread worker;
};
