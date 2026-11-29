#include "thumbnailer.h"

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <random>
#include <system_error>

#include <openssl/evp.h>

#ifdef _WIN32
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#endif

// stb_image: decoding from memory only (no stdio, so no fopen() issues with non-ASCII paths on Windows).
#define STB_IMAGE_IMPLEMENTATION
#define STBI_NO_STDIO
#define STBI_ONLY_JPEG
#define STBI_ONLY_PNG
#define STBI_ONLY_BMP
#define STBI_ONLY_GIF
#include <stb_image.h>

// stb_image_write: JPEG encoding and zlib compression of the disk cache files.
#define STB_IMAGE_WRITE_IMPLEMENTATION
#define STBI_WRITE_NO_STDIO
#include <stb_image_write.h>

namespace fs = std::filesystem;

namespace {

constexpr std::uintmax_t max_file_bytes = std::uintmax_t{256} << 20;  // 256 MiB
constexpr std::uint64_t  max_pixels     = 100'000'000;                 // 100 MP

/** Transparent pixels are blended over this, about the colour of a tile on the explorer's background. */
constexpr std::uint8_t backdrop[3] = {0x26, 0x26, 0x26};

/** Disk cache file: magic, format version, 3 reserved bytes, then the zlib-compressed JPEG. */
constexpr char          file_magic[4] = {'P', 'F', 'P', 'V'};
constexpr std::uint8_t  file_version  = 1;
constexpr std::size_t   file_header   = 8;
constexpr int           jpeg_quality  = 85;

/** Goes into the key: changing the preview's size or format must not pick up old files. */
constexpr const char*   key_format    = "portfolio-preview|96|jpeg85|v1";

std::optional<std::vector<std::uint8_t>> read_file(const fs::path& file, std::uintmax_t limit) {
    std::error_code ec;
    const auto size = fs::file_size(file, ec);
    if (ec || size == 0 || size > limit) return std::nullopt;

    std::ifstream in(file, std::ios::binary);
    if (!in) return std::nullopt;

    std::vector<std::uint8_t> bytes(static_cast<std::size_t>(size));
    if (!in.read(reinterpret_cast<char*>(bytes.data()), static_cast<std::streamsize>(size)))
        return std::nullopt;
    return bytes;
}

/**
 * Area-averaging (box filter) scaling of an s x s square of an RGBA8 image with row length `stride`
 * pixels, to a side x side RGB8 image; transparent pixels are blended over the backdrop.
 */
ThumbImage scale_square(const std::uint8_t* src, std::uint32_t stride, std::uint32_t s, std::uint32_t side) {
    ThumbImage out{side, side, std::vector<std::uint8_t>(std::size_t{side} * side * 3)};
    const double f = double(s) / side;

    for (std::uint32_t y = 0; y < side; ++y) {
        const auto y0 = std::min(s - 1, static_cast<std::uint32_t>(y * f));
        const auto y1 = std::max(y0 + 1, std::min(s, static_cast<std::uint32_t>(std::ceil((y + 1) * f))));
        for (std::uint32_t x = 0; x < side; ++x) {
            const auto x0 = std::min(s - 1, static_cast<std::uint32_t>(x * f));
            const auto x1 = std::max(x0 + 1, std::min(s, static_cast<std::uint32_t>(std::ceil((x + 1) * f))));

            std::uint64_t sum[4] = {0, 0, 0, 0};
            for (std::uint32_t sy = y0; sy < y1; ++sy) {
                const std::uint8_t* p = src + (std::size_t{sy} * stride + x0) * 4;
                for (std::uint32_t sx = x0; sx < x1; ++sx, p += 4) {
                    // weight the colour by alpha, so transparent pixels don't darken the edges
                    sum[0] += std::uint64_t{p[0]} * p[3];
                    sum[1] += std::uint64_t{p[1]} * p[3];
                    sum[2] += std::uint64_t{p[2]} * p[3];
                    sum[3] += p[3];
                }
            }
            const std::uint64_t n = std::uint64_t{y1 - y0} * (x1 - x0);
            const double alpha = double(sum[3]) / (255.0 * n);   // average coverage, 0..1

            std::uint8_t* q = out.rgb.data() + (std::size_t{y} * side + x) * 3;
            for (int c = 0; c < 3; ++c) {
                const double colour = sum[3] > 0 ? double(sum[c]) / sum[3] : 0.0;
                q[c] = static_cast<std::uint8_t>(std::lround(colour * alpha + backdrop[c] * (1.0 - alpha)));
            }
        }
    }
    return out;
}

/** Area-averaging (box filter) downscale of an RGBA8 image, keeping its alpha. */
ViewImage downscale_rgba(const std::uint8_t* src, std::uint32_t sw, std::uint32_t sh,
                         std::uint32_t dw, std::uint32_t dh) {
    ViewImage out{dw, dh, std::vector<std::uint8_t>(std::size_t{dw} * dh * 4)};
    const double fx = double(sw) / dw, fy = double(sh) / dh;

    for (std::uint32_t y = 0; y < dh; ++y) {
        const auto y0 = std::min(sh - 1, static_cast<std::uint32_t>(y * fy));
        const auto y1 = std::max(y0 + 1, std::min(sh, static_cast<std::uint32_t>(std::ceil((y + 1) * fy))));
        for (std::uint32_t x = 0; x < dw; ++x) {
            const auto x0 = std::min(sw - 1, static_cast<std::uint32_t>(x * fx));
            const auto x1 = std::max(x0 + 1, std::min(sw, static_cast<std::uint32_t>(std::ceil((x + 1) * fx))));

            std::uint64_t sum[4] = {0, 0, 0, 0};
            for (std::uint32_t sy = y0; sy < y1; ++sy) {
                const std::uint8_t* p = src + (std::size_t{sy} * sw + x0) * 4;
                for (std::uint32_t sx = x0; sx < x1; ++sx, p += 4) {
                    sum[0] += std::uint64_t{p[0]} * p[3];
                    sum[1] += std::uint64_t{p[1]} * p[3];
                    sum[2] += std::uint64_t{p[2]} * p[3];
                    sum[3] += p[3];
                }
            }
            const std::uint64_t n = std::uint64_t{y1 - y0} * (x1 - x0);
            std::uint8_t* q = out.rgba.data() + (std::size_t{y} * dw + x) * 4;
            if (sum[3] > 0) {
                q[0] = static_cast<std::uint8_t>(sum[0] / sum[3]);
                q[1] = static_cast<std::uint8_t>(sum[1] / sum[3]);
                q[2] = static_cast<std::uint8_t>(sum[2] / sum[3]);
            }
            q[3] = static_cast<std::uint8_t>(sum[3] / n);
        }
    }
    return out;
}

/** Creates the disk cache folder if missing: readable by its owner only, and hidden on Windows. */
bool prepare_dir(const fs::path& dir) {
    std::error_code ec;
    fs::create_directories(dir, ec);
    if (ec || !fs::is_directory(dir, ec)) return false;
#ifdef _WIN32
    const DWORD attrs = GetFileAttributesW(dir.c_str());
    if (attrs != INVALID_FILE_ATTRIBUTES && !(attrs & FILE_ATTRIBUTE_HIDDEN))
        SetFileAttributesW(dir.c_str(), attrs | FILE_ATTRIBUTE_HIDDEN);
#else
    fs::permissions(dir, fs::perms::owner_all, fs::perm_options::replace, ec);
#endif
    return true;
}

} // namespace

