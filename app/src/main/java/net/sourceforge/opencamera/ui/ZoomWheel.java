package net.sourceforge.opencamera.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

/** === FORK PATCH: iQOO 风格连续变焦刻度尺 ===
 *  iQOO 9 Pro 的变焦不是三档跳，而是一条刻度尺：按住左右滑，倍率以 0.1 为单位连续变（0.7x / 1.8x …），
 *  当前倍率用大字标在指针上方，指针是一条竖向黄线。
 *  这里自绘同样结构：细刻度 0.1x、整数处加长并标数字，指针处实时显示倍率。
 */
public class ZoomWheel extends View {

    public interface Listener {
        void onZoomRatio(float ratio);
    }

    private final Paint bg_paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tick_paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label_paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint value_paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pointer_paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bg_rect = new RectF();

    private float min_ratio = 1.0f;
    private float max_ratio = 8.0f;
    private float current_ratio = 1.0f;
    private Listener listener;

    private final float density;
    private final float side_padding;

    public ZoomWheel(Context context) {
        this(context, null);
    }

    public ZoomWheel(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = context.getResources().getDisplayMetrics().density;
        side_padding = 16 * density;

        tick_paint.setColor(0x8CFFFFFF);
        tick_paint.setStrokeWidth(1f * density);

        label_paint.setTextAlign(Paint.Align.CENTER);
        label_paint.setTextSize(11 * density);
        label_paint.setColor(0x8CFFFFFF);

        // 当前倍率：iQOO 是白色粗体，只有指针是黄的
        value_paint.setTextAlign(Paint.Align.CENTER);
        value_paint.setTextSize(17 * density);
        value_paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        value_paint.setColor(0xFFFFFFFF);

        pointer_paint.setColor(0xFFFFD400);
        pointer_paint.setStrokeWidth(2f * density);
        pointer_paint.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setRange(float min_ratio, float max_ratio) {
        if( max_ratio <= min_ratio )
            return;
        this.min_ratio = min_ratio;
        this.max_ratio = max_ratio;
        if( current_ratio < min_ratio ) current_ratio = min_ratio;
        if( current_ratio > max_ratio ) current_ratio = max_ratio;
        invalidate();
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /** 外部同步（捏合缩放 / 拍照后）：按 0.1 对齐显示 */
    public void setSelectedRatio(float ratio) {
        if( ratio < min_ratio ) ratio = min_ratio;
        if( ratio > max_ratio ) ratio = max_ratio;
        ratio = Math.round(ratio * 10f) / 10f;
        if( Math.abs(ratio - current_ratio) > 0.001f ) {
            current_ratio = ratio;
            invalidate();
        }
    }

    private float xForRatio(float ratio) {
        final float usable = getWidth() - side_padding * 2;
        // 对数映射：1x-2x 这类常用区间占更宽，避免线性映射下挤成一条缝
        float t = (float) (Math.log(ratio / min_ratio) / Math.log(max_ratio / min_ratio));
        return side_padding + usable * t;
    }

    private float ratioForX(float x) {
        final float usable = getWidth() - side_padding * 2;
        if( usable <= 0 ) return min_ratio;
        float t = (x - side_padding) / usable;
        t = Math.max(0f, Math.min(1f, t));
        return min_ratio * (float) Math.pow(max_ratio / min_ratio, t);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        final float w = getWidth();
        final float h = getHeight();

        // iQOO 是贴着屏幕底边的全宽刻度条，没有胶囊底，直接画在预览上
        final float ruler_top = h * 0.58f;
        final float ruler_minor_bottom = h * 0.74f;
        final float ruler_major_bottom = h * 0.82f;
        final float label_y = h * 0.42f;

        // 刻度：默认 0.1 一档；对数映射下高倍率处太密就自动放粗，整数处加长
        float step = 0.1f;
        while( step < 1.0f && Math.abs(xForRatio(min_ratio + step) - xForRatio(min_ratio)) < 3 * density )
            step += 0.1f;
        for( float ratio = min_ratio; ratio <= max_ratio + 1.0e-3f; ratio += step ) {
            float x = xForRatio(ratio);
            boolean major = Math.abs(ratio - Math.round(ratio)) < 0.001f;
            canvas.drawLine(x, ruler_top, x, major ? ruler_major_bottom : ruler_minor_bottom, tick_paint);
        }

        // 档位数字：iQOO 只标镜头档位（0.6 / 1 / 2.5 / 5），XZ2C 单摄 → 只标 1x 与最大倍率
        final float px = xForRatio(current_ratio);
        final float min_gap = 34 * density;
        if( Math.abs(px - xForRatio(min_ratio)) > min_gap )
            canvas.drawText("1x", xForRatio(min_ratio), label_y, label_paint);
        if( Math.abs(px - xForRatio(max_ratio)) > min_gap )
            canvas.drawText(String.format(Locale.US, "%.0fx", max_ratio), xForRatio(max_ratio), label_y, label_paint);

        // 指针 + 当前倍率（当前值白色粗体，压在刻度上方同一行）
        canvas.drawLine(px, h * 0.46f, px, ruler_major_bottom, pointer_paint);

        String text = String.format(Locale.US, "%.1fx", current_ratio);
        canvas.save();
        canvas.translate(px, label_y);
        canvas.drawText(text, 0, 0, value_paint);
        canvas.restore();
    }

    private void handleTouch(float x) {
        float ratio = ratioForX(x);
        ratio = Math.round(ratio * 10f) / 10f; // 0.1 步进
        if( Math.abs(ratio - current_ratio) > 0.001f ) {
            current_ratio = ratio;
            invalidate();
            if( listener != null )
                listener.onZoomRatio(ratio);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch( event.getActionMasked() ) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE:
                getParent().requestDisallowInterceptTouchEvent(true);
                handleTouch(event.getX());
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                getParent().requestDisallowInterceptTouchEvent(false);
                return true;
        }
        return super.onTouchEvent(event);
    }
}
