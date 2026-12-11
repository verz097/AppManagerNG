// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.details.components;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.List;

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

    private static final int[] KIND_COLORS = {
            Color.parseColor("#607D8B"), // group
            Color.parseColor("#3F51B5"), // activity
            Color.parseColor("#2E7D32"), // service
            Color.parseColor("#EF6C00"), // receiver
            Color.parseColor("#6A1B9A")  // provider
    };

    @NonNull private List<Node> mNodes = Collections.emptyList();
    @Nullable private OnNodeClickListener mListener;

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
        mLinePaint.setColor(Color.parseColor("#90A4AE"));

        mBoxPaint.setStyle(Paint.Style.FILL);
        mBorderPaint.setStyle(Paint.Style.STROKE);
        mBorderPaint.setStrokeWidth(Math.max(1f, 2 * mDensity));

        int textColor = Color.parseColor("#DE000000");
        mTitlePaint.setTextSize(14 * scaledDensity);
        mTitlePaint.setColor(textColor);
        mSubtitlePaint.setTextSize(11 * scaledDensity);
        mSubtitlePaint.setColor(Color.parseColor("#8A000000"));

        setClickable(true);
        setContentDescription(context.getString(R.string.component_relations_tree_a11y));
    }

    public void setNodes(@NonNull List<Node> nodes) {
        mNodes = nodes;
        requestLayout();
        invalidate();
    }

    public void setOnNodeClickListener(@Nullable OnNodeClickListener listener) {
        mListener = listener;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = Math.max(getSuggestedMinimumWidth(), MeasureSpec.getSize(widthMeasureSpec));
        int height = getPaddingTop() + mNodes.size() * mRowHeight + getPaddingBottom();
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), height);
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        int viewWidth = getWidth() - getPaddingRight();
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

            float textLeft = left + 10 * mDensity;
            String title = TextUtils.ellipsize(node.title, mTitlePaint, right - textLeft - 10 * mDensity,
                    TextUtils.TruncateAt.END).toString();
            String subtitle = TextUtils.ellipsize(node.subtitle, mSubtitlePaint, right - textLeft - 10 * mDensity,
                    TextUtils.TruncateAt.END).toString();
            canvas.drawText(title, textLeft, top + 25 * mDensity, mTitlePaint);
            mSubtitlePaint.setColor(node.blocked ? mBlockedColor : Color.parseColor("#8A000000"));
            canvas.drawText(subtitle, textLeft, top + 48 * mDensity, mSubtitlePaint);
        }
    }

    @Override
    public boolean onTouchEvent(@NonNull MotionEvent event) {
        if (event.getActionMasked() != MotionEvent.ACTION_UP) return super.onTouchEvent(event);
        int index = (int) ((event.getY() - getPaddingTop()) / mRowHeight);
        if (index < 0 || index >= mNodes.size()) return super.onTouchEvent(event);
        Node node = mNodes.get(index);
        if (node.isComponent() && mListener != null) {
            mListener.onNodeClick(node);
            return true;
        }
        return super.onTouchEvent(event);
    }

    private static int withAlpha(int color, int alpha) {
        return (alpha << 24) | (color & 0x00FFFFFF);
    }
}