std::optional<ThumbImage> make_thumbnail(const fs::path& file, std::uint32_t side) {
    const auto bytes = read_file(file, max_file_bytes);
    if (!bytes) return std::nullopt;

    const auto* data = bytes->data();
    const int len = static_cast<int>(bytes->size());

    int w = 0, h = 0, comp = 0;
    if (!stbi_info_from_memory(data, len, &w, &h, &comp) || w <= 0 || h <= 0
        || std::uint64_t(w) * std::uint64_t(h) > max_pixels)
        return std::nullopt;

    std::unique_ptr<stbi_uc, void (*)(void*)> pixels(
        stbi_load_from_memory(data, len, &w, &h, &comp, 4), stbi_image_free);
    if (!pixels) return std::nullopt;

    // the middle square
    const auto W = static_cast<std::uint32_t>(w), H = static_cast<std::uint32_t>(h);
    const std::uint32_t s = std::min(W, H);
    const std::uint8_t* square = pixels.get() + (std::size_t{(H - s) / 2} * W + (W - s) / 2) * 4;

    return scale_square(square, W, s, side);
}

fs::path default_preview_dir() {
    auto env = [](const char* name) -> const char* {
        const char* v = std::getenv(name);
        return v && *v ? v : nullptr;
    };
#if defined(_WIN32)
    if (const char* d = env("LOCALAPPDATA")) return fs::path(d) / ".portfolio";
#elif defined(__APPLE__)
    if (const char* home = env("HOME")) return fs::path(home) / "Library" / "Caches" / ".portfolio";
#else
    if (const char* d = env("XDG_CACHE_HOME")) return fs::path(d) / ".portfolio";
    if (const char* home = env("HOME")) return fs::path(home) / ".cache" / ".portfolio";
#endif
    std::error_code ec;
    const auto tmp = fs::temp_directory_path(ec);
    return ec ? fs::path{} : tmp / ".portfolio";
}

