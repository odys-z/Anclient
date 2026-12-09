project(album_gui LANGUAGES CXX)

get_filename_component(SURREALISM_UI_DIR
    "${CMAKE_CURRENT_SOURCE_DIR}/../surrealism-0.5.3"
    ABSOLUTE
)
message(STATUS "=========================================== app: CMAKE_CURRENT_SOURCE_DIR = ${CMAKE_CURRENT_SOURCE_DIR}")

# download and extract zip: https://github.com/Surrealism-All/SurrealismUI
message(STATUS "=========================================== SURREALIMS ${CMAKE_CURRENT_SOURCE_DIR}/../surrealism-0.5.3")

add_executable(${PROJECT_NAME}
    src/main.cpp
    src/helper.h
    src/knownpath.h
    src/knownpath.cpp
    src/knownpath_win32.cpp
    src/folder_lists.h
    src/slingleton.cpp
    src/slingleton.h
    src/ipcagent_manager.h
    src/gen/app_settings.hpp
    src/gen/wsport.hpp
    src/doctier.cpp
    src/wsclients.h
    src/wsclients.cpp
    src/doclientier.cpp
    src/doclientier.h
    src/file-explorer.h
    src/webview-ext.h
    src/thumbnailer.h
    src/thumbnailer.cpp
    src/window_fit.h
    src/window_fit.cpp
    src/secret.h
    src/synodomains.h
    src/keystore.h
    src/qrcode.h
    src/qrcodegen/qrcodegen.hpp
    src/qrcodegen/qrcodegen.cpp
)

# The exe icon (Explorer, the Start Menu shortcuts, the taskbar), from the Portfolio album icon.
if (WIN32)
    enable_language(RC)
    target_sources(${PROJECT_NAME} PRIVATE res/album_gui.rc)
    set_property(SOURCE res/album_gui.rc APPEND PROPERTY
        INCLUDE_DIRECTORIES "${CMAKE_CURRENT_SOURCE_DIR}/res")
endif()

# ---------------------------------------------------------------------------
# All build output (exe + dlls + assets) lands in <build>/dist, and the exe
# is expected to be launched from within that folder.
# ---------------------------------------------------------------------------
set(ALBUM_DIST_DIR "${CMAKE_BINARY_DIR}/dist")

set_target_properties(${PROJECT_NAME} PROPERTIES
    RUNTIME_OUTPUT_DIRECTORY "${ALBUM_DIST_DIR}"
    RUNTIME_OUTPUT_DIRECTORY_DEBUG   "${ALBUM_DIST_DIR}"
    RUNTIME_OUTPUT_DIRECTORY_RELEASE "${ALBUM_DIST_DIR}"
)

target_include_directories(${PROJECT_NAME} PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}/src
    ${webview_SOURCE_DIR}
)

# stb (stb_image, stb_image_write), header only, for the previews of the media view (src/thumbnailer.cpp)
target_include_directories(${PROJECT_NAME} PRIVATE ${Stb_INCLUDE_DIR})

# share slint uis for tests
add_library(album_slint_obj OBJECT)

slint_target_sources(album_slint_obj
    ui/app-window.slint
    LIBRARY_PATHS "surrealism=${SURREALISM_UI_DIR}"
)


# ---------------------------------------------------------------------------
# Embed every image/icon referenced via @image-url(...) in the .slint files
# (both app/src/ui/imgs and anything pulled in from the surrealism= library)
# directly into the compiled binary, instead of baking in absolute paths
# that only resolve on this machine. See SLINT_EMBED_RESOURCES docs:
# https://docs.slint.dev/latest/docs/cpp/cmake_reference
# ---------------------------------------------------------------------------
set_target_properties(album_slint_obj PROPERTIES
    SLINT_EMBED_RESOURCES "embed-files"
)

target_link_libraries(album_slint_obj PUBLIC Slint::Slint)

target_link_libraries(${PROJECT_NAME} PUBLIC
    OpenSSL::Crypto
    Boost::url
    EnTT::EnTT
    nlohmann_json::nlohmann_json
    ixwebsocket::ixwebsocket
    webview::core
    anson
    anclient
    Slint::Slint
    album_slint_obj
)

add_compile_definitions(ANSON_VERBOSE=4)

# keystore.h: the key sealing passwords, kept by the OS key store.
# Linux: sudo apt install libsecret-1-dev (Secret Service, GNOME Keyring / KWallet)
add_library(album_keystore INTERFACE)
if (WIN32)
    target_link_libraries(album_keystore INTERFACE advapi32)
elseif (APPLE)
    target_link_libraries(album_keystore INTERFACE "-framework Security" "-framework CoreFoundation")
else()
    find_package(PkgConfig REQUIRED)
    pkg_check_modules(LIBSECRET REQUIRED IMPORTED_TARGET libsecret-1)
    target_link_libraries(album_keystore INTERFACE PkgConfig::LIBSECRET)
