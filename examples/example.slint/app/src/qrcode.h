#pragma once

/**
 * The QR code of the synode's jserv in Settings, for Android to scan (Settings, QR scan),
 * which adds the synode to its jserv list, see AnPrefEntries.insert().
 *
 * Text: "{synode}\n{jserv}", the same as synode.py's getJservOption() (semantics.py3).
 * Encoder: Project Nayuki's QR Code generator (MIT), copied into qrcodegen/, see its README.md.
 *
 * @since 0.1.4
 */

#include <cstdint>
#include <string>
#include <vector>

#include "qrcodegen/qrcodegen.hpp"

namespace album {

/** "{synode}\n{jserv}", e.g. "pm-4-1\nhttp://192.168.101.5:8017/jserv-album" */
inline std::string jserv_qrtext(const std::string& synode, const std::string& jserv) {
    return synode + "\n" + jserv;
}

/** A square RGB image, side x side pixels, row by row. */
struct QrPixels {
    int side = 0;
    std::vector<uint8_t> rgb;
};

/**
 * Black modules on white, each module scale x scale pixels, with a white border of
 * border modules (1, as synode.py's qrcode.make(border=1)).
 * @return empty (side 0) if the text can't be encoded, e.g. too long
 */
inline QrPixels qr_pixels(const std::string& text, int scale = 4, int border = 1) {
    QrPixels px;
    try {
        qrcodegen::QrCode qr = qrcodegen::QrCode::encodeText(text.c_str(), qrcodegen::QrCode::Ecc::MEDIUM);
        int n = qr.getSize();
        px.side = (n + 2 * border) * scale;
        px.rgb.assign(static_cast<size_t>(px.side) * px.side * 3, 255);
        for (int y = 0; y < px.side; y++)
            for (int x = 0; x < px.side; x++) {
                int mx = x / scale - border, my = y / scale - border;
                if (mx >= 0 && my >= 0 && mx < n && my < n && qr.getModule(mx, my)) {
                    size_t i = (static_cast<size_t>(y) * px.side + x) * 3;
                    px.rgb[i] = px.rgb[i + 1] = px.rgb[i + 2] = 0;
                }
            }
    } catch (const std::exception&) {
        px = {};
    }
    return px;
}

} // namespace album

#ifndef ALBUM_QR_NO_SLINT
#include "app-window.h"

namespace album {

/**
 * Show the QR code of the synode's jserv in Settings (UserProfile), hidden if either is unknown
 * or the text can't be encoded.
 */
inline void bind_qr(UserProfileModel& p, const std::string& synode, const std::string& jserv) {
    QrPixels px;
    if (!synode.empty() && !jserv.empty())
        px = qr_pixels(jserv_qrtext(synode, jserv));
    p.show_qr_code = px.side > 0;
    if (px.side > 0)
        p.qr_code_image = slint::Image(slint::SharedPixelBuffer<slint::Rgb8Pixel>(
            px.side, px.side, reinterpret_cast<const slint::Rgb8Pixel*>(px.rgb.data())));
}

} // namespace album
#endif