std::string preview_key(const std::string& fullpath, std::int64_t mtime, std::uintmax_t size) {
    const std::string text = fullpath + '\n' + std::to_string(mtime) + '\n' + std::to_string(size) + '\n' + key_format;

    unsigned char md[EVP_MAX_MD_SIZE];
    unsigned int mdlen = 0;
    if (!EVP_Digest(text.data(), text.size(), md, &mdlen, EVP_sha1(), nullptr)) return {};

    static constexpr char hex[] = "0123456789abcdef";
    std::string key(std::size_t{mdlen} * 2, '0');
    for (unsigned int i = 0; i < mdlen; ++i) {
        key[2 * i]     = hex[md[i] >> 4];
        key[2 * i + 1] = hex[md[i] & 0xF];
    }
    return key;
}

std::vector<std::uint8_t> encode_preview_file(const ThumbImage& image) {
    std::vector<std::uint8_t> jpeg;
    const auto append = [](void* ctx, void* data, int size) {
        auto* out = static_cast<std::vector<std::uint8_t>*>(ctx);
        out->insert(out->end(), static_cast<std::uint8_t*>(data), static_cast<std::uint8_t*>(data) + size);
    };
    if (!stbi_write_jpg_to_func(append, &jpeg, static_cast<int>(image.width), static_cast<int>(image.height),
                                3, image.rgb.data(), jpeg_quality))
        return {};

    int zlen = 0;
    std::unique_ptr<unsigned char, void (*)(void*)> z(
        stbi_zlib_compress(jpeg.data(), static_cast<int>(jpeg.size()), &zlen, 8), std::free);
    if (!z || zlen <= 0) return {};

    std::vector<std::uint8_t> file(file_header + static_cast<std::size_t>(zlen), 0);
    std::memcpy(file.data(), file_magic, sizeof file_magic);
    file[4] = file_version;
    std::memcpy(file.data() + file_header, z.get(), static_cast<std::size_t>(zlen));
    return file;
}

