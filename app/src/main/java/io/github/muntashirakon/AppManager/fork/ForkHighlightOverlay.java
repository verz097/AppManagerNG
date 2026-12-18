// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.fork;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import io.github.muntashirakon.AppManager.BuildConfig;

/**
 * Test-build only. The floating FORK button marks, in place, the screens and controls that this
 * fork added or changed compared with upstream: each matching view gets a translucent orange
 * fill, a border and a label naming the fork feature, refreshed while the mode is on so that
 * opened menus are marked too. Compiled to a no-op when -PforkHighlight is not set.
 */
public final class ForkHighlightOverlay {
    // Exact labels: a view's text must equal one of these (short words like "Trash" otherwise
    // match every folder named .AppManagerNGTrash in the tree).
    private static final Map<String, String> EXACT_TEXT_FEATURES = new LinkedHashMap<String, String>() {{
        put("trash", "Корзина");
        put("корзина", "Корзина");
        put("two panes", "Две панели");
        put("две панели", "Две панели");
        put("folder tree", "Дерево папок");
        put("дерево папок", "Дерево папок");
        put("changelog", "Changelog форка");
        put("история изменений", "Changelog форка");
        put("debloater", "Деблоатер RU");
        put("деблоатер", "Деблоатер RU");
        put("файлы", "ФМ форка: дерево/точки");
        put("files", "FM fork tree");
        put("язык", "RU-локализация форка");
        put("русский", "RU-локализация форка");
        put("language", "RU translations");
        put("просмотр логов", "Просмотр логов");
    }};
    // Longer phrases can be matched as a substring (menu items, hints, labels).
    private static final Map<String, String> CONTAINS_TEXT_FEATURES = new LinkedHashMap<String, String>() {{
        put("связ", "Связи компонентов");
        put("relations", "Component relations");
        put("дерево компонент", "Дерево компонентов");
        put("component tree", "Component tree");
        put("лента изменений", "Лента изменений (форк)");
        put("change log", "Changelog форка");
        put("почему запускал", "Причины запуска");
        put("why it started", "Start reasons");
        put("selinux", "PPID / SELinux");
        put("ppid", "PPID / SELinux");
        put("form fork", "AppManagerNG Форк");
        put("верз097", "AppManagerNG Форк");
        put("verz097", "AppManagerNG Форк");
    }};
    // Exact resource entry names only: a substring such as "fm_tree" would light up every
    // row TextView/ImageView (fm_tree_name, fm_tree_icon, ...) instead of just the action bar.
    private static final Map<String, String> EXACT_ID_FEATURES = new LinkedHashMap<String, String>() {{
        put("fm_tree_actions_wrap", "Панель действий дерева");
        put("main_layout_second", "Вторая панель FM");
        put("path_container", "Хлебные крошки (подсветка)");
        put("uri_edit", "SAF-пикер папки");
    }};

    private ForkHighlightOverlay() {
    }

