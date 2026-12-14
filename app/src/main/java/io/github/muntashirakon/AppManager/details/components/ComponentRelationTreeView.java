// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.details.components;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.view.ViewCompat;
import androidx.customview.widget.ExploreByTouchHelper;

import com.google.android.material.color.MaterialColors;

import java.util.Collections;
import java.util.List;
import java.util.Set;

import io.github.muntashirakon.AppManager.R;
import io.github.muntashirakon.AppManager.details.components.ComponentRelationGraph.Node;
import io.github.muntashirakon.AppManager.utils.appearance.ColorCodes;

/**
 * Draws the flat node list of {@link ComponentRelationGraph} as a tree: each branch is an elbow line from its parent,
 * each node is a coloured box labelled with the component type. Tapping a component node calls the listener so the
 * dialog can freeze or unfreeze it. The view measures its full height, so it goes inside a ScrollView on a phone.
 */
public class ComponentRelationTreeView extends View {
    public interface OnNodeClickListener {
        void onNodeClick(@NonNull Node node);
    }

    public interface OnNodeLongClickListener {
        /** @return true when the long-press was handled (the following tap-up is swallowed). */
        boolean onNodeLongClick(@NonNull Node node);
    }

    private static final int[] KIND_COLORS = {
            Color.parseColor("#607D8B"), // group
            Color.parseColor("#3F51B5"), // activity
            Color.parseColor("#2E7D32"), // service
            Color.parseColor("#EF6C00"), // receiver
            Color.parseColor("#6A1B9A")  // provider
    };

    @NonNull private List<Node> mNodes = Collections.emptyList();
    @NonNull private Set<String> mCollapsedGroups = Collections.emptySet();
    // Ellipsized row labels, rebuilt only when the width or the node list changes: onDraw runs on
    // every scroll frame, and TextUtils.ellipsize per row per frame was the tree's main draw cost.
    @Nullable private String[] mTitleCache;
    @Nullable private String[] mSubtitleCache;
    private int mCacheWidth = -1;
    private boolean mCacheDirty = true;
    @Nullable private OnNodeClickListener mListener;
    @Nullable private OnNodeLongClickListener mLongClickListener;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private int mDownIndex = -1;
    private boolean mLongPressed;
    private final Runnable mLongPressRunnable = () -> {
        if (mDownIndex >= 0 && mDownIndex < mNodes.size() && mLongClickListener != null) {
            mLongPressed = mLongClickListener.onNodeLongClick(mNodes.get(mDownIndex));
        }
    };

    private final Paint mLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mBoxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint mTitlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint mSubtitlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mBox = new RectF();

    private float mDensity;
    private int mRowHeight;
    private int mIndent;
    private int mBoxHeight;
    private int mBlockedColor;
    private int mSubtitleColor;
    private int mAccessibilityFocusedIndex = ExploreByTouchHelper.INVALID_ID;

    // One virtual accessibility node per tree row, so TalkBack / keyboard users can reach and activate
    // the same components a touch user can (the canvas itself exposes nothing).
    private final ExploreByTouchHelper mAccessibilityHelper = new ExploreByTouchHelper(this) {
        @Override
        protected int getVirtualViewAt(float x, float y) {
            int index = (int) ((y - getPaddingTop()) / mRowHeight);
            return index >= 0 && index < mNodes.size() ? index : ExploreByTouchHelper.INVALID_ID;
        }

        @Override
        protected void getVisibleVirtualViews(@NonNull List<Integer> virtualViewIds) {
            for (int i = 0; i < mNodes.size(); i++) virtualViewIds.add(i);
        }

        @Override
        protected void onPopulateNodeForVirtualView(int virtualViewId,
                                                    @NonNull AccessibilityNodeInfoCompat node) {
            if (virtualViewId < 0 || virtualViewId >= mNodes.size()) return;
            ComponentRelationGraph.Node treeNode = mNodes.get(virtualViewId);
            node.setContentDescription(treeNode.title + ". " + treeNode.subtitle);
            node.setClassName(treeNode.isComponent()
                    || (treeNode.kind == ComponentRelationGraph.KIND_GROUP && treeNode.depth == 1)
                    ? "android.widget.Button" : "android.widget.TextView");
            node.setBoundsInParent(nodeBounds(virtualViewId));
            node.setVisibleToUser(true);
            node.setFocusable(true);
            if (treeNode.isComponent()
                    || (treeNode.kind == ComponentRelationGraph.KIND_GROUP && treeNode.depth == 1)) {
                node.setClickable(true);
                node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK);
                if (treeNode.kind == ComponentRelationGraph.KIND_GROUP && mLongClickListener != null) {
                    node.addAction(AccessibilityNodeInfoCompat.ACTION_LONG_CLICK);
                }
            }
            if (virtualViewId == mAccessibilityFocusedIndex) node.setSelected(true);
        }

