package net.sourceforge.opencamera.ui;

import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.preference.PreferenceManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;

import net.sourceforge.opencamera.MainActivity;
import net.sourceforge.opencamera.PreferenceKeys;
import net.sourceforge.opencamera.preview.Preview;
import net.sourceforge.opencamera.R;

/** === FORK PATCH: iQOO 9 Pro / OriginOS 相机风格 ===
 *  对齐对象：iQOO 9 Pro（V2172A，1080x2400@480dpi）的原生相机竖屏布局，实测坐标换算成 dp：
 *    顶部：闪光(32dp) · 更多(130dp) · 设置(328dp)，图标 40dp，纵向中心 54dp
 *    变焦：全宽刻度尺（0.1 一档、对数映射），当前值压在黄指针上方
 *    模式条：夜景 / 拍照 / 录像 / 全景 / 堆栈 / 专业，选中黄框
 *    底部：相册 44dp(左 30dp) · 快门 76dp(居中) · 前后摄 44dp(右 30dp)
 *
 *  v6.0（2026-12-05）：模式条从 3 项扩到 6 项，全部映射到 OpenCamera 自己的 PhotoMode：
 *    夜景 → noise_reduction（多帧降噪）
 *    拍照 → std
 *    录像 → isVideo
 *    全景 → panorama
 *    堆栈 → stack（本 fork 的 19MP 多帧堆栈，独门功能）
 *    专业 → toggleExposureUI（ISO/快门/对焦面板）
 *  切换模式必须走 updateForSettings(true, …)：模式会改变 burst/RAW/流配置，只改 pref 不重建会话不生效。
 */
public class VivoBar {

    private static final int COLOR_SELECTED = 0xFFFFD400;
    private static final int COLOR_UNSELECTED = 0xB3FFFFFF;

    private static final String MODE_STD = "preference_photo_mode_std";
    private static final String MODE_HDR = "preference_photo_mode_hdr";
    private static final String MODE_NIGHT = "preference_photo_mode_noise_reduction";
    private static final String MODE_PANO = "preference_photo_mode_panorama";
    private static final String MODE_STACK = "preference_photo_mode_stack";

    // 画幅三档（与 VivoPanel 一致）
    private static final String[] ASPECT_VALUES = { "5056 3792", "5504 3096", "3792 3792" };
    private static final String[] ASPECT_SHORT = { "4:3", "16:9", "1:1" };

    private static View watched_preview = null;

    private static String resolutionKey(MainActivity main) {
        try {
            return "camera_resolution_" + main.getPreview().getCameraId();
        }
        catch(Exception e) {
            return "camera_resolution_0";
        }
    }

    private static int dp(MainActivity main, float value) {
        return (int) (value * main.getResources().getDisplayMetrics().density + 0.5f);
    }

