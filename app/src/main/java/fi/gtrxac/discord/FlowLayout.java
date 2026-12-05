package fi.gtrxac.discord;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

/**
 * Horizontal layout that wraps its children onto multiple rows when they do
 * not all fit on one row. Used for message reactions and profile role chips.
 */
public class FlowLayout extends ViewGroup {
    private final int rowSpacing;

    public FlowLayout(Context context) {
        this(context, null);
    }

    public FlowLayout(Context context, AttributeSet attrs) {
        super(context, attrs);

        float density = context.getResources().getDisplayMetrics().density;
        rowSpacing = (int) (4 * density + 0.5f);
    }

    @Override
    protected LayoutParams generateDefaultLayoutParams() {
        return new MarginLayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    }

    @Override
    public LayoutParams generateLayoutParams(AttributeSet attrs) {
        return new MarginLayoutParams(getContext(), attrs);
    }

    @Override
    protected LayoutParams generateLayoutParams(LayoutParams p) {
        return new MarginLayoutParams(p);
    }

    @Override
    protected boolean checkLayoutParams(LayoutParams p) {
        return p instanceof MarginLayoutParams;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int maxWidth = MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight();
        if (maxWidth < 0) maxWidth = 0;

        int maxRowWidth = 0;
        int totalHeight = 0;
        int rowWidth = 0;
        int rowHeight = 0;

        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            measureChild(child, widthMeasureSpec, heightMeasureSpec);

            MarginLayoutParams lp = (MarginLayoutParams) child.getLayoutParams();
            int childWidth =
                child.getMeasuredWidth() + lp.leftMargin + lp.rightMargin;
            int childHeight =
                child.getMeasuredHeight() + lp.topMargin + lp.bottomMargin;

            if (rowWidth > 0 && rowWidth + childWidth > maxWidth) {
                // This child does not fit on the current row -> start a new row
                if (rowWidth > maxRowWidth) maxRowWidth = rowWidth;
                totalHeight += rowHeight + rowSpacing;
                rowWidth = childWidth;
                rowHeight = childHeight;
            }
            else {
                rowWidth += childWidth;
                if (childHeight > rowHeight) rowHeight = childHeight;
            }
        }

        if (rowWidth > maxRowWidth) maxRowWidth = rowWidth;
        totalHeight += rowHeight;

        int width = resolveSize(maxRowWidth + getPaddingLeft() + getPaddingRight(),
            widthMeasureSpec);
        int height = resolveSize(totalHeight + getPaddingTop() + getPaddingBottom(),
            heightMeasureSpec);

        setMeasuredDimension(width, height);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int maxWidth = right - left - getPaddingLeft() - getPaddingRight();
        if (maxWidth < 0) maxWidth = 0;

        int x = getPaddingLeft();
        int y = getPaddingTop();
        int rowHeight = 0;

        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            MarginLayoutParams lp = (MarginLayoutParams) child.getLayoutParams();
            int childWidth = child.getMeasuredWidth() + lp.leftMargin + lp.rightMargin;
            int childHeight = child.getMeasuredHeight() + lp.topMargin + lp.bottomMargin;

            if (x > getPaddingLeft() && x - getPaddingLeft() + childWidth > maxWidth) {
                x = getPaddingLeft();
                y += rowHeight + rowSpacing;
                rowHeight = 0;
            }

            child.layout(x + lp.leftMargin, y + lp.topMargin,
                x + lp.leftMargin + child.getMeasuredWidth(),
                y + lp.topMargin + child.getMeasuredHeight());

            x += childWidth;
            if (childHeight > rowHeight) rowHeight = childHeight;
        }
    }
}