        @Override
        protected boolean onPerformActionForVirtualView(int virtualViewId, int action,
                                                        @Nullable Bundle arguments) {
            if (virtualViewId < 0 || virtualViewId >= mNodes.size()) return false;
            ComponentRelationGraph.Node treeNode = mNodes.get(virtualViewId);
            if (action == AccessibilityNodeInfoCompat.ACTION_LONG_CLICK
                    && mLongClickListener != null) {
                return mLongClickListener.onNodeLongClick(treeNode);
            }
            if (action != AccessibilityNodeInfoCompat.ACTION_CLICK || mListener == null) return false;
            mListener.onNodeClick(treeNode);
            return true;
        }

        @Override
        protected void onPopulateEventForVirtualView(int virtualViewId,
                                                     @NonNull AccessibilityEvent event) {
            super.onPopulateEventForVirtualView(virtualViewId, event);
            if (virtualViewId >= 0 && virtualViewId < mNodes.size()) {
                ComponentRelationGraph.Node treeNode = mNodes.get(virtualViewId);
                event.getText().add(treeNode.title + ". " + treeNode.subtitle);
            }
        }
    };

    public ComponentRelationTreeView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        mDensity = context.getResources().getDisplayMetrics().density;
        float scaledDensity = context.getResources().getDisplayMetrics().scaledDensity;
        mRowHeight = Math.round(76 * mDensity);
        mIndent = Math.round(26 * mDensity);
        mBoxHeight = Math.round(64 * mDensity);
        mBlockedColor = ColorCodes.getComponentBlockedIndicatorColor(context);

        mLinePaint.setStyle(Paint.Style.STROKE);
        mLinePaint.setStrokeWidth(Math.max(1f, 2 * mDensity));
        int lineColor = MaterialColors.getColor(context,
                com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY);
        mLinePaint.setColor(withAlpha(lineColor, 0x66));

        mBoxPaint.setStyle(Paint.Style.FILL);
        mBorderPaint.setStyle(Paint.Style.STROKE);
        mBorderPaint.setStrokeWidth(Math.max(1f, 2 * mDensity));

        // Resolve text colours from the active (light or dark) theme: hard-coded black text was
        // unreadable on a dark dialog background.
        int textColor = MaterialColors.getColor(context,
                com.google.android.material.R.attr.colorOnSurface, Color.BLACK);
        mSubtitleColor = MaterialColors.getColor(context,
                com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY);
        mTitlePaint.setTextSize(14 * scaledDensity);
        mTitlePaint.setColor(textColor);
        mSubtitlePaint.setTextSize(11 * scaledDensity);
        mSubtitlePaint.setColor(mSubtitleColor);

        setClickable(true);
        setFocusable(true);
        setContentDescription(context.getString(R.string.component_relations_tree_a11y));
        ViewCompat.setAccessibilityDelegate(this, mAccessibilityHelper);
    }

    /** Depth-1 group titles currently collapsed in the dialog; drawn as a ▸/▾ suffix on their headers. */
    public void setCollapsedGroups(@NonNull Set<String> collapsedGroups) {
        mCollapsedGroups = collapsedGroups;
        mCacheDirty = true;
        invalidate();
    }

    public void setNodes(@NonNull List<Node> nodes) {
        mNodes = nodes;
        mCacheDirty = true;
        mAccessibilityFocusedIndex = ExploreByTouchHelper.INVALID_ID;
        mAccessibilityHelper.invalidateRoot();
        requestLayout();
        invalidate();
    }

    @NonNull
    private Rect nodeBounds(int index) {
        ComponentRelationGraph.Node node = mNodes.get(index);
        int left = getPaddingLeft() + node.depth * mIndent;
        int top = getPaddingTop() + index * mRowHeight + (mRowHeight - mBoxHeight) / 2;
        int right = Math.max(left + mIndent, getWidth() - getPaddingRight());
        return new Rect(left, top, right, top + mBoxHeight);
    }

    @Override
    public boolean onHoverEvent(@NonNull MotionEvent event) {
        if (mAccessibilityHelper.dispatchHoverEvent(event)) return true;
        return super.onHoverEvent(event);
    }

    @Override
    public boolean dispatchKeyEvent(@NonNull KeyEvent event) {
        if (mAccessibilityHelper.dispatchKeyEvent(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    public void setOnNodeClickListener(@Nullable OnNodeClickListener listener) {
        mListener = listener;
    }

    public void setOnNodeLongClickListener(@Nullable OnNodeLongClickListener listener) {
        mLongClickListener = listener;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = Math.max(getSuggestedMinimumWidth(), MeasureSpec.getSize(widthMeasureSpec));
        int height = getPaddingTop() + mNodes.size() * mRowHeight + getPaddingBottom();
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), height);
    }

    private void rebuildTextCache(int viewWidth) {
        mTitleCache = new String[mNodes.size()];
        mSubtitleCache = new String[mNodes.size()];
        for (int i = 0; i < mNodes.size(); i++) {
            Node node = mNodes.get(i);
            float left = getPaddingLeft() + node.depth * mIndent;
            float right = Math.max(left + mIndent, viewWidth);
            float textLeft = left + (node.depth > 0 ? mIndent : 10 * mDensity);
            float textWidth = right - textLeft - 10 * mDensity;
            mTitleCache[i] = ellipsizedTitle(node, textWidth);
            mSubtitleCache[i] = TextUtils.ellipsize(node.subtitle, mSubtitlePaint, textWidth,
                    TextUtils.TruncateAt.MIDDLE).toString();
        }
        mCacheWidth = viewWidth;
        mCacheDirty = false;
    }

    @NonNull
    private String ellipsizedTitle(@NonNull Node node, float textWidth) {
        // Collapsible group headers carry a \u25b8 (collapsed) / \u25be (expanded) suffix.
        String suffix = "";
        if (node.kind == ComponentRelationGraph.KIND_GROUP && node.depth == 1) {
            suffix = mCollapsedGroups.contains(node.title) ? " \u25b8" : " \u25be";
        }
        float avail = Math.max(0, textWidth - mTitlePaint.measureText(suffix));
        String drawnTitle;
        int colon = node.title.indexOf(": ");
        if (colon > 0) {
            // Keep the "Label: " prefix intact and ellipsize only the key after it, so a long
            // dotted process/package name keeps its readable head instead of collapsing to "i...".
            String prefix = node.title.substring(0, colon + 2);
            String key = node.title.substring(colon + 2);
            String shrunkKey = TextUtils.ellipsize(key, mTitlePaint,
                    Math.max(0, avail - mTitlePaint.measureText(prefix)),
                    TextUtils.TruncateAt.END).toString();
            drawnTitle = prefix + shrunkKey;
        } else {
            drawnTitle = TextUtils.ellipsize(node.title, mTitlePaint, avail,
                    TextUtils.TruncateAt.MIDDLE).toString();
        }
        return drawnTitle + suffix;
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        int viewWidth = getWidth() - getPaddingRight();
        if (mCacheDirty || mCacheWidth != viewWidth
                || mTitleCache == null || mTitleCache.length != mNodes.size()) {
            rebuildTextCache(viewWidth);
        }
        for (int i = 0; i < mNodes.size(); i++) {
            Node node = mNodes.get(i);
            float left = getPaddingLeft() + node.depth * mIndent;
            float top = getPaddingTop() + i * mRowHeight + (mRowHeight - mBoxHeight) / 2f;
            float right = Math.max(left + mIndent, viewWidth);
            float bottom = top + mBoxHeight;

            if (node.parent >= 0 && node.parent < mNodes.size()) {
                Node parent = mNodes.get(node.parent);
                float parentLeft = getPaddingLeft() + parent.depth * mIndent;
                float parentCenterY = getPaddingTop() + node.parent * mRowHeight + mRowHeight / 2f;
                float childCenterY = getPaddingTop() + i * mRowHeight + mRowHeight / 2f;
                float trunkX = parentLeft + mIndent / 2f;
                canvas.drawLine(parentLeft, parentCenterY, trunkX, parentCenterY, mLinePaint);
                canvas.drawLine(trunkX, parentCenterY, trunkX, childCenterY, mLinePaint);
                canvas.drawLine(trunkX, childCenterY, left, childCenterY, mLinePaint);
            }

            int kind = Math.max(0, Math.min(node.kind, KIND_COLORS.length - 1));
            int color = KIND_COLORS[kind];
            mBox.set(left, top, right, bottom);
            mBoxPaint.setColor(withAlpha(color, node.kind == ComponentRelationGraph.KIND_GROUP ? 0x33 : 0x22));
            canvas.drawRoundRect(mBox, 8 * mDensity, 8 * mDensity, mBoxPaint);
            mBorderPaint.setColor(node.blocked ? mBlockedColor : color);
            canvas.drawRoundRect(mBox, 8 * mDensity, 8 * mDensity, mBorderPaint);

            // Group leaves are shifted right by one indent so the vertical trunk line to their
            // children does not strike through the first characters of a group header's text.
            float textLeft = left + (node.depth > 0 ? mIndent : 10 * mDensity);
            float textWidth = right - textLeft - 10 * mDensity;
            String title = mTitleCache != null ? mTitleCache[i] : node.title;
            String subtitle = mSubtitleCache != null ? mSubtitleCache[i] : node.subtitle;
            canvas.drawText(title, textLeft, top + 25 * mDensity, mTitlePaint);
            // Blocked state is carried by the red border plus the "blocked" word in the subtitle;
            // red subtitle text on a dark fill was hard to read, so keep the theme text colour.
            mSubtitlePaint.setColor(mSubtitleColor);
            canvas.drawText(subtitle, textLeft, top + 48 * mDensity, mSubtitlePaint);
        }
    }

    @Override
    public boolean onTouchEvent(@NonNull MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                int index = indexAt(event);
                mDownIndex = index >= 0 && nodeBounds(index).contains(
                        (int) event.getX(), (int) event.getY()) ? index : -1;
                mLongPressed = false;
                if (mDownIndex >= 0 && mLongClickListener != null) {
                    mHandler.removeCallbacks(mLongPressRunnable);
                    mHandler.postDelayed(mLongPressRunnable, 450);
                }
                return super.onTouchEvent(event);
            }
            case MotionEvent.ACTION_MOVE: {
                if (mDownIndex >= 0) {
                    Rect bounds = nodeBounds(mDownIndex);
                    int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
                    if (event.getX() < bounds.left - slop || event.getX() > bounds.right + slop
                            || event.getY() < bounds.top - slop || event.getY() > bounds.bottom + slop) {
                        mHandler.removeCallbacks(mLongPressRunnable);
                        mDownIndex = -1;
                    }
                }
                return super.onTouchEvent(event);
            }
            case MotionEvent.ACTION_CANCEL: {
                mHandler.removeCallbacks(mLongPressRunnable);
                mDownIndex = -1;
                mLongPressed = false;
                return super.onTouchEvent(event);
            }
            case MotionEvent.ACTION_UP: {
                mHandler.removeCallbacks(mLongPressRunnable);
                if (mLongPressed) {
                    mLongPressed = false;
                    mDownIndex = -1;
                    return true;
                }
                int index = indexAt(event);
                mDownIndex = -1;
                if (index < 0) return super.onTouchEvent(event);
                if (!nodeBounds(index).contains((int) event.getX(), (int) event.getY())) {
                    return super.onTouchEvent(event);
                }
                Node node = mNodes.get(index);
                if (mListener != null) {
                    mListener.onNodeClick(node);
                    return true;
                }
                return super.onTouchEvent(event);
            }
            default:
                return super.onTouchEvent(event);
        }
    }

    private int indexAt(@NonNull MotionEvent event) {
        int index = (int) ((event.getY() - getPaddingTop()) / mRowHeight);
        return index >= 0 && index < mNodes.size() ? index : -1;
    }

    private static int withAlpha(int color, int alpha) {
        return (alpha << 24) | (color & 0x00FFFFFF);
    }
}
