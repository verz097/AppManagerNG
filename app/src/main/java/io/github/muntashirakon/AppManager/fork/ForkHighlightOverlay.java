// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.fork;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;

import io.github.muntashirakon.AppManager.BuildConfig;

/**
 * Test-build only: a floating FORK button that outlines the UI elements and menu entries added
 * or changed by this fork compared with upstream AppManagerNG. Built with -PforkHighlight=true;
 * release builds compile the whole thing away via {@link BuildConfig#FORK_HIGHLIGHT}.
 */
public final class ForkHighlightOverlay {
    private static final String[] KEYWORDS = {
            "relations", "связ", "component tree", "дерево компонент",
            "folder tree", "дерево папок", "two panes", "две панели",
            "trash", "корзин", "debloat", "деблоат", "changelog",
            "история изменений", "fork", "форк", "verz097", "silence", "generate rule"
    };
    private static final String[] ID_MARKERS = {
            "fm_tree", "main_layout_second", "trash", "relation", "component_relation",
            "debloat", "dual_pane", "changelog"
    };

    private ForkHighlightOverlay() {
    }

    public static void install(@NonNull Activity activity) {
        if (!BuildConfig.FORK_HIGHLIGHT) return;
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null || content.findViewWithTag("fork_highlight_root") != null) return;
        OverlayRoot root = new OverlayRoot(activity);
        root.setTag("fork_highlight_root");
        root.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(root);
    }

    private static final class OverlayRoot extends FrameLayout implements Runnable {
        private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgeText = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final List<RectF> marks = new ArrayList<>();
        private final TextView legend;
        private final MarksView marksView;
        private boolean enabled;
        private final float pad;

        OverlayRoot(@NonNull Activity activity) {
            super(activity);
            float density = getResources().getDisplayMetrics().density;
            pad = 2 * density;
            outline.setColor(Color.parseColor("#FF8C00"));
            outline.setStyle(Paint.Style.STROKE);
            outline.setStrokeWidth(2 * density);
            badge.setColor(Color.parseColor("#FF8C00"));
            badgeText.setColor(Color.WHITE);
            badgeText.setTextSize(11 * density);
            badgeText.setTextAlign(Paint.Align.LEFT);

            legend = new TextView(activity);
            legend.setTextColor(Color.WHITE);
            legend.setBackgroundColor(Color.parseColor("#CC212121"));
            legend.setTextSize(11 * density);
            legend.setPadding((int) (8 * density), (int) (6 * density),
                    (int) (8 * density), (int) (6 * density));
            legend.setText("FORK CHANGES (vs original)\n"
                    + "• Component relations tree\n"
                    + "• FM folder tree + dots\n"
                    + "• Two panes + action bar\n"
                    + "• Trash / delete warnings\n"
                    + "• RU debloat + changelog\n"
                    + "• Dot tap = folder info");
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.START);
            lp.setMargins((int) (8 * density), (int) (8 * density), 0, 0);
            legend.setLayoutParams(lp);
            legend.setVisibility(View.GONE);
            addView(legend);

            marksView = new MarksView(activity);
            marksView.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            addView(marksView);

            MaterialButton button = new MaterialButton(activity);
            button.setText("★ FORK");
            button.setTextColor(Color.BLACK);
            button.setBackgroundColor(Color.parseColor("#FFB300"));
            button.setAllCaps(false);
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.START);
            blp.setMargins((int) (12 * density), (int) (12 * density), 0, (int) (76 * density));
            button.setLayoutParams(blp);
            button.setOnClickListener(v -> toggle());
            addView(button);
        }

        private void toggle() {
            enabled = !enabled;
            legend.setVisibility(enabled ? View.VISIBLE : View.GONE);
            marksView.setVisibility(enabled ? View.VISIBLE : View.GONE);
            removeCallbacks(this);
            if (enabled) postDelayed(this, 100);
            else marksView.invalidate();
        }

        @Override
        public void run() {
            if (!enabled) return;
            marks.clear();
            markTree(((ViewGroup) getParent()), this);
            marksView.invalidate();
            postDelayed(this, 500);
        }

        private void markTree(ViewGroup group, OverlayRoot root) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child == this || child.getVisibility() != View.VISIBLE) continue;
                if (isForkView(child)) {
                    int[] loc = new int[2];
                    child.getLocationOnScreen(loc);
                    int[] rootLoc = new int[2];
                    getLocationOnScreen(rootLoc);
                    marks.add(new RectF(loc[0] - rootLoc[0] - pad, loc[1] - rootLoc[1] - pad,
                            loc[0] - rootLoc[0] + child.getWidth() + pad,
                            loc[1] - rootLoc[1] + child.getHeight() + pad));
                }
                if (child instanceof ViewGroup) markTree((ViewGroup) child, root);
            }
        }

        private static boolean isForkView(View view) {
            int id = view.getId();
            if (id != View.NO_ID) {
                String name = view.getResources().getResourceEntryName(id).toLowerCase();
                for (String marker : ID_MARKERS) if (name.contains(marker)) return true;
            }
            CharSequence description = view.getContentDescription();
            if (description != null && matches(description.toString())) return true;
            if (view instanceof TextView) {
                CharSequence text = ((TextView) view).getText();
                return text != null && matches(text.toString());
            }
            return false;
        }

        private static boolean matches(String value) {
            String lower = value.toLowerCase();
            for (String keyword : KEYWORDS) if (lower.contains(keyword)) return true;
            return false;
        }

        @Override
        protected void onDetachedFromWindow() {
            removeCallbacks(this);
            super.onDetachedFromWindow();
        }

        private final class MarksView extends View {
            MarksView(@NonNull Activity activity) {
                super(activity);
                setClickable(false);
            }

            @Override
            protected void onDraw(@NonNull Canvas canvas) {
                for (RectF mark : marks) {
                    canvas.drawRoundRect(mark, pad, pad, outline);
                    canvas.drawRect(mark.left, mark.top - 14 * getResources().getDisplayMetrics().density,
                            mark.left + 34 * getResources().getDisplayMetrics().density, mark.top,
                            badge);
                    canvas.drawText("FORK", mark.left + 3 * getResources().getDisplayMetrics().density,
                            mark.top - 4 * getResources().getDisplayMetrics().density, badgeText);
                }
            }
        }
    }
}