    public static void install(@NonNull Activity activity) {
        if (!BuildConfig.FORK_HIGHLIGHT) return;
        ForkLogDumper.clearIfRequested(activity);
        ForkSelfTest.runOnceAfterUpdate(activity.getApplicationContext());
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null || content.findViewWithTag("fork_highlight_root") != null) return;
        OverlayRoot root = new OverlayRoot(activity);
        sOverlays.put(activity, root);
        root.setTag("fork_highlight_root");
        root.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(root);
    }

    private static boolean sEnabled;
    private static final Map<Activity, OverlayRoot> sOverlays = new WeakHashMap<>();

    /** Move the floating button above an open info card instead of covering its controls. */
    public static void setInfoPopupOpen(@NonNull Activity activity, boolean open, int popupTop) {
        OverlayRoot root = sOverlays.get(activity);
        if (root != null) root.setInfoPopupTop(open ? popupTop : -1);
    }

    /** Called from menu preparation: badges fork entries directly in the popup menu itself. */
    public static void markMenu(@NonNull Menu menu) {
        // Test builds only; badge fork menu entries unconditionally so the marks are visible
        // even when a MenuProvider prepares the menu without going through the activity.
        if (!BuildConfig.FORK_HIGHLIGHT) return;
        for (int i = 0; i < menu.size(); i++) {
            MenuItem item = menu.getItem(i);
            CharSequence title = item.getTitle();
            String text = title == null ? "" : title.toString();
            if (text.startsWith("\u2605 ")) continue; // already marked
            if (featureIn(text) == null) continue;
            SpannableString marked = new SpannableString("\u2605 " + text);
            marked.setSpan(new BackgroundColorSpan(Color.parseColor("#FF8C00")), 0,
                    marked.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            marked.setSpan(new ForegroundColorSpan(Color.BLACK), 0,
                    marked.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            item.setTitle(marked);
        }
    }

    @Nullable
    private static String featureIn(String value) {
        String lower = value.toLowerCase().trim();
        String exact = EXACT_TEXT_FEATURES.get(lower);
        if (exact != null) return exact;
        for (Map.Entry<String, String> entry : CONTAINS_TEXT_FEATURES.entrySet()) {
            if (lower.contains(entry.getKey())) return entry.getValue();
        }
        return null;
    }

    /** Window types used by PopupWindow/PopupMenu; the activity decor uses TYPE_BASE_APPLICATION. */
    @NonNull
    private static List<ViewGroup> popupRoots(@NonNull Activity activity) {
        List<ViewGroup> popups = new ArrayList<>();
        try {
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
            Object instance = wmg.getMethod("getInstance").invoke(null);
            Field viewsField = wmg.getDeclaredField("mViews");
            Field paramsField = wmg.getDeclaredField("mParams");
            viewsField.setAccessible(true);
            paramsField.setAccessible(true);
            Object viewsValue = viewsField.get(instance);
            Object paramsValue = paramsField.get(instance);
            if (viewsValue instanceof List<?> && paramsValue instanceof List<?>) {
                List<?> views = (List<?>) viewsValue;
                List<?> params = (List<?>) paramsValue;
                for (int i = 0; i < views.size() && i < params.size(); i++) {
                    Object view = views.get(i);
                    Object param = params.get(i);
                    if (!(view instanceof ViewGroup) || param == null) continue;
                    ViewGroup root = (ViewGroup) view;
                    // Only popups of THIS activity: a stale menu window from another screen
                    // would steal the button and make it vanish from FM.
                    Object decorToken = activity.getWindow().getDecorView().getWindowToken();
                    if (decorToken != null && root.getWindowToken() != decorToken) continue;
                    if (root.findViewWithTag("fork_highlight_root") != null) continue;
                    Field typeField = param.getClass().getField("type");
                    int type = typeField.getInt(param);
                    // TYPE_APPLICATION_PANEL / SUB_PANEL / APPLICATION_ATTACHED_DIALOG
                    if (type == 1000 || type == 1001 || type == 1010 || type == 1002) {
                        popups.add(root);
                    }
                }
            }
        } catch (Throwable ignored) {
            // No popup detection available; the button stays in the activity window.
        }
        return popups;
    }

    private static final class Mark {
        final RectF rect;
        final String label;

        Mark(RectF rect, String label) {
            this.rect = rect;
            this.label = label;
        }
    }

    private static final class OverlayRoot extends FrameLayout implements Runnable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelBackground = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelText = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final List<Mark> marks = new ArrayList<>();
        private final MarksView marksView;
        private final MaterialButton button;
        private final Activity activity;
        private final float density;
        private boolean enabled;
        private boolean collapsed;
        private float dragStartX;
        private float dragStartY;
        private int dragStartLeft;
        private int dragStartTop;
        private boolean dragging;

        OverlayRoot(@NonNull Activity activity) {
            super(activity);
            this.activity = activity;
            density = getResources().getDisplayMetrics().density;
            fill.setColor(Color.parseColor("#33FF8C00"));
            fill.setStyle(Paint.Style.FILL);
            outline.setColor(Color.parseColor("#FF8C00"));
            outline.setStyle(Paint.Style.STROKE);
            outline.setStrokeWidth(2 * density);
            labelBackground.setColor(Color.parseColor("#E6FF8C00"));
            labelText.setColor(Color.BLACK);
            labelText.setTextSize(11 * density);
            labelText.setTextAlign(Paint.Align.LEFT);

            marksView = new MarksView(activity);
            marksView.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            marksView.setVisibility(View.GONE);
            addView(marksView);

            button = new MaterialButton(activity);
            button.setText("★ FORK");
            button.setTextColor(Color.BLACK);
            button.setBackgroundColor(Color.parseColor("#FFB300"));
            button.setAllCaps(false);
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.START);
            int margin = (int) (12 * density);
            blp.setMargins(margin, margin, 0, (int) (76 * density));
            button.setLayoutParams(blp);
            button.setOnClickListener(v -> {
                if (collapsed) expandButton();
                toggle();
            });
            button.setOnLongClickListener(v -> {
                java.io.File dump = ForkLogDumper.dumpLogcat(activity);
                android.widget.Toast.makeText(activity,
                        activity.getString(dump == null
                                ? io.github.muntashirakon.AppManager.R.string.fork_log_failed
                                : io.github.muntashirakon.AppManager.R.string.fork_log_dumped),
                        android.widget.Toast.LENGTH_SHORT).show();
                return true;
            });
            button.setOnTouchListener(this::onButtonTouch);
            addView(button);
            postDelayed(this, 300);
        }

        private boolean onButtonTouch(View v, android.view.MotionEvent event) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) button.getLayoutParams();
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    dragStartX = event.getRawX();
                    dragStartY = event.getRawY();
                    dragging = false;
                    ViewGroup parent = (ViewGroup) button.getParent();
                    if (parent != null && (lp.gravity & Gravity.VERTICAL_GRAVITY_MASK) != Gravity.TOP) {
                        int[] buttonLoc = new int[2];
                        int[] parentLoc = new int[2];
                        button.getLocationOnScreen(buttonLoc);
                        parent.getLocationOnScreen(parentLoc);
                        lp.gravity = Gravity.TOP | Gravity.START;
                        dragStartLeft = buttonLoc[0] - parentLoc[0];
                        dragStartTop = buttonLoc[1] - parentLoc[1];
                        lp.leftMargin = dragStartLeft;
                        lp.topMargin = dragStartTop;
                        button.setLayoutParams(lp);
                    } else {
                        dragStartLeft = lp.leftMargin;
                        dragStartTop = lp.topMargin;
                    }
                    return false; // let the click listener handle a simple tap
                case android.view.MotionEvent.ACTION_MOVE:
                    if (Math.abs(event.getRawX() - dragStartX) < 6 * density
                            && Math.abs(event.getRawY() - dragStartY) < 6 * density) {
                        return false;
                    }
                    dragging = true;
                    parent = (ViewGroup) button.getParent();
                    if (parent == null) return true;
                    lp.leftMargin = dragStartLeft + Math.round(event.getRawX() - dragStartX);
                    lp.topMargin = dragStartTop + Math.round(event.getRawY() - dragStartY);
                    lp.leftMargin = Math.max(0, Math.min(lp.leftMargin,
                            parent.getWidth() - button.getWidth()));
                    lp.topMargin = Math.max(0, Math.min(lp.topMargin,
                            parent.getHeight() - button.getHeight()));
                    button.setLayoutParams(lp);
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    if (!dragging) return false;
                    dragging = false;
                    snapToEdge();
                    return true; // consumed: no click after a drag
                default:
                    return false;
            }
        }

        /** Snap the dragged button to the nearest edge with an overshoot and shrink animation. */
        private void snapToEdge() {
            ViewGroup parent = (ViewGroup) button.getParent();
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) button.getLayoutParams();
            if (parent == null) return;
            boolean toLeft = lp.leftMargin + button.getWidth() / 2f < parent.getWidth() / 2f;
            int margin = (int) (12 * density);
            int target = toLeft ? margin : parent.getWidth() - button.getWidth() - margin;
            lp.topMargin = Math.max(0, Math.min(lp.topMargin,
                    parent.getHeight() - button.getHeight()));
            ValueAnimator animator = ValueAnimator.ofFloat(lp.leftMargin, target);
            animator.setDuration(360);
            animator.setInterpolator(new OvershootInterpolator(1.1f));
            animator.addUpdateListener(animation -> {
                lp.leftMargin = Math.round((Float) animation.getAnimatedValue());
                button.setLayoutParams(lp);
            });
            animator.start();
            button.animate().scaleX(0.62f).scaleY(0.62f)
                    .setDuration(260).setInterpolator(new OvershootInterpolator(1.1f)).start();
            button.setText("★");
            collapsed = true;
        }

        private void expandButton() {
            collapsed = false;
            button.setText("★ FORK");
            button.animate().scaleX(1f).scaleY(1f).setDuration(220)
                    .setInterpolator(new OvershootInterpolator(1.1f)).start();
        }

        private void toggle() {
            enabled = !enabled;
            sEnabled = enabled;
            marksView.setVisibility(enabled ? View.VISIBLE : View.GONE);
            if (!enabled) marksView.invalidate();
            activity.invalidateOptionsMenu();
        }

        /** Public-API way to find the current PopupWindow: a shown menu takes focus. */
        @Nullable
        private ViewGroup currentPopupRoot() {
            View focused = activity.getCurrentFocus();
            if (focused == null) return null;
            View root = focused.getRootView();
            if (!(root instanceof ViewGroup) || root == activity.getWindow().getDecorView()) return null;
            return (ViewGroup) root;
        }

        @Override
        public void run() {
            bringButtonBack();
            keepButtonOnTopmostWindow();
            if (mInfoPopupTop > 0) placeButtonAboveCard();
            if (enabled) {
                marks.clear();
                int[] rootLoc = new int[2];
                getLocationOnScreen(rootLoc);
                List<ViewGroup> roots = new ArrayList<>();
                ViewGroup popupRoot = currentPopupRoot();
                if (popupRoot == null) {
                    List<ViewGroup> reflected = popupRoots(activity);
                    if (!reflected.isEmpty()) popupRoot = reflected.get(reflected.size() - 1);
                }
                if (popupRoot != null) roots.add(popupRoot);
                ViewGroup activityRoot = (ViewGroup) getParent();
                if (activityRoot != null && !roots.contains(activityRoot)) roots.add(activityRoot);
                for (ViewGroup root : roots) {
                    scan(root, rootLoc, 0);
                }
                marksView.invalidate();
            }
            postDelayed(this, 300);
        }

        private int mSavedLeft;
        private int mSavedTop;
        private boolean mHasSaved;
        private int mInfoPopupTop = -1;

        private void setInfoPopupTop(int top) {
            mInfoPopupTop = top;
            if (top > 0) placeButtonAboveCard(); else restoreButton();
        }

        private void placeButtonAboveCard() {
            if (!mHasSaved) {
                FrameLayout.LayoutParams saved = (FrameLayout.LayoutParams) button.getLayoutParams();
                mSavedLeft = saved.leftMargin;
                mSavedTop = saved.topMargin;
                mHasSaved = true;
            }
            button.setVisibility(View.VISIBLE);
            int margin = (int) (12 * density);
            // Never hide the button behind the toolbar: keep it below the app bar.
            int y = Math.max(Math.round(72 * density),
                    mInfoPopupTop - button.getHeight() - margin);
            placeButton(margin, y);
        }

        private void restoreButton() {
            button.setVisibility(View.VISIBLE);
            if (mHasSaved) placeButton(mSavedLeft, mSavedTop);
            mHasSaved = false;
        }

        private void placeButton(int left, int top) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) button.getLayoutParams();
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.leftMargin = left;
            lp.topMargin = top;
            button.setLayoutParams(lp);
        }

        private void bringButtonBack() {
            if (button.getParent() == null) addView(button);
        }

        /** Move the FORK button into an open menu's window so tapping it does not close the menu. */
        private void keepButtonOnTopmostWindow() {
            ViewGroup popup = currentPopupRoot();
            if (popup == null) {
                List<ViewGroup> reflected = popupRoots(activity);
                if (!reflected.isEmpty()) popup = reflected.get(reflected.size() - 1);
            }
            ViewGroup target = popup != null ? popup : this;
            if (button.getParent() == target) return;
            // If the previous parent was a window that has since gone away, the parent
            // reference is still non-null: always reattach explicitly.
            if (popup == null && button.getParent() != null) {
                ((ViewGroup) button.getParent()).removeView(button);
            }
            if (button.getParent() instanceof ViewGroup) {
                ((ViewGroup) button.getParent()).removeView(button);
            }
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.START);
            int margin = (int) (12 * density);
            lp.setMargins(margin, popup != null ? margin : getHeight() - (int) (150 * density),
                    0, 0);
            button.setLayoutParams(lp);
            target.addView(button);
        }

        private void scan(ViewGroup group, int[] rootLoc, int depth) {
            if (depth > 40) return;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child == this || child == marksView || child == button
                        || child.getVisibility() != View.VISIBLE) continue;
                String feature = forkFeatureOf(child);
                if (feature != null) {
                    int[] loc = new int[2];
                    child.getLocationOnScreen(loc);
                    float left = loc[0] - rootLoc[0];
                    float top = loc[1] - rootLoc[1];
                    marks.add(new Mark(new RectF(left - 2 * density, top - 2 * density,
                            left + child.getWidth() + 2 * density,
                            top + child.getHeight() + 2 * density), feature));
                }
                if (child instanceof ViewGroup) scan((ViewGroup) child, rootLoc, depth + 1);
            }
        }

        @Nullable
        private static String forkFeatureOf(View view) {
            if ("fork_node_info".equals(view.getTag())) return "Точка = свойства";
            int id = view.getId();
            if (id != View.NO_ID) {
                String name;
                try {
                    // Some framework/generated views carry ids that are not app resources
                    // (e.g. 0x1); asking for their entry name throws Resources.NotFoundException.
                    name = view.getResources().getResourceEntryName(id).toLowerCase();
                } catch (Exception ignored) {
                    name = "";
                }
                String feature = EXACT_ID_FEATURES.get(name);
                if (feature != null) return feature;
            }
            CharSequence description = view.getContentDescription();
            if (description != null) {
                String feature = featureIn(description.toString());
                if (feature != null) return feature;
            }
            if (view instanceof android.widget.TextView) {
                CharSequence text = ((android.widget.TextView) view).getText();
                if (text != null) return featureIn(text.toString());
            }
            return null;
        }

        @Override
        protected void onDetachedFromWindow() {
            removeCallbacks(this);
            sOverlays.remove(activity);
            super.onDetachedFromWindow();
        }

        private final class MarksView extends View {
            MarksView(@NonNull Activity activity) {
                super(activity);
                setClickable(false);
            }

            @Override
            protected void onDraw(@NonNull Canvas canvas) {
                for (Mark mark : marks) {
                    canvas.drawRoundRect(mark.rect, 4 * density, 4 * density, fill);
                    canvas.drawRoundRect(mark.rect, 4 * density, 4 * density, outline);
                    float width = labelText.measureText(mark.label) + 10 * density;
                    float height = 16 * density;
                    float x = mark.rect.left;
                    float y = mark.rect.top - height;
                    if (y < 0) y = mark.rect.bottom;
                    canvas.drawRoundRect(new RectF(x, y, x + width, y + height),
                            3 * density, 3 * density, labelBackground);
                    canvas.drawText(mark.label, x + 5 * density, y + 12 * density, labelText);
                }
            }
        }
    }
}