endif()
target_link_libraries(${PROJECT_NAME} PUBLIC album_keystore)

# ---------------------------------------------------------------------------
# Copy every DLL CMake can trace (vcpkg dynamic deps, Slint, etc.)
# ---------------------------------------------------------------------------
if (WIN32)
    add_custom_command(TARGET ${PROJECT_NAME} POST_BUILD
        COMMAND ${CMAKE_COMMAND} -E make_directory "${ALBUM_DIST_DIR}"
        COMMAND ${CMAKE_COMMAND} -E copy_if_different
            $<TARGET_RUNTIME_DLLS:${PROJECT_NAME}>
            "${ALBUM_DIST_DIR}"
        COMMAND_EXPAND_LISTS
    )
endif()

# ---------------------------------------------------------------------------
# Catch DLLs that TARGET_RUNTIME_DLLS misses on MinGW: the compiler runtime
# and (on Windows) the WebView2 loader.
# ---------------------------------------------------------------------------
if (MINGW)
    # Take the runtime from the compiler's own bin dir only, instead of depending on PATH's order.
    get_filename_component(ALBUM_MINGW_BIN "${CMAKE_CXX_COMPILER}" DIRECTORY)

    foreach(_dll IN ITEMS libgcc_s_seh-1.dll libgcc_s_dw2-1.dll libstdc++-6.dll libwinpthread-1.dll)
        if(EXISTS "${ALBUM_MINGW_BIN}/${_dll}")
            add_custom_command(TARGET ${PROJECT_NAME} POST_BUILD
                COMMAND ${CMAKE_COMMAND} -E copy_if_different
                    "${ALBUM_MINGW_BIN}/${_dll}" "${ALBUM_DIST_DIR}"
            )
        elseif(NOT _dll STREQUAL "libgcc_s_dw2-1.dll" AND NOT _dll STREQUAL "libgcc_s_seh-1.dll")
            message(WARNING "album_gui: ${_dll} not found in ${ALBUM_MINGW_BIN} — copy it into dist/ manually if the exe fails to start")
        endif()
    endforeach()
endif()

if (WIN32)
    find_file(ALBUM_WEBVIEW2_LOADER_DLL
        NAMES WebView2Loader.dll
        PATHS "${webview_BINARY_DIR}" "${webview_SOURCE_DIR}"
        PATH_SUFFIXES "" "lib" "bin"
    )
    if (ALBUM_WEBVIEW2_LOADER_DLL)
        add_custom_command(TARGET ${PROJECT_NAME} POST_BUILD
            COMMAND ${CMAKE_COMMAND} -E copy_if_different
                "${ALBUM_WEBVIEW2_LOADER_DLL}" "${ALBUM_DIST_DIR}"
        )
    else()
        message(WARNING "album_gui: WebView2Loader.dll not found automatically — locate it under the webview fetch content dirs and add a copy_if_different for it")
    endif()

    # WebView2Loader.dll only bootstraps the WebView2 *Runtime*, which must
    # still be installed on the target machine (it ships with modern
    # Windows, but isn't something you can copy into dist/).
endif()

# ---------------------------------------------------------------------------
# App assets -> dist/
# ---------------------------------------------------------------------------
# Ensure assets copying only when building the main target (filter out test res also)
# CONFIGURE_DEPENDS: re-glob on every build, so a new ws-agent version in tests/res is picked up
file(GLOB IPC_JAR CONFIGURE_DEPENDS "${CMAKE_SOURCE_DIR}/tests/res/ws-agent-*.jar")
message(STATUS "====== IPC-JAR ========= [${IPC_JAR}]")
add_custom_target(copy_album_assets
    COMMAND ${CMAKE_COMMAND} -E copy_directory
        "${CMAKE_SOURCE_DIR}/ast"
        "${ALBUM_DIST_DIR}/ast"
    COMMAND ${CMAKE_COMMAND} -E copy_directory
        "${CMAKE_SOURCE_DIR}/app/settings"
        "${ALBUM_DIST_DIR}/settings"

    # COMMAND ${CMAKE_COMMAND} -E copy_directory
    #     "${CMAKE_SOURCE_DIR}/tests/res"
    #     "${ALBUM_DIST_DIR}/res"
    COMMAND ${CMAKE_COMMAND} -E make_directory
        "${ALBUM_DIST_DIR}/res"
    COMMAND ${CMAKE_COMMAND} -E copy
        "${IPC_JAR}"
        "${ALBUM_DIST_DIR}/res/"
    # the Linux launchers' Icon= (app/setup/create-shortcut.sh.templ)
    COMMAND ${CMAKE_COMMAND} -E copy
        "${CMAKE_CURRENT_SOURCE_DIR}/res/album.png"
        "${ALBUM_DIST_DIR}/res/"

    COMMENT "Syncing assets to dist folder..."
)

add_dependencies(${PROJECT_NAME} copy_album_assets)
