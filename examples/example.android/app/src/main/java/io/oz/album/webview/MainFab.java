package io.oz.album.webview;

import static android.content.Context.MODE_PRIVATE;

import android.annotation.SuppressLint;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import androidx.activity.OnBackPressedCallback;

import com.google.android.material.floatingactionbutton.FloatingActionButton;

import io.oz.R;
import io.oz.album.WelcomeAct;

public class MainFab {
    WelcomeAct actt;
    /* ---------------- the speed-dial FAB, since 0.7.6 ---------------- */

    /**
     * Rows of the FAB menu, from top to bottom.
     */
    static final int[] fabRows = new int[]{
            R.id.row_btn_select_synode, R.id.row_btn_pick_file,
            R.id.row_btn_pick_audio, R.id.row_btn_pick_video, R.id.row_btn_pick_image};

    /**
     * Mini FAB and its label, pairs of (button, label).
     */
    static final int[][] fabItems = new int[][]{
            {R.id.btn_select_synode, R.id.lbl_btn_select_synode},
            {R.id.btn_pick_file, R.id.lbl_btn_pick_file},
            {R.id.btn_pick_audio, R.id.lbl_btn_pick_audio},
            {R.id.btn_pick_video, R.id.lbl_btn_pick_video},
            {R.id.btn_pick_image, R.id.lbl_btn_pick_image}};

    static final float[][] fabFades = new float[][]{{15_000, 0.4f}, {20_000, 0.20f}, {25_000, 0.1f}, {30_000, 0.05f}};

    boolean fabExpanded;
    OnBackPressedCallback fabBack;

    /**
     * Activity-private (not in PrefsWrapper): which side the FAB is docked to, and its height in fraction.
     */
    static final String fab_left = "fab.left", fab_y = "fab.y";

    public MainFab(WelcomeAct welcomeAct) {
        actt = welcomeAct;
    }

