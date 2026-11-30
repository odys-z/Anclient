#pragma once

#include <mutex>
#include <thread>
#include "helper.h"

#if defined(_WIN32)
#define byte win_byte_override   // prevent clash between std::byte and rpcndr.h's byte typedef
#endif

#include "webview.h"

#if defined(_WIN32)
#undef byte
#endif

#include "gen/app_settings.hpp"

#if defined(_WIN32)
// #define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <private/slint_platform_internal.h>
#include <io/odysz/jprotocol.h>
#include <gen/app_settings.hpp>
#elif defined(__APPLE__)
// Objective-C runtime headers to talk to Cocoa objects directly from pure C++
#include <objc/message.h>
#include <objc/runtime.h>
#elif defined(__linux__) || defined(__unix__)
#include <gtk/gtk.h>
#endif

inline void set_webview_visible(webview::webview* wv, bool visible) {
    if (!wv) return;
    
    void* window_handle = wv->window().value();
    if (!window_handle) return;

#if defined(_WIN32)
    // Windows: ShowWindow API controls visibility instantly
    ShowWindow(static_cast<HWND>(window_handle), visible ? SW_SHOW : SW_HIDE);

#elif defined(__APPLE__)
    // macOS: wv->window() returns an NSWindow* pointer.
    // We send the selector setIsVisible: to the NSWindow instance via the Obj-C runtime.
    id nswindow = (id)window_handle;
    SEL set_visible_sel = sel_registerName("setIsVisible:");
    
    // objc_msgSend(receiver, selector, argument)
    ((void (*)(id, SEL, BOOL))objc_msgSend)(nswindow, set_visible_sel, visible ? YES : NO);

#elif defined(__linux__) || defined(__unix__)
    // Linux/POSIX (GTK): wv->window() returns a GtkWindow* pointer.
    GtkWidget* gtk_window = GTK_WIDGET(window_handle);
    if (visible) {
        gtk_widget_show_all(gtk_window);
    } else {
        gtk_widget_hide(gtk_window);
    }
#endif
}

/**
 * Ensures the webview is initialized, sized correctly, and visible.
 * 
 * @param app The Slint application window component pointer
 * @param wv  Reference to the persistent webview unique_ptr
 * @param url The target address to load on initial creation
std::unique_ptr<webview::webview>& show_and_align_webview(App* app,
        std::unique_ptr<webview::webview>& wv, const std::string& url) {
    if (!app) return wv;

    // 1. Fetch layout constraints dynamically from the Slint component
    int x = static_cast<int>(app->get_web_x());
    int y = static_cast<int>(app->get_web_y());
    int w = static_cast<int>(app->get_web_width());
    int h = static_cast<int>(app->get_web_height());

    if (!wv) {
        auto slint_win_handle = app->window().window_handle();
        HWND hwnd = *reinterpret_cast<HWND*>(&slint_win_handle);
        void* native_win_handle = static_cast<void*>(hwnd);
        
        // Inject structural initialization bindings safely
        wv->init("window.addEventListener('DOMContentLoaded', () => { if(typeof foo === 'function') foo(); });");
        wv->navigate(url);
    } 
    wv->set_size(w, h, WEBVIEW_HINT_NONE);
    set_webview_visible(wv.get(), true);

    return wv;
}
 */

inline void set_webview_status(const slint::ComponentWeakHandle<App>& weak_ui, const char* status) {
    slint::invoke_from_event_loop([weak_ui, status]() {
        if (auto ui = weak_ui.lock()) {
            auto data = (*ui)->global<AppState>().get_model();
            data.webview_status = status;
            (*ui)->global<AppState>().set_model(data);
        }
    });
}

/**
 * Owns the album webview window and its thread.
 *
 * The webview runs its own event loop (GTK on Linux, Win32/WebView2 on Windows), so it must not run
 * on the Slint event loop thread: on Linux, w.run() inside a Slint callback blocks Slint's winit loop
 * until the webview closes, and the main window stops responding. Everything about the webview,
 * from construction to destruction, happens on the worker thread; other threads reach it only through
 * webview::dispatch().
 *
 * At most one window: open() raises the existing window instead of opening a second one.
 */