std::optional<ThumbImage> decode_preview_file(const std::vector<std::uint8_t>& bytes) {
    if (bytes.size() <= file_header || std::memcmp(bytes.data(), file_magic, sizeof file_magic) != 0
        || bytes[4] != file_version)
        return std::nullopt;

    int jlen = 0;
    std::unique_ptr<char, void (*)(void*)> jpeg(
        stbi_zlib_decode_malloc(reinterpret_cast<const char*>(bytes.data() + file_header),
                                static_cast<int>(bytes.size() - file_header), &jlen),
        stbi_image_free);
    if (!jpeg || jlen <= 0) return std::nullopt;

    int w = 0, h = 0, comp = 0;
    std::unique_ptr<stbi_uc, void (*)(void*)> pixels(
        stbi_load_from_memory(reinterpret_cast<const stbi_uc*>(jpeg.get()), jlen, &w, &h, &comp, 3),
        stbi_image_free);
    if (!pixels || w != int(preview_side) || h != int(preview_side)) return std::nullopt;

    const std::size_t n = std::size_t{preview_side} * preview_side * 3;
    return ThumbImage{preview_side, preview_side, std::vector<std::uint8_t>(pixels.get(), pixels.get() + n)};
}

// ---------------------------------------------------------------------------------------------

Thumbnailer::Thumbnailer(Deliver deliver, fs::path disk_dir, std::size_t memory_entries)
    : deliver(std::move(deliver)),
      disk_dir(!disk_dir.empty() && prepare_dir(disk_dir) ? std::move(disk_dir) : fs::path{}),
      memory_entries(memory_entries),
      worker([this](std::stop_token stop) { run(stop); }) {}

std::uint64_t Thumbnailer::submit(std::vector<Job> jobs) {
    std::uint64_t gen;
    {
        std::lock_guard lock(mtx);
        queue.assign(std::make_move_iterator(jobs.begin()), std::make_move_iterator(jobs.end()));
        gen = generation->fetch_add(1) + 1;
    }
    cv.notify_one();
    return gen;
}

void Thumbnailer::run(std::stop_token stop) {
    while (!stop.stop_requested()) {
        Job job;
        std::uint64_t gen;
        {
            std::unique_lock lock(mtx);
            if (!cv.wait(lock, stop, [this] { return !queue.empty(); }))
                return;  // stop requested
            job = std::move(queue.front());
            queue.pop_front();
            gen = generation->load();
        }

        const fs::path file{job.fullpath};
        std::error_code ec;
        const auto mtime = fs::last_write_time(file, ec);
        if (ec) continue;
        const auto size = fs::file_size(file, ec);
        if (ec) continue;
        const std::string key = preview_key(job.fullpath, mtime.time_since_epoch().count(), size);
        if (key.empty()) continue;

        // memory, then disk, then make it
        auto image = memory_get(key);
        if (!image) {
            image = disk_get(key);
            if (!image) {
                auto made = make_thumbnail(file);
                if (!made) continue;   // unsupported or broken: the tile keeps its icon
                image = std::make_shared<const ThumbImage>(std::move(*made));
                disk_put(key, *image);
            }
            memory_put(key, image);
        }

        if (stop.stop_requested()) return;
        if (generation->load() != gen) continue;  // another folder was loaded meanwhile

        deliver(Delivery{gen, generation, std::move(job), std::move(image)});
    }
}

std::shared_ptr<const ThumbImage> Thumbnailer::memory_get(const std::string& key) {
    auto it = memory.find(key);
    if (it == memory.end()) return nullptr;
    lru.splice(lru.begin(), lru, it->second);   // most recently used first
    return it->second->second;
}

void Thumbnailer::memory_put(const std::string& key, std::shared_ptr<const ThumbImage> image) {
    if (memory_entries == 0) return;
    lru.emplace_front(key, std::move(image));
    memory[key] = lru.begin();
    while (lru.size() > memory_entries) {
        memory.erase(lru.back().first);
        lru.pop_back();
    }
}

