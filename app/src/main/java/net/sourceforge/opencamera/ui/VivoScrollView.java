package net.sourceforge.opencamera.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.ScrollView;

/**
 * FORK v7.2 抽屉专用 ScrollView。
 *
 * 背景：横持时整个抽屉被 setRotation(±90) 转过 90°，但 ScrollView 的滚动轴仍是它
 * 自己坐标系的 y，用户手指却是沿屏幕 x 滑 —— 两者差 90°，结果怎么滑都不动，
 * 面板多出来的行永远看不见。
 *
 * 做法：只在「已旋转」状态下，用屏幕 x 方向的位移驱动 scrollBy(0, dx)。
 * 不用改事件坐标，所以 chip 的点击位置完全不受影响。
 */
public class VivoScrollView extends ScrollView {

    private float down_x;
    private float down_y;
    private int touch_slop;
    private boolean dragging;

    public VivoScrollView(Context context) {
        super(context);
        touch_slop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    public VivoScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
        touch_slop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    public VivoScrollView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        touch_slop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    private boolean rotated() {
        return Math.abs(getRotation()) > 45f;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (!rotated())
            return super.onInterceptTouchEvent(ev);

        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                down_x = ev.getX();
                down_y = ev.getY();
                dragging = false;
                break;
            case MotionEvent.ACTION_MOVE: {
                float dx = Math.abs(ev.getX() - down_x);
                float dy = Math.abs(ev.getY() - down_y);
                if (dx > touch_slop && dx > dy) {
                    dragging = true;
                    // 拦截后不会再收到 ACTION_DOWN，这里把当前点当作起点，否则第一帧 dx 会是
                    // 0-e.getX() 一个巨大的负数，直接把内容顶到边界。
                    down_x = ev.getX();
                    return true;
                }
                break;
            }
            default:
                break;
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!rotated())
            return super.onTouchEvent(ev);

        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                down_x = ev.getX();
                down_y = ev.getY();
                dragging = false;
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = down_x - ev.getX();
                if (Math.abs(dx) > touch_slop)
                    dragging = true;
                if (dragging) {
                    scrollBy(0, (int) dx);
                    down_x = ev.getX();
                }
                return true;
            }
            default:
                dragging = false;
                return true;
        }
    }
}