    public static void setup(final MainActivity main) {
        View bar = main.findViewById(R.id.vivo_bar);
        if( bar == null )
            return;
        bar.setVisibility(View.VISIBLE);

        bindPhotoMode(main, R.id.vivo_mode_photo, MODE_STD);
        bindPhotoMode(main, R.id.vivo_mode_night, MODE_NIGHT);
        bindPhotoMode(main, R.id.vivo_mode_pano, MODE_PANO);
        bindPhotoMode(main, R.id.vivo_mode_stack, MODE_STACK);

        // 顶部画幅图标（v6.6 起它的点击由 VivoPanel 绑定成「左抽屉」，这里不再循环切画幅）

        setupProChips(main);

        final TextView video_tab = main.findViewById(R.id.vivo_mode_video);
        if( video_tab != null ) {
            video_tab.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if( main.getPreview() != null && !main.getPreview().isVideo() )
                        main.clickedSwitchVideo(v);
                    refreshMode(main);
                }
            });
        }
        final TextView pro_tab = main.findViewById(R.id.vivo_mode_pro);
        if( pro_tab != null ) {
            pro_tab.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    // FORK v6.2: 只是展开/收起面板，绝不动 ISO —— 手动/自动由面板里的「自动|手动」开关决定。
                    // v6.1 在这里自动把 ISO 推到 800，用户一关面板就再也回不到 AE，这是被投诉的那个 bug。
                    if( main.getMainUI() != null )
                        main.getMainUI().toggleExposureUI();
                    refreshProChips(main);
                    applyLayout(main);
                    refreshMode(main);
                }
            });
        }

        final ZoomWheel wheel = main.findViewById(R.id.vivo_zoom_wheel);
        if( wheel != null ) {
            float max_ratio = 8f;
            try {
                if( main.getPreview() != null )
                    max_ratio = Math.max(2f, main.getPreview().getMaxZoomRatio());
            }
            catch(Exception e) {
                // 相机没准备好就用 8x 兜底
            }
            wheel.setRange(1f, max_ratio);
            wheel.setListener(new ZoomWheel.Listener() {
                @Override
                public void onZoomRatio(float ratio) {
                    zoomToRatio(main, Math.round(ratio * 100f));
                }
            });
            wheel.setSelectedRatio(1f);
        }

        refreshMode(main);
    }

    /** 模式条各 tab：写 PhotoMode 并重建相机会话（不同模式的 burst/RAW/流配置不同） */
    private static void bindPhotoMode(final MainActivity main, int view_id, final String photo_mode) {
        View tab = main.findViewById(view_id);
        if( tab == null )
            return;
        tab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setPhotoMode(main, photo_mode);
            }
        });
    }

    private static void setPhotoMode(MainActivity main, String photo_mode) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);

        // FORK v6.2: 离开专业模式无条件回到全自动（ISO + 快门）。
        // v6.1 把这步挂在「面板是否展开」上，用户先把面板关掉就不触发，
        // 结果切到拍照/夜景还停在 ISO 320 + 1/80，表现为「自动亮度和快门没了」。现在不再依赖面板状态。
        if( main.getMainUI() != null && main.getMainUI().isExposureUIOpen() )
            main.getMainUI().toggleExposureUI();
        prefs.edit()
                .putString(PreferenceKeys.ISOPreferenceKey, "auto")
                .putLong(PreferenceKeys.ExposureTimePreferenceKey, net.sourceforge.opencamera.cameracontroller.CameraController.EXPOSURE_TIME_DEFAULT)
                .apply();

        prefs.edit().putString(PreferenceKeys.PhotoModePreferenceKey, photo_mode).apply();

        // FORK v6.1/v6.9: 多帧类模式（夜景/堆栈/全景/HDR）走 burst，19MP 档建不起 HIGH_RESOLUTION
        // 会话会回落成 16:9（表现为「切了 4:3 但预览是 16:9」）。这里不再硬写 5056x3792，
        // 而是按当前画幅比例挑该模式能用的最大尺寸：4:3 → 4000x3000，16:9 → 5504x3096，1:1 → 3792x3792。
        // 无条件调用：切回拍照/录像时也要恢复该比例的最大档（否则会停在夜景的小尺寸）。
        VivoPanel.applyPhotoAspect(main);

        // 从录像态切回拍照
        if( main.getPreview() != null && main.getPreview().isVideo() ) {
            main.clickedSwitchVideo(main.findViewById(R.id.take_photo));
        }
        try {
            main.getApplicationInterface().getDrawPreview().updateSettings(); // 模式被缓存，必须显式重读
        }
        catch(Exception e) {
            // 相机未就绪时忽略
        }
        main.updateForSettings(true, null, false, true);
        repaint(main);
    }

    /** 重建预览后 OpenCamera 还会再跑一次 layoutUI，把顶栏位置与沉浸模式覆盖掉
     *  （HDR 切换时表现为图标压到预览上、模式条全灰）。先盖一次，再延迟盖一次。 */
    private static void repaint(final MainActivity main) {
        setupProChips(main);
        applyLayout(main);
        refreshMode(main);
        // FORK v6.9: 切模式会换分辨率（夜景 4:3 是 3264x2448，不是 19MP），抽屉里的
        // 「画幅 · 多少万像素」「录像 · 多少」要立刻跟着变，否则会显示上一个模式的数字。
        VivoPanel.refreshPanel(main);
        final View decor = main.getWindow() == null ? null : main.getWindow().getDecorView();
        if( decor != null ) {
            decor.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if( main.getMainUI() != null )
                        main.getMainUI().setImmersiveMode(true);
                    setupProChips(main);
                    applyLayout(main);
                    refreshMode(main);
                    VivoPanel.refreshPanel(main);
                }
            }, 400);
        }
    }

    /** 专业面板里的「自动 / 手动」实际动作：改 ISO 并重建预览。 */
    private static void setExposureMode(final MainActivity main, String iso) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
        // 面板必须先关后开：setupExposureUI 只在 toggle 时重建，直接 updateForSettings 不会把
        boolean was_open = main.getMainUI() != null && main.getMainUI().isExposureUIOpen();
        if( was_open )
            main.getMainUI().toggleExposureUI();
        prefs.edit()
                .putString(PreferenceKeys.ISOPreferenceKey, iso)
                .putLong(PreferenceKeys.ExposureTimePreferenceKey, net.sourceforge.opencamera.cameracontroller.CameraController.EXPOSURE_TIME_DEFAULT)
                .apply();
        main.updateForSettings(true, null, false, true);
        repaint(main);
        // FORK v7.3: 切自动↔手动会重建相机。原来的写法是 updateForSettings 之后立刻
        // toggleExposureUI() 把面板重新打开，但那时 Preview.isPreviewStarting() 还是 true，
        // toggleExposureUI 里那条 open 分支直接跳过 —— 结果面板被关掉后再也打不开，
        // 表现就是点「手动」整个专业面板消失。改成等预览就绪后再补开，连试两次。
        final View decor_for_pro = main.getWindow() == null ? null : main.getWindow().getDecorView();
        if( decor_for_pro != null ) {
            final Runnable reopen = new Runnable() {
                @Override
                public void run() {
                    if( main.getMainUI() == null )
                        return;
                    if( main.getMainUI().isExposureUIOpen() ) {
                        View sc = main.findViewById(R.id.sliders_container);
                        if( sc != null )
                            sc.setVisibility(View.VISIBLE);
                        main.getMainUI().setupExposureUI();
                    }
                    else if( !main.getPreview().isPreviewStarting() ) {
                        main.getMainUI().toggleExposureUI();
                    }
                    setupProChips(main);
                }
            };
            decor_for_pro.postDelayed(reopen, 900);
            decor_for_pro.postDelayed(reopen, 1900);
        }
    }

    /** FORK v6.2: 专业面板顶部加「自动 | 手动」两个 chip。
     *  这是唯一改变曝光模式的入口：自动 = ISO auto + 快门 1/30（AE 全权接管），手动 = ISO 800 + 1/30 起调。
     *  v6.1 把「点专业就推 ISO 800」写死，用户一关面板就回不到 AE —— 现在改成显式开关。 */
    private static void setupProChips(final MainActivity main) {
        View sliders = main.findViewById(R.id.sliders_container);
        if( !(sliders instanceof LinearLayout) )
            return;
        LinearLayout group = (LinearLayout) sliders;
        if( group.findViewWithTag("vivo_pro_chips") != null ) {
            refreshProChips(main);
            return;
        }

        LinearLayout row = new LinearLayout(main);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setTag("vivo_pro_chips");

        TextView auto = makeChip(main, "自动");
        auto.setTag("vivo_chip_auto");
        auto.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setExposureMode(main, "auto");
            }
        });

        TextView manual = makeChip(main, "手动");
        manual.setTag("vivo_chip_manual");
        manual.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
                String iso = prefs.getString(PreferenceKeys.ISOPreferenceKey, "auto");
                setExposureMode(main, "auto".equals(iso) ? "800" : iso);
            }
        });

        row.addView(auto);
        row.addView(manual);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(main, 6);
        group.addView(row, 0, lp);

        refreshProChips(main);
    }

    private static TextView makeChip(MainActivity main, String text) {
        TextView tv = new TextView(main);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setGravity(android.view.Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(main, 30), 1f);
        lp.rightMargin = dp(main, 8);
        tv.setLayoutParams(lp);
        return tv;
    }

    private static void refreshProChips(MainActivity main) {
        View sliders = main.findViewById(R.id.sliders_container);
        if( !(sliders instanceof LinearLayout) )
            return;
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
        boolean manual_on = !"auto".equals(prefs.getString(PreferenceKeys.ISOPreferenceKey, "auto"));
        TextView auto_chip = findChip((LinearLayout) sliders, "vivo_chip_auto");
        TextView manual_chip = findChip((LinearLayout) sliders, "vivo_chip_manual");
        if( auto_chip != null ) {
            auto_chip.setBackgroundResource(manual_on ? R.drawable.vivo_chip_off : R.drawable.vivo_chip_on);
            auto_chip.setTextColor(manual_on ? 0xFFFFFFFF : 0xFF000000);
        }
        if( manual_chip != null ) {
            manual_chip.setBackgroundResource(manual_on ? R.drawable.vivo_chip_on : R.drawable.vivo_chip_off);
            manual_chip.setTextColor(manual_on ? 0xFF000000 : 0xFFFFFFFF);
        }
    }

    private static TextView findChip(LinearLayout group, String tag) {
        View row = group.findViewWithTag("vivo_pro_chips");
        if( !(row instanceof LinearLayout) )
            return null;
        View chip = ((LinearLayout) row).findViewWithTag(tag);
        return chip instanceof TextView ? (TextView) chip : null;
    }

    /** 把「倍率」映射成 OpenCamera 的变焦档位序号：zoomTo() 收的是 index，不是倍率 */
    private static void zoomToRatio(MainActivity main, int ratio_percent) {
        if( main.getPreview() == null )
            return;
        int best_index = 0;
        float best_diff = Float.MAX_VALUE;
        final float target = ratio_percent / 100.0f;
        try {
            int max = main.getPreview().getMaxZoom();
            for( int i = 0; i <= max; i++ ) {
                float ratio = main.getPreview().getZoomRatio(i); // 1.0f = 1.0x
                float diff = Math.abs(ratio - target);
                if( diff < best_diff ) {
                    best_diff = diff;
                    best_index = i;
                }
            }
            main.getPreview().zoomTo(best_index, true, false); // 拖动时不要过渡动画，否则跟不上手
        }
        catch(Exception e) {
            // 相机没准备好就忽略
        }
    }

    /** 从当前变焦倍率回同步轮盘的选中档位（捏合缩放后也能跟上） */
    private static void syncZoomWheel(MainActivity main) {
        ZoomWheel wheel = main.findViewById(R.id.vivo_zoom_wheel);
        if( wheel != null && main.getPreview() != null ) {
            try {
                wheel.setSelectedRatio(main.getPreview().getZoomRatio());
            }
            catch(Exception e) {
                // 相机没准备好就忽略
            }
        }
    }

    /** 模式条：选中的加黄色圆角框，快门跟着切图标 */
    public static void refreshMode(MainActivity main) {
        boolean is_video = main.getPreview() != null && main.getPreview().isVideo();
        String photo_mode = MODE_STD;
        try {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
            photo_mode = prefs.getString(PreferenceKeys.PhotoModePreferenceKey, MODE_STD);
        }
        catch(Exception e) {
            // 保持默认
        }

        setTab(main, R.id.vivo_mode_photo, !is_video && (MODE_STD.equals(photo_mode) || MODE_HDR.equals(photo_mode)));
        setTab(main, R.id.vivo_mode_night, !is_video && MODE_NIGHT.equals(photo_mode));
        setTab(main, R.id.vivo_mode_video, is_video);
        setTab(main, R.id.vivo_mode_pano, !is_video && MODE_PANO.equals(photo_mode));
        setTab(main, R.id.vivo_mode_stack, !is_video && MODE_STACK.equals(photo_mode));

        // 顶部画幅快捷：只在非 4:3 时点亮（点一下在 4:3 / 16:9 / 1:1 之间循环）

        TextView pro_tab = main.findViewById(R.id.vivo_mode_pro);
        if( pro_tab != null ) {
            // 专业是「面板展开态」，不占 PhotoMode，只在面板打开时点亮
            boolean pro_open = false;
            try {
                pro_open = main.getMainUI() != null && main.getMainUI().isExposureUIOpen();
            }
            catch(Exception e) {
                // 忽略
            }
            pro_tab.setTextColor(pro_open ? COLOR_SELECTED : COLOR_UNSELECTED);
            pro_tab.setBackgroundResource(pro_open ? R.drawable.vivo_mode_bg : 0);
        }

        // 顶部画幅快捷：显示当前档（4:3 / 16:9 / 1:1），点一下循环切换
        TextView aspect_button = main.findViewById(R.id.vivo_hdr);
        if( aspect_button != null ) {
            String resolution = ASPECT_VALUES[0];
            try {
                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
                resolution = prefs.getString(resolutionKey(main), ASPECT_VALUES[0]);
            }
            catch(Exception e) {
                // 保持默认
            }
            int index = 0;
            for(int i = 0; i < ASPECT_VALUES.length; i++) {
                if( ASPECT_VALUES[i].equals(resolution) ) {
                    index = i;
                    break;
                }
            }
            aspect_button.setText(ASPECT_SHORT[index]);
            aspect_button.setTextColor(index == 0 ? COLOR_UNSELECTED : COLOR_SELECTED);
            aspect_button.setBackgroundResource(index == 0 ? 0 : R.drawable.vivo_mode_bg);
        }

        syncZoomWheel(main);

        View shutter = main.findViewById(R.id.take_photo);
        if( shutter instanceof ImageButton ) {
            ((ImageButton) shutter).setImageResource(
                    is_video ? R.drawable.vivo_shutter_video : R.drawable.vivo_shutter_photo);
        }
    }

    private static void setTab(MainActivity main, int view_id, boolean selected) {
        View v = main.findViewById(view_id);
        if( !(v instanceof TextView) )
            return;
        TextView tv = (TextView) v;
        tv.setTextColor(selected ? COLOR_SELECTED : COLOR_UNSELECTED);
        tv.setBackgroundResource(selected ? R.drawable.vivo_mode_bg : 0);
    }

    /** 在 MainUI.layoutUI() 末尾调用：按 iQOO 的坐标重排底部主行与顶部图标 */
    public static void applyLayout(MainActivity main) {
        View shutter = main.findViewById(R.id.take_photo);
        View gallery = main.findViewById(R.id.gallery);
        View switch_camera = main.findViewById(R.id.switch_camera);
        View settings = main.findViewById(R.id.settings);
        View popup = main.findViewById(R.id.popup);
        View flash = main.findViewById(R.id.cycle_flash);

        // 兜底：OpenCamera 的 layoutUI() 在从相册/设置返回后会把右上「录像」胶囊设回可见，
        // setImmersiveMode 那两处 GONE 有时序保护不到，这里每次排布都再压一次。
        View switch_video = main.findViewById(R.id.switch_video);
        if( switch_video != null ) {
            switch_video.setVisibility(View.GONE);
            // OpenCamera 在 layoutUI / setImmersiveMode(false) 里会把它设回 VISIBLE，
            // 这里挂一次性监听：一露头就压回去，不必依赖调用时序。
            if( switch_video.getTag() == null ) {
                switch_video.setTag("vivo_switch_video_guarded");
                switch_video.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                    @Override
                    public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                               int oldLeft, int oldTop, int oldRight, int oldBottom) {
                        if( v.getVisibility() == View.VISIBLE )
                            v.setVisibility(View.GONE);
                    }
                });
            }
        }

        // 顶栏垂直位置跟随预览上边距：4:3 时黑边 120dp（图标居中 34dp），16:9 时黑边只有 40dp，
        // 图标必须整体上移，否则会压在取景画面上（ISO 字样也在那儿，会互相盖）。
        // FORK v6.11: 横屏时两个抽屉收进屏幕左侧的竖屏区域（宽 = 屏高那一块），整体等比缩到放得下，
        // chip 仍按竖屏的三列横排，不再铺满整屏、不再互相压盖
        // FORK v6.11: 横持时两个抽屉跟着画面一起转 90°（用户横着手持时看抽屉是正的），
        // 竖持时复位。位置/缩放都在 post 里按面板实际宽高现算，避免不同画幅下算错。
        final int land_mode = Preview.vivo_preview_landscape;
        int[] panel_ids = { R.id.vivo_panel, R.id.vivo_panel_left };
        for(int pid : panel_ids) {
            final View panel = main.findViewById(pid);
            if( panel == null )
                continue;
            ViewGroup.LayoutParams lp = panel.getLayoutParams();
            if( lp == null )
                continue;
            if( land_mode != 0 ) {
                lp.width = dp(main, 272);
                if( lp instanceof RelativeLayout.LayoutParams ) {
                    RelativeLayout.LayoutParams rlp = (RelativeLayout.LayoutParams)lp;
                    rlp.topMargin = 0;
                    rlp.leftMargin = 0;
                    rlp.rightMargin = 0;
                }
                final float rot = (land_mode == 1) ? 90f : -90f;
                panel.setLayoutParams(lp);
                panel.setPivotX(0);
                panel.setPivotY(0);
                panel.setRotation(rot);
                panel.animate().cancel();
                panel.post(new Runnable() {
                    @Override
                    public void run() {
                        int w = panel.getWidth();
                        int h = panel.getHeight();
                        if( w <= 0 || h <= 0 )
                            return;
                        int screen_w = main.getResources().getDisplayMetrics().widthPixels;
                        // 坑：App 锁 PORTRAIT 时 getDisplayMetrics() 仍可能给出 2160（物理屏的另一个方向），
                        // 用父容器的实际宽度才准，否则面板会被推到屏幕外（x=1080~2160），看起来就是"面板没开"。
                        View parent_v = (panel.getParent() instanceof View) ? (View)panel.getParent() : null;
                        if( parent_v != null && parent_v.getWidth() > 0 )
                            screen_w = parent_v.getWidth();
                        int screen_h = main.getResources().getDisplayMetrics().heightPixels;
                        if( parent_v != null && parent_v.getHeight() > 0 )
                            screen_h = Math.max(screen_h, parent_v.getHeight());
                        // 用户要求：不缩小，整块面板向右顶出去，右边贴屏幕右边缘，左边这段空出来。
                        // 同时整体下移，让出顶栏（三点/齿轮），否则面板盖住三点就没地方点关了。
                        // 面板转 90° 后横向跨度 = 面板高度（约 1200px）> 屏宽 1080，原尺寸必裁掉一列控件，
                        // 所以按"刚好铺满屏宽"收一点点（约 0.9），字几乎不变小，控件一个都不裁。
                        float s = Math.min(1f, (float)screen_w / Math.max(1, h));
                        panel.setScaleX(s);
                        panel.setScaleY(s);
                        float right = screen_w;              // 右边缘贴屏幕右边，超出部分自然裁掉
                        float top_off = dp(main, 80);        // 顶栏 102~222px，从 80dp(≈240px) 起，顶栏全露
                        if( rot > 0 ) {
                            // 顺时针 90°：内容落在 x∈[right-h, right]、y∈[top_off, top_off+w]
                            panel.setTranslationX(right);
                            panel.setTranslationY(top_off);
                        }
                        else {
                            // 逆时针 90°：内容落在 x∈[right-h, right]、y∈[top_off, top_off+w]
                            panel.setTranslationX(right - s * h);
                            panel.setTranslationY(top_off + s * w);
                        }
                    }
                });
            }
            else {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                if( lp instanceof RelativeLayout.LayoutParams ) {
                    RelativeLayout.LayoutParams rlp = (RelativeLayout.LayoutParams)lp;
                    rlp.topMargin = dp(main, 96);
                    rlp.leftMargin = dp(main, 12);
                    rlp.rightMargin = dp(main, 12);
                }
                panel.setLayoutParams(lp);
                panel.setRotation(0f);
                panel.setScaleX(1f);
                panel.setScaleY(1f);
                panel.setTranslationX(0f);
                panel.setTranslationY(0f);
            }
        }

        int top_pad = dp(main, 34);
        View preview_view = main.findViewById(R.id.preview);
        if( preview_view != null && preview_view.getTop() > 0 ) {
            int fitted = (preview_view.getTop() - dp(main, 40)) / 2;
            top_pad = Math.max(dp(main, 8), Math.min(top_pad, fitted));
        }
        // 预览框大小随画幅/录像比例变化（4:3 → 16:9 时上下黑边从 120dp 掉到 40dp），
        // 切换后 OpenCamera 不会再叫我们，这里挂一次 layout 监听，黑边一变就把顶栏位置重算。
        if( preview_view != null && preview_view != watched_preview ) {
            watched_preview = preview_view;
            preview_view.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                           int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    if( top != oldTop )
                        applyLayout(main);
                }
            });
        }

        if( shutter != null ) {
            RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(dp(main, 76), dp(main, 76));
            lp.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
            lp.addRule(RelativeLayout.CENTER_HORIZONTAL);
            lp.bottomMargin = dp(main, 20);
            shutter.setLayoutParams(lp);
            shutter.setVisibility(View.VISIBLE);
        }
        if( gallery != null ) {
            RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(dp(main, 44), dp(main, 44));
            lp.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
            lp.addRule(RelativeLayout.ALIGN_PARENT_LEFT);
            lp.leftMargin = dp(main, 30);
            lp.bottomMargin = dp(main, 36);
            gallery.setLayoutParams(lp);
            gallery.setVisibility(View.VISIBLE);
            if( gallery instanceof android.widget.ImageView )
                ((android.widget.ImageView) gallery).setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            // 相册缩略图圆角（vivo 风格），用 outline 裁剪，不受 background 被刷新的影响
            final float thumb_radius = dp(main, 10);
            gallery.setClipToOutline(true);
            gallery.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override
                public void getOutline(View v, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), thumb_radius);
                }
            });
        }
        if( switch_camera != null ) {
            RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(dp(main, 44), dp(main, 44));
            lp.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
            lp.addRule(RelativeLayout.ALIGN_PARENT_RIGHT);
            lp.rightMargin = dp(main, 30);
            lp.bottomMargin = dp(main, 36);
            switch_camera.setLayoutParams(lp);
            switch_camera.setVisibility(View.VISIBLE);
        }
        // 顶部：闪光（左）· 更多（中左）· 设置（右），一律 40dp、中心距顶 54dp
        if( flash != null ) {
            RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(dp(main, 40), dp(main, 40));
            lp.addRule(RelativeLayout.ALIGN_PARENT_TOP);
            lp.addRule(RelativeLayout.ALIGN_PARENT_LEFT);
            lp.leftMargin = dp(main, 12);
            lp.topMargin = top_pad;
            flash.setLayoutParams(lp);
            flash.setVisibility(View.VISIBLE);
        }
        // 顶部四图标：闪光(中心 32dp) · HDR(130dp) · 更多(229dp) · 设置(328dp)，对齐 iQOO 的测距
        View hdr_button = main.findViewById(R.id.vivo_hdr);
        if( hdr_button != null ) {
            RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(dp(main, 52), dp(main, 40));
            lp.addRule(RelativeLayout.ALIGN_PARENT_TOP);
            lp.addRule(RelativeLayout.ALIGN_PARENT_LEFT);
            lp.leftMargin = dp(main, 105);
            lp.topMargin = top_pad;
            hdr_button.setLayoutParams(lp);
            hdr_button.setVisibility(View.VISIBLE);
        }
        if( popup != null ) {
            RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(dp(main, 40), dp(main, 40));
            lp.addRule(RelativeLayout.ALIGN_PARENT_TOP);
            lp.addRule(RelativeLayout.ALIGN_PARENT_LEFT);
            lp.leftMargin = dp(main, 209);
            lp.topMargin = top_pad;
            popup.setLayoutParams(lp);
            popup.setVisibility(View.VISIBLE);
        }
        if( settings != null ) {
            RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(dp(main, 40), dp(main, 40));
            lp.addRule(RelativeLayout.ALIGN_PARENT_TOP);
            lp.addRule(RelativeLayout.ALIGN_PARENT_RIGHT);
            lp.topMargin = top_pad;
            lp.rightMargin = dp(main, 12);
            settings.setLayoutParams(lp);
            settings.setVisibility(View.VISIBLE);
        }

        // 专业模式面板（原生 sliders_container）挪到底部：原位置在屏幕正中，会压住取景
        View sliders = main.findViewById(R.id.sliders_container);
        if( sliders != null ) {
            RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(
                    RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.WRAP_CONTENT);
            lp.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
            lp.leftMargin = dp(main, 12);
            lp.rightMargin = dp(main, 12);
            lp.bottomMargin = dp(main, 292);
            sliders.setLayoutParams(lp);
        }

        // 主界面上不显示的（v6.0 起 switch_video / exposure 由模式条与顶部读数替代）
        int[] hidden = new int[] {
                R.id.switch_video, R.id.switch_multi_camera,
                R.id.exposure, R.id.exposure_lock, R.id.white_balance_lock,
                R.id.cycle_raw, R.id.text_stamp, R.id.stamp,
                R.id.focus_peaking, R.id.auto_level,
                R.id.face_detection, R.id.audio_control,
                R.id.cycle_lock_orientation, R.id.preview_shots,
                R.id.kraken_icon, R.id.store_location,
                // v6.1: ISO 快捷按钮行在 360dp 宽下会从左边溢出（AUTO/M 被裁），专业面板只留两条滑块
                R.id.iso_container
        };
        for( int id : hidden ) {
            View v = main.findViewById(id);
            if( v != null )
                v.setVisibility(View.GONE);
        }

        refreshMode(main);
    }
}
