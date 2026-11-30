#pragma once

#include "app-window.h"

/**
 * Fits the window's initial size into the work area of the primary monitor (the screen minus the
 * taskbar), frame and title bar included, and centres it there. Call before the window is shown.
 * The minimum size is lowered too if it doesn't fit, else it would push the window past the screen.
 * Windows only for now: elsewhere the window keeps its preferred size.
 */
void fit_to_work_area(App& app);
