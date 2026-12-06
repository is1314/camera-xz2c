package net.sourceforge.opencamera.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.util.AttributeSet;
import android.view.View;

import net.sourceforge.opencamera.preview.Preview;

/** === FORK v6.8: 水平仪 ===
 *  OpenCamera 本身没有角度指示，这里读 TYPE_ROTATION_VECTOR 自己算 roll / pitch 并绘制：
 *   - 一条横向基线（随左右倾斜 rotate），两端带短竖刻度，中心一个准星点；
 *   - |roll| < 0.8° 时整条线转为黄色，表示已端平；
 *   - 另有一条短横线按 pitch 上下滑动，用来对齐前后俯仰。
 *  只在可见时注册传感器，隐藏/attached 结束时注销，避免常驻耗电。
 */
public class VivoLevel extends View implements SensorEventListener {

    private static final float LEVEL_TOLERANCE_DEG = 0.8f;
    private static final int COLOR_IDLE = 0x99FFFFFF;
    private static final int COLOR_LEVEL = 0xFFFFD400;
    /** pitch（前后俯仰）算「已对齐」的容差，度。 */
    private static final float PITCH_TOLERANCE_DEG = 1.5f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] rotation_matrix = new float[9];
    private final float[] orientation = new float[3];

    private SensorManager sensor_manager;
    private Sensor rotation_sensor;
    private boolean listening;

    private float roll_deg;
    private float pitch_deg;
    private boolean has_reading;

    public VivoLevel(Context context) {
        super(context);
        init(context);
    }

    public VivoLevel(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public VivoLevel(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        try {
            sensor_manager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
            if( sensor_manager != null )
                rotation_sensor = sensor_manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        }
        catch(Exception e) {
            sensor_manager = null;
        }
        setWillNotDraw(false);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        syncSensor();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopSensor();
        super.onDetachedFromWindow();
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        syncSensor();
    }

    private void syncSensor() {
        boolean should = getVisibility() == View.VISIBLE;
        if( should == listening )
            return;
        if( should )
            startSensor();
        else
            stopSensor();
    }

    private void startSensor() {
        if( sensor_manager == null || rotation_sensor == null )
            return;
        try {
            sensor_manager.registerListener(this, rotation_sensor, SensorManager.SENSOR_DELAY_UI);
            listening = true;
        }
        catch(Exception e) {
            listening = false;
        }
    }

    private void stopSensor() {
        if( sensor_manager != null && listening ) {
            try {
                sensor_manager.unregisterListener(this);
            }
            catch(Exception e) {
                // ignore
            }
        }
        listening = false;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if( event.sensor.getType() != Sensor.TYPE_ROTATION_VECTOR )
            return;
        try {
            SensorManager.getRotationMatrixFromVector(rotation_matrix, event.values);
            SensorManager.getOrientation(rotation_matrix, orientation);
        }
        catch(Exception e) {
            return;
        }
        // orientation[1] = pitch（前后俯仰），orientation[2] = roll（左右倾斜）
        pitch_deg = (float) Math.toDegrees(orientation[1]);
        roll_deg = (float) Math.toDegrees(orientation[2]);
        has_reading = true;
        postInvalidateOnAnimation();
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // 忽略
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if( !has_reading )
            return;

        final float density = getResources().getDisplayMetrics().density;
        final float cx = getWidth() / 2f;
        final float cy = getHeight() / 2f;
        final float half_len = 110 * density;
        final float tick = 9 * density;

        // FORK v7.4: 横屏适配。
        // UI 整体是竖屏坐标系，横持时用户看到的画面转了 90°，水平仪得跟着转，否则那条
        // "水平线"在用户眼里是竖的。
        // 另外横持后设备坐标系也转了 90°：竖持时"平面内倾斜"是 orientation[2]（绕 Y），
        // 横持时变成 orientation[1]（绕 X）；俯仰同理互换。
        final int vivo_land = Preview.vivo_preview_landscape;
        final float tilt_deg;
        final float tip_deg;
        if( vivo_land == 0 ) {
            tilt_deg = roll_deg;
            tip_deg = pitch_deg;
        }
        else {
            tilt_deg = pitch_deg;
            tip_deg = roll_deg;
        }
        final float rotate_deg = (vivo_land == 0) ? 0f : (vivo_land == 1 ? 90f : -90f);
        canvas.save();
        if( rotate_deg != 0f )
            canvas.rotate(rotate_deg, cx, cy);

        final boolean leveled = Math.abs(tilt_deg) <= LEVEL_TOLERANCE_DEG;
        final int color = leveled ? COLOR_LEVEL : COLOR_IDLE;

        paint.setColor(color);
        paint.setStrokeWidth((leveled ? 2.2f : 1.6f) * density);

        // 主基线：随倾斜旋转（设备向右倾，线跟着向右斜）
        canvas.save();
        canvas.rotate(-tilt_deg, cx, cy);
        canvas.drawLine(cx - half_len, cy, cx + half_len, cy, paint);
        canvas.drawLine(cx - half_len, cy - tick, cx - half_len, cy + tick, paint);
        canvas.drawLine(cx + half_len, cy - tick, cx + half_len, cy + tick, paint);
        canvas.restore();

        // 中心准星
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(cx, cy, 2.6f * density, paint);
        paint.setStyle(Paint.Style.STROKE);

        // 前后俯仰：一条短横线按 pitch 上下滑动（±12° 映射到 ±80dp）
        // FORK v7.4: 原来只有 roll 那一条会变黄，前后歪没歪看不出来。现在 pitch 也对齐时
        // 短线转黄并吸附到中心，两条都黄才算真正端平。
        final boolean pitch_leveled = Math.abs(tip_deg) <= PITCH_TOLERANCE_DEG;
        float pitch_offset = Math.max(-80f, Math.min(80f, tip_deg * 6.5f)) * density;
        if( pitch_leveled )
            pitch_offset = 0f;
        paint.setColor(pitch_leveled ? COLOR_LEVEL : 0x66FFFFFF);
        paint.setStrokeWidth((pitch_leveled ? 2.0f : 1.2f) * density);
        canvas.drawLine(cx - 26 * density, cy + pitch_offset, cx + 26 * density, cy + pitch_offset, paint);

        canvas.restore();
    }
}