std::shared_ptr<const ThumbImage> Thumbnailer::disk_get(const std::string& key) {
    if (disk_dir.empty()) return nullptr;
    const auto bytes = read_file(disk_dir / key, std::uintmax_t{1} << 20);
    if (!bytes) return nullptr;
    auto image = decode_preview_file(*bytes);
    return image ? std::make_shared<const ThumbImage>(std::move(*image)) : nullptr;
}

void Thumbnailer::disk_put(const std::string& key, const ThumbImage& image) {
    if (disk_dir.empty()) return;
    const auto bytes = encode_preview_file(image);
    if (bytes.empty()) return;

    // Written under a temporary name, then renamed: never a half-written preview, even with two
    // instances of the app or a crash.
    static thread_local std::mt19937_64 rng{std::random_device{}()};
    const fs::path tmp = disk_dir / (key + ".tmp" + std::to_string(rng()));
    {
        std::ofstream out(tmp, std::ios::binary | std::ios::trunc);
        if (!out) return;
        out.write(reinterpret_cast<const char*>(bytes.data()), static_cast<std::streamsize>(bytes.size()));
        if (!out) { out.close(); std::error_code ec; fs::remove(tmp, ec); return; }
    }
    std::error_code ec;
    fs::rename(tmp, disk_dir / key, ec);
    if (ec) fs::remove(tmp, ec);
}

// ---------------------------------------------------------------------------------------------

std::optional<ViewImage> load_view_image(const fs::path& file, std::uint32_t max_side) {
    const auto bytes = read_file(file, max_file_bytes);
    if (!bytes) return std::nullopt;

    const auto* data = bytes->data();
    const int len = static_cast<int>(bytes->size());

    int w = 0, h = 0, comp = 0;
    if (!stbi_info_from_memory(data, len, &w, &h, &comp) || w <= 0 || h <= 0
        || std::uint64_t(w) * std::uint64_t(h) > max_pixels)
        return std::nullopt;

    std::unique_ptr<stbi_uc, void (*)(void*)> pixels(
        stbi_load_from_memory(data, len, &w, &h, &comp, 4), stbi_image_free);
    if (!pixels) return std::nullopt;

    const auto sw = static_cast<std::uint32_t>(w), sh = static_cast<std::uint32_t>(h);
    const double scale = std::min(1.0, double(max_side) / std::max(sw, sh));
    const auto dw = std::max<std::uint32_t>(1, static_cast<std::uint32_t>(std::lround(sw * scale)));
    const auto dh = std::max<std::uint32_t>(1, static_cast<std::uint32_t>(std::lround(sh * scale)));

    if (dw == sw && dh == sh)
        return ViewImage{sw, sh, std::vector<std::uint8_t>(pixels.get(), pixels.get() + std::size_t{sw} * sh * 4)};
    return downscale_rgba(pixels.get(), sw, sh, dw, dh);
}

ViewerLoader::ViewerLoader(Deliver deliver, std::uint32_t max_side)
    : deliver(std::move(deliver)), max_side(max_side),
      worker([this](std::stop_token stop) { run(stop); }) {}

void ViewerLoader::request(std::string fullpath) {
    {
        std::lock_guard lock(mtx);
        pending = std::move(fullpath);
    }
    cv.notify_one();
}

void ViewerLoader::run(std::stop_token stop) {
    while (!stop.stop_requested()) {
        std::string path;
        {
            std::unique_lock lock(mtx);
            if (!cv.wait(lock, stop, [this] { return pending.has_value(); }))
                return;  // stop requested
            path = std::move(*pending);
            pending.reset();
        }

        auto image = load_view_image(fs::path{path}, max_side);
        if (stop.stop_requested()) return;
        {
            // a newer request is waiting: this picture is no longer wanted
            std::lock_guard lock(mtx);
            if (pending) continue;
        }
        deliver(Delivery{std::move(path),
                         image ? std::make_shared<const ViewImage>(std::move(*image)) : nullptr});
    }
}