    @SuppressLint("ClickableViewAccessibility")
    public void setupFab(WelcomeAct actt) {
        FloatingActionButton fab = actt.findViewById(R.id.fab_main);
        fab.setOnClickListener(v -> {
            if (fabExpanded) collapse(true);
            else fabExpand();
        });
        fab.setOnTouchListener(new FabDragger());

        // restore the dragged position, also after rotating (configChanges: no recreating)
        View parent = actt.findViewById(R.id.bar_home_actions);
        parent.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) {
                collapse(false);
                restoreFabPos();
            }
        });
        actt.findViewById(R.id.fab_scrim).setOnClickListener(v -> collapse(true));

        for (int[] item : fabItems) {
            View btn = actt.findViewById(item[0]);
            btn.setOnClickListener(actt);
            actt.findViewById(item[1]).setOnClickListener(v -> btn.performClick());
        }

        fabBack = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                collapse(true);
            }
        };
        actt.getOnBackPressedDispatcher().addCallback(actt, fabBack);
        fading();
    }

    void fabExpand() {
        fabExpanded = true;
        fabBack.setEnabled(true);
        fading(); // stays opaque while the menu is open

        View scrim = actt.findViewById(R.id.fab_scrim);
        scrim.animate().cancel();
        scrim.setVisibility(View.VISIBLE);
        scrim.animate().alpha(1f).setDuration(180).start();

        View menu = actt.findViewById(R.id.fab_menu);
        boolean below = placeFabMenu();
        menu.setVisibility(View.VISIBLE);
        float rise = actt.getResources().getDisplayMetrics().density * 16;
        // the nearest row (bottom) comes first
        for (int i = fabRows.length - 1, k = 0; i >= 0; i--, k++) {
            View row = actt.findViewById(fabRows[i]);
            row.animate().cancel();
            row.setAlpha(0f);
            row.setTranslationY(below ? -rise : rise);
            row.animate().alpha(1f).translationY(0f)
                    .setStartDelay(k * 30L).setDuration(160)
                    .setInterpolator(new DecelerateInterpolator()).start();
        }

        actt.findViewById(R.id.fab_main).animate().rotation(45f).setDuration(200)
                .setInterpolator(new OvershootInterpolator()).start();
    }

    /**
     * Idle fading of the main FAB: {delay ms, alpha}. Touching it (even when invisible) restores it.
     */
    public final Handler fader = new Handler(Looper.getMainLooper());

    /**
     * Make the main FAB opaque, and restart the idle fading, unless the menu is open.
     */
    public void fading() {
        View fab = actt.findViewById(R.id.fab_main);
        if (fab == null) return;
        fader.removeCallbacksAndMessages(null);
        fabFadeTo(fab, 1f);
        if (fabExpanded) return;
        for (float[] f : fabFades)
            fader.postDelayed(() -> fabFadeTo(fab, f[1]), (long) f[0]);
    }

    static void fabFadeTo(View fab, float alpha) {
        if (fab.getAlpha() == alpha) return;
        // the animator's settings are shared with rotating and docking, so set them all
        fab.animate().alpha(alpha).setStartDelay(0).setDuration(alpha == 1f ? 150 : 600)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    /**
     * Place the menu beside the main FAB, wherever it's dragged to: mini FABs aligned with the main
     * FAB's center, labels toward the screen's center (flipped with RTL when the FAB is on the left),
     * above the FAB, or below it if there is no room above.
     *
     * @return true if placed below the FAB
     */
    boolean placeFabMenu() {
        View parent = actt.findViewById(R.id.bar_home_actions);
        View fab = actt.findViewById(R.id.fab_main);
        View menu = actt.findViewById(R.id.fab_menu);

        boolean left = fab.getX() + fab.getWidth() / 2f < parent.getWidth() / 2f;
        menu.setLayoutDirection(left ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        menu.measure(View.MeasureSpec.makeMeasureSpec(parent.getWidth(), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(parent.getHeight(), View.MeasureSpec.AT_MOST));
        int mw = menu.getMeasuredWidth(), mh = menu.getMeasuredHeight();

        View mini = actt.findViewById(R.id.btn_pick_image);
        int miniW = mini.getMeasuredWidth() > 0 ? mini.getMeasuredWidth() : fab.getWidth();
        float inset = (fab.getWidth() - miniW) / 2f;
        float x = left ? fab.getX() + inset : fab.getX() + fab.getWidth() - inset - mw;
        menu.setX(Math.max(0, Math.min(x, parent.getWidth() - mw)));

        float gap = actt.getResources().getDisplayMetrics().density * 12;
        float y = fab.getY() - gap - mh;
        boolean below = y < 0;
        if (below)
            y = Math.min(fab.getY() + fab.getHeight() + gap, parent.getHeight() - mh);
        menu.setY(Math.max(0, y));
        return below;
    }

    void restoreFabPos() {
        View parent = actt.findViewById(R.id.bar_home_actions);
        View fab = actt.findViewById(R.id.fab_main);
        if (parent.getWidth() == 0 || fab.getWidth() == 0) return;

        SharedPreferences p = actt.getPreferences(MODE_PRIVATE);
        if (!p.contains(fab_y)) return; // never dragged, stay at bottom|end
        fab.post(() -> {
            float[] b = fabBounds(parent, fab);
            fab.setX(p.getBoolean(fab_left, false) ? b[0] : b[1]);
            fab.setY(b[2] + p.getFloat(fab_y, 1f) * (b[3] - b[2]));
        });
    }

    /**
     * @return [minX, maxX, minY, maxY] of the main FAB, keeping the margin
     */
    float[] fabBounds(View parent, View fab) {
        float m = actt.getResources().getDimension(R.dimen.fab_margin);
        return new float[]{m, parent.getWidth() - fab.getWidth() - m,
                m, parent.getHeight() - fab.getHeight() - m};
    }

    /**
     * Drags the main FAB, docking it to the nearer side on release, and saves the position.
     * A touch without moving is a click.
     */
    class FabDragger implements View.OnTouchListener {
        float dx, dy, downX, downY;
        boolean dragging;
        final int slop = ViewConfiguration.get(actt).getScaledTouchSlop();

        @Override
        public boolean onTouch(View fab, MotionEvent e) {
            View parent = (View) fab.getParent();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    fading();
                    dx = fab.getX() - downX;
                    dy = fab.getY() - downY;
                    dragging = false;
                    fab.setPressed(true);
                    return true;

                case MotionEvent.ACTION_MOVE:
                    if (!dragging && Math.hypot(e.getRawX() - downX, e.getRawY() - downY) > slop) {
                        dragging = true;
                        fab.setPressed(false);
                        collapse(false);
                    }
                    if (dragging) {
                        float[] b = fabBounds(parent, fab);
                        fab.setX(Math.max(b[0], Math.min(e.getRawX() + dx, b[1])));
                        fab.setY(Math.max(b[2], Math.min(e.getRawY() + dy, b[3])));
                    }
                    return true;

                case MotionEvent.ACTION_UP:
                    fab.setPressed(false);
                    if (!dragging) {
                        fab.performClick();
                        return true;
                    }
                    float[] b = fabBounds(parent, fab);
                    boolean left = fab.getX() + fab.getWidth() / 2f < parent.getWidth() / 2f;
                    fab.animate().x(left ? b[0] : b[1]).setDuration(200)
                            .setInterpolator(new DecelerateInterpolator()).start();
                    actt.getPreferences(MODE_PRIVATE).edit()
                            .putBoolean(fab_left, left)
                            .putFloat(fab_y, b[3] > b[2] ? (fab.getY() - b[2]) / (b[3] - b[2]) : 1f)
                            .apply();
                    return true;

                case MotionEvent.ACTION_CANCEL:
                    fab.setPressed(false);
                    return true;
            }
            return false;
        }
    }

    /**
     * @param animate false for hiding immediately, e.g. when going fullscreen
     */
    public void collapse(boolean animate) {
        if (!fabExpanded) return;
        fabExpanded = false;
        if (fabBack != null) fabBack.setEnabled(false);
        fading();

        View scrim = actt.findViewById(R.id.fab_scrim);
        View menu = actt.findViewById(R.id.fab_menu);
        View fab = actt.findViewById(R.id.fab_main);

        if (!animate) {
            scrim.animate().cancel();
            scrim.setAlpha(0f);
            scrim.setVisibility(View.GONE);
            menu.setVisibility(View.GONE);
            fab.animate().cancel();
            fab.setRotation(0f);
            return;
        }

        scrim.animate().alpha(0f).setDuration(150)
                .withEndAction(() -> {
                    if (!fabExpanded) scrim.setVisibility(View.GONE);
                }).start();
        for (int id : fabRows)
            actt.findViewById(id).animate().alpha(0f).setStartDelay(0).setDuration(120).start();
        menu.postDelayed(() -> {
            if (!fabExpanded) menu.setVisibility(View.GONE);
        }, 130);
        fab.animate().rotation(0f).setDuration(180).setInterpolator(new DecelerateInterpolator()).start();
    }
}
