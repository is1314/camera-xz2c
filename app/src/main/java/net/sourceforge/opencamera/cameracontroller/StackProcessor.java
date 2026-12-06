package net.sourceforge.opencamera.cameracontroller;

import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.media.Image;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * 19MP 多帧堆栈处理器（FORK PATCH）。
 *
 * 依据（本项目真机实测，见 2026-11-30_19MP多帧堆栈_可行性验证.md）：
 *  1) JPEG 帧间局部色调映射不一致（同组 captureBurst 暗部差 40%），堆栈必须用 YUV；
 *  2) SO-05K 的 5056x3792 YUV_420_888 流可用，rowStride==width 无行填充；
 *  3) 逐帧 session.capture() 第 3 张会打崩 HAL，必须 captureBurst 一次提交。
 *
 * 对齐算法：1/8 降采样 SAD 块匹配（整像素） + 抛物线亚像素插值 + 双线性累加。
 *  相比探针 v6.3 的纯整像素对齐，手持时的亚像素位移也能对齐，避免边缘发虚。
 *
 * 本类不碰相机设备，只处理已经抓到的 Image 列表，输出可直接交给 ImageSaver 的 JPEG byte[]。
 */
public class StackProcessor {
    private static final String TAG = "StackProcessor";

    public static final class Result {
        public byte[] jpeg;
        public int frames;
        public long grabMs;
        public long procMs;
        public int shiftX;   // 最后一帧相对第一帧的位移（原图像素，含亚像素取整）
        public int shiftY;
        public String detail = "";
    }

    private final int w, h;
    private byte[] refY;
    private byte[] refU;
    private byte[] refV;
    private int[] sum;
    private int count;

    public StackProcessor(int w, int h) {
        this.w = w;
        this.h = h;
    }

    /** 接收一帧 YUV（来自 captureBurst），第 1 帧作为参考并保存 UV，后续帧仅取 Y。 */
    public synchronized void accept(Image img) {
        byte[] y = new byte[w * h];
        Image.Plane py = img.getPlanes()[0];
        ByteBuffer yb = py.getBuffer();
        int rsY = py.getRowStride();
        for (int row = 0; row < h; row++) {
            yb.position(row * rsY);
            yb.get(y, row * w, w);
        }
        if (refY == null) {
            refY = y;
            sum = new int[w * h];
            for (int i = 0; i < y.length; i++) sum[i] = y[i] & 0xff;
            Image.Plane pu = img.getPlanes()[1], pv = img.getPlanes()[2];
            refU = copyPlane(pu, w / 2, h / 2);
            refV = copyPlane(pv, w / 2, h / 2);
            count = 1;
            return;
        }
        float[] sh = estimateShift(refY, y, w, h);
        float dx = sh[0], dy = sh[1];
        int ix0 = (int) Math.floor(dx), iy0 = (int) Math.floor(dy);
        final float fx = dx - ix0, fy = dy - iy0;
        for (int row = 0; row < h; row++) {
            int sy0 = row + iy0, sy1 = sy0 + 1;
            if (sy0 < 0) sy0 = 0; else if (sy0 >= h) sy0 = h - 1;
            if (sy1 < 0) sy1 = 0; else if (sy1 >= h) sy1 = h - 1;
            int b0 = sy0 * w, b1 = sy1 * w, dbase = row * w;
            for (int col = 0; col < w; col++) {
                int sx0 = col + ix0, sx1 = sx0 + 1;
                if (sx0 < 0) sx0 = 0; else if (sx0 >= w) sx0 = w - 1;
                if (sx1 < 0) sx1 = 0; else if (sx1 >= w) sx1 = w - 1;
                float p00 = y[b0 + sx0] & 0xff, p10 = y[b0 + sx1] & 0xff;
                float p01 = y[b1 + sx0] & 0xff, p11 = y[b1 + sx1] & 0xff;
                float v = (p00 * (1 - fx) + p10 * fx) * (1 - fy)
                        + (p01 * (1 - fx) + p11 * fx) * fy;
                sum[dbase + col] += (int) (v + 0.5f);
            }
        }
        count++;
        Log.d(TAG, "accept frame " + count + " shift=(" + dx + "," + dy + ")");
    }

