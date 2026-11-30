#include "window_fit.h"

#ifdef _WIN32

#ifndef NOMINMAX
#define NOMINMAX
#endif
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>

#include <algorithm>
#include <cstdint>

void fit_to_work_area(App& app) {
    RECT work{};
    if (!SystemParametersInfoW(SPI_GETWORKAREA, 0, &work, 0)) return;
    const int work_w = work.right - work.left;
    const int work_h = work.bottom - work.top;

    // Slint's logical px to physical: the system DPI, as of the primary monitor.
    HDC screen = GetDC(nullptr);
    const int dpi = screen ? GetDeviceCaps(screen, LOGPIXELSY) : 96;
    if (screen) ReleaseDC(nullptr, screen);
    const float scale = (dpi > 0 ? dpi : 96) / 96.0f;

    // The frame around the client area: borders and title bar.
    RECT frame{0, 0, 0, 0};
    AdjustWindowRectEx(&frame, WS_OVERLAPPEDWINDOW, FALSE, 0);
    const int frame_w = frame.right - frame.left;
    const int frame_h = frame.bottom - frame.top;

    const int avail_w = work_w - frame_w;
    const int avail_h = work_h - frame_h;
    if (avail_w <= 0 || avail_h <= 0) return;

    app.set_min_win_width (std::min(app.get_min_win_width(),  avail_w / scale));
    app.set_min_win_height(std::min(app.get_min_win_height(), avail_h / scale));

    const int w = std::min(static_cast<int>(app.get_initial_width()  * scale), avail_w);
    const int h = std::min(static_cast<int>(app.get_initial_height() * scale), avail_h);
    app.window().set_size(slint::PhysicalSize({static_cast<std::uint32_t>(w), static_cast<std::uint32_t>(h)}));

    // The position is of the frame's outer corner.
    app.window().set_position(slint::PhysicalPosition({
        static_cast<std::int32_t>(work.left + (work_w - (w + frame_w)) / 2),
        static_cast<std::int32_t>(work.top  + (work_h - (h + frame_h)) / 2)}));
}

#else

void fit_to_work_area(App&) {}

#endif