class WebviewHost {
public:
    WebviewHost() = default;
    WebviewHost(const WebviewHost&) = delete;
    WebviewHost& operator=(const WebviewHost&) = delete;

    ~WebviewHost() { close(); }

    /**
     * Opens the album window, or raises it if it is already open (or still opening).
     * Returns at once. Call on the Slint event loop thread.
     */
    void open(slint::ComponentWeakHandle<App> weak_ui, anson::DesktopSettings settings) {
        std::lock_guard lk(m);
        if (state != State::closed) {
            // if (wv) wv->dispatch([w = wv] { raise(w); });
            return;
        }
        if (worker.joinable()) worker.join();   // the previous window's thread, already finished
        close_requested = false;
        state = State::opening;
        worker = std::jthread([this, weak_ui, s = std::move(settings)] { run(weak_ui, s); });
    }

    /** Closes the window, if any, and waits for its thread. Never call it on the webview thread. */
    void close() {
        {
            std::lock_guard lk(m);
            close_requested = true;
            if (wv) wv->dispatch([w = wv] { w->terminate(); });
        }
        if (worker.joinable()) worker.join();
    }

    bool is_open() {
        std::lock_guard lk(m);
        return state != State::closed;
    }

private:
    enum class State { closed, opening, open };

    std::mutex m;
    State state = State::closed;
    /** Valid only while state == open; guarded by m. */
    webview::webview* wv = nullptr;
    bool close_requested = false;
    std::jthread worker;

    /** Brings the window to the front. Runs on the webview thread. */
    static void raise(webview::webview* w) {
        auto h = w->window();
        if (!h.ok() || !h.value()) return;
        void* handle = h.value();
#if defined(_WIN32)
        HWND hwnd = static_cast<HWND>(handle);
        if (IsIconic(hwnd)) ShowWindow(hwnd, SW_RESTORE);
        SetForegroundWindow(hwnd);
#elif defined(__APPLE__)
        ((void (*)(id, SEL, id))objc_msgSend)((id)handle, sel_registerName("makeKeyAndOrderFront:"), nullptr);
#elif defined(__linux__) || defined(__unix__)
        gtk_window_present(GTK_WINDOW(handle));
#endif
    }

    void run(slint::ComponentWeakHandle<App> weak_ui, const anson::DesktopSettings& settings) {
        try {
            // SetEnvironmentVariableW(L"WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS",
            //                         L"--proxy-bypass-list=<local>;10.*;192.168.*;172.16.*;127.*;localhost");
#if defined(_WIN32)
            // WebView2 (Windows only): bypass system proxy for the local synode web.
            SetEnvironmentVariableW(L"WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS", L"--no-proxy-server");
#endif

            string url = resolve_album_weburl(settings.album_web, settings.synode_jserv);
            webview::webview w(true, nullptr);
            // Declared after w, so destroyed before it, even when unwinding: close() must never
            // dispatch to a destroyed webview.
            struct Unpublish {
                WebviewHost* host;
                ~Unpublish() { std::lock_guard lk(host->m); host->wv = nullptr; }
            } unpublish{this};

            w.set_title(url);
            w.set_size(800, 600, WEBVIEW_HINT_NONE);

            string script = std::format(R"(
        window.addEventListener('load', () => {{
        loadAlbum('{}', '{}', {{legacyPDF: true, platform: 'android', serv: '{}'}});
        }});
    )", settings.admin, settings.domain_token, settings.synode_id);

            w.bind("__report", [](const std::string& req) -> std::string {
                anlog("document created: " + req);
                return "";
            });
            anlog(script);
            w.init("window.__report(location.href);\n" + script);

            anlog(url);
            w.navigate(url);

            {
                std::lock_guard lk(m);
                wv = &w;
                state = State::open;
                if (close_requested)            // close() came while the window was being created
                    w.dispatch([&w] { w.terminate(); });
            }
            set_webview_status(weak_ui, "webview window is active.");

            w.run();
        }
        catch (const std::exception& e) {
            anerror(std::string("webview: ") + e.what());
        }
        catch (...) {
            anerror("webview: unknown exception");
        }

        {
            std::lock_guard lk(m);
            state = State::closed;
        }
        set_webview_status(weak_ui, "Webview closed. Click button to reopen.");
    }
};