    public synchronized int frameCount() {
        return count;
    }

    /** 平均 + 组 NV21 + JPEG 编码。quality 建议 95。 */
    public synchronized Result finish(long grabMs) {
        Result r = new Result();
        r.grabMs = grabMs;
        r.frames = count;
        long t0 = System.currentTimeMillis();
        if (count < 1 || sum == null) {
            r.detail = "no frames";
            return r;
        }
        byte[] avgY = new byte[w * h];
        for (int i = 0; i < avgY.length; i++) avgY[i] = (byte) (sum[i] / count);
        byte[] nv21 = new byte[w * h * 3 / 2];
        System.arraycopy(avgY, 0, nv21, 0, w * h);
        int off = w * h;
        for (int i = 0; i < w * h / 4; i++) {
            nv21[off++] = refV == null ? (byte) 128 : refV[i];
            nv21[off++] = refU == null ? (byte) 128 : refU[i];
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new android.graphics.YuvImage(nv21, ImageFormat.NV21, w, h, null)
                .compressToJpeg(new Rect(0, 0, w, h), 95, bos);
        r.jpeg = bos.toByteArray();
        r.procMs = System.currentTimeMillis() - t0;
        r.detail = "avg=" + count + " grabMs=" + grabMs + " procMs=" + r.procMs
                + " jpeg=" + r.jpeg.length;
        // 释放大数组
        sum = null; refY = null; refU = null; refV = null;
        return r;
    }

    private static byte[] copyPlane(Image.Plane p, int w, int h) {
        byte[] out = new byte[w * h];
        ByteBuffer b = p.getBuffer();
        int rs = p.getRowStride(), ps = p.getPixelStride();
        for (int row = 0; row < h; row++) {
            int base = row * rs;
            for (int col = 0; col < w; col++) out[row * w + col] = b.get(base + col * ps);
        }
        return out;
    }

    /** 1/8 降采样 SAD 块匹配 + 抛物线亚像素插值，返回原图像素位移（含小数）。 */
    private static float[] estimateShift(byte[] ref, byte[] cur, int w, int h) {
        final int step = 8, maxS = 8;
        final int sw = w / step, sh = h / step;
        final int R = 2 * maxS + 1;
        long[][] cost = new long[R][R];
        int best = Integer.MAX_VALUE, bdx = 0, bdy = 0;
        for (int dy = -maxS; dy <= maxS; dy++) {
            for (int dx = -maxS; dx <= maxS; dx++) {
                long sad = 0; int cnt = 0;
                for (int y = maxS; y < sh - maxS; y += 3) {
                    int sy = (y + dy) * step;
                    if (sy < 0 || sy >= h) continue;
                    int ry = y * step;
                    for (int x = maxS; x < sw - maxS; x += 3) {
                        int sx = (x + dx) * step;
                        if (sx < 0 || sx >= w) continue;
                        sad += Math.abs((ref[ry * w + x * step] & 0xff) - (cur[sy * w + sx] & 0xff));
                        cnt++;
                    }
                }
                long sc = cnt > 0 ? sad / cnt : Long.MAX_VALUE / 4;
                cost[dy + maxS][dx + maxS] = sc;
                if (sc < best) { best = (int) Math.min(sc, Integer.MAX_VALUE); bdx = dx; bdy = dy; }
            }
        }
        int cy = bdy + maxS, cx = bdx + maxS;
        float subX = parabola(cost[cy][cx - 1], cost[cy][cx], cost[cy][cx + 1]);
        float subY = parabola(cost[cy - 1][cx], cost[cy][cx], cost[cy + 1][cx]);
        if (Float.isNaN(subX) || Math.abs(subX) > 1f) subX = 0f;
        if (Float.isNaN(subY) || Math.abs(subY) > 1f) subY = 0f;
        return new float[]{(bdx + subX) * step, (bdy + subY) * step};
    }

    /** 抛物线亚像素峰，返回 [-1,1]；cl/cc/cr 分别是左/中/右 SAD 成本。 */
    private static float parabola(long cl, long cc, long cr) {
        long denom = cl - 2 * cc + cr;
        if (denom == 0) return 0f;
        return 0.5f * (cl - cr) / denom;
    }
}
