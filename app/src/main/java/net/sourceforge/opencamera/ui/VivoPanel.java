package net.sourceforge.opencamera.ui;

import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.view.View;
import android.widget.TextView;

import net.sourceforge.opencamera.MainActivity;
import net.sourceforge.opencamera.PreferenceKeys;
import net.sourceforge.opencamera.R;

import java.util.List;

/** === FORK PATCH: iQOO 式顶部参数抽屉 ===
 *  iQOO 顶部齿轮点开是一个抽屉：画幅、定时、构图线、时间水印、更多设置。
 *  这里在 OpenCamera 上复刻同样的入口和布局，项映射到 OpenCamera 自己的 preference：
 *    画幅   → camera_resolution_<cam>（v6.0 起可切：4:3 5056x3792 / 16:9 5504x3096 / 1:1 3792x3792）
 *    定时   → preference_timer（**秒**，不是毫秒）
 *    构图线 → preference_grid（关/九宫格/十字/对角线）
 *    水印   → preference_stamp + preference_show_stamp
 *  画幅三档都是 SO-05K 的 HAL 真实接受的尺寸（HighResolutionOutputs），不是软裁切。
 */
public class VivoPanel {

    // === FORK v6.9：画幅改成「比例」语义 ===
    // 以前 chip 直接写死一个尺寸，夜景/HDR 因为 19MP 不被 burst 接受而回落 16:9，
    // 表现为「切了 4:3 但不跟随」。现在存的是比例索引（vivo_aspect），
    // 真正写进 camera_resolution_0 的尺寸由「比例 + 当前模式上限」现算：
    //   拍照/普通 → 该比例里最大的档；夜景/HDR/堆栈/全景（burst 类）→ 该比例里 ≤18MP 的最大档。
    // 下表是真机 supported picture sizes 全 12 档（已按面积降序）。
    // 每组第二列起是「夜景/HDR/堆栈/全景」能用（HAL 报 supports_burst=true）的档：
    //   4:3 → 3264x2448（4000x3000 虽然 12MP，但 HAL 标了不曝光）
    //   16:9 → 3840x2160（5504 / 4608 都不曝光）
    //   1:1  → 一个都没有，夜景下 1:1 无解，只能让系统回落
    private static final String ASPECT_PREF = "vivo_aspect"; // 0=4:3  1=16:9  2=1:1
    private static final String[] ASPECT_NAMES = { "4:3", "16:9", "1:1" };
    private static final String[][] PHOTO_SIZES = {
            { "5056 3792", "4000 3000", "3264 2448", "2048 1536" },              // 4:3
            { "5504 3096", "4608 2592", "3840 2160", "1920 1080", "1280 720" }, // 16:9
            { "3792 3792", "3000 3000" }                                        // 1:1
    };
    private static final String[][] PHOTO_SIZES_BURST = {
            { "3264 2448", "2048 1536" },                        // 4:3
            { "3840 2160", "1920 1080", "1280 720" },            // 16:9
            { }                                                  // 1:1：没有能连拍的档
    };
    private static final int[] ASPECT_IDS = { R.id.vivo_aspect_43, R.id.vivo_aspect_169, R.id.vivo_aspect_11 };

    // 构图线循环：关 → 九宫格 → 十字 → 对角线
    private static final String[] GRID_VALUES = {
            "preference_grid_none", "preference_grid_3x3", "preference_grid_crosshair", "preference_grid_diagonals" };
    private static final String[] GRID_LABELS = { "构图线", "九宫格", "十字", "对角线" };

    // 录像：三档「档位」保持不变，但每档的实际尺寸按画幅走。
    // 真机 supported video quality 里 4:3 和 1:1 都有档（4:3 最高 2048x1536），
    // 之前 UI 只挂 16:9 三档，才显得「录像不能切画幅」。
    private static final String[][] VIDEO_DIMS_BY_ASPECT = {
            { "2048x1536", "1440x1080", "960x720" },   // 4:3：高/中/低
            { "3840x2160", "1920x1080", "1280x720" },  // 16:9
            { "720x720", "720x720", "720x720" }        // 1:1：只有一档
    };
    private static final String[] VIDEO_LABELS = { "4K", "1080p", "720p" };
    private static final int[] VIDEO_IDS = { R.id.vivo_video_4k, R.id.vivo_video_1080, R.id.vivo_video_720 };
    private static final int[] VIDEO_AUDIO_IDS = { R.id.vivo_video_audio_on, R.id.vivo_video_audio_off };

    // 快门方式三档互斥（OpenCamera 里其实是三个独立键，这里映射成互斥组合）
    private static final int[] SHUTTER_IDS = { R.id.vivo_shutter_touch, R.id.vivo_shutter_volume, R.id.vivo_shutter_voice };
    private static final String[] SHUTTER_LABELS = { "触屏", "无", "声控" };
    private static final String VOLUME_TAKE_PHOTO = "volume_take_photo";
    private static final String VOLUME_OFF = "volume_really_nothing";
    private static final String AUDIO_NONE = "none";
    private static final String AUDIO_NOISE = "noise";
    private static final String TOUCH_SINGLE = "single";
    private static final String TOUCH_NONE = "none";

    // === FORK v6.10：音量键功能四档 ===
    // 前三个是 OpenCamera 原生值；volume_exposure_time 是我们自己加的（MainUI.onKeyDown 里处理），
    // 原生只有曝光补偿(EV)/ISO，没有直接调快门速度的档。
    private static final int[] VOLKEY_IDS = { R.id.vivo_volkey_photo, R.id.vivo_volkey_zoom,
            R.id.vivo_volkey_exposure, R.id.vivo_volkey_shutter };
    private static final String[] VOLKEY_VALUES = { "volume_take_photo", "volume_zoom",
            "volume_exposure", "volume_exposure_time" };
    private static final String[] VOLKEY_LABELS = { "拍照", "缩放", "曝光", "快门" };

    // 专业工具（RAW 已去掉：本机 HAL 没有 RAW_SENSOR 输出，开了也拍不出 DNG）
    private static final String PRO_PEAK = "peak";
    private static final String PRO_HIST = "hist";

    // === FORK v7.4：峰值对焦颜色 ===
    // OpenCamera 的 preference_focus_peaking_color 存的就是 hex 字符串（复用 angle_highlight 那套值），
    // 改完要让 DrawPreview.updateSettings() 重读，否则要等下次重建预览才生效。
    private static final String[] PEAK_COLORS = { "#ffffff", "#f44336", "#14e715", "#2196f3", "#ffeb3b" };
    private static final String[] PEAK_COLOR_LABELS = { "白", "红", "绿", "蓝", "黄" };
    private static final String AUDIO_SENS_KEY = "preference_audio_noise_control_sensitivity";
    private static final int AUDIO_SENS_MIN = -3;
    private static final int AUDIO_SENS_MAX = 3;

    // 水平仪（自定义键，OpenCamera 原生没有这一项）
    private static final String LEVEL_KEY = "vivo_level_enabled";
    // FORK v6.18: 前置镜像（原生 ListPreference：no / photo）
    private static final String MIRROR_KEY = "preference_front_camera_mirror";
    // 快门音（原生 SwitchPreference）
    private static final String SND_KEY = "preference_shutter_sound";

    // FORK v6.18: 统一收起两个抽屉 + 遮罩
    static void hideAll(MainActivity main) {
        View p = main.findViewById(R.id.vivo_panel);
        if( p != null )
            p.setVisibility(View.GONE);
        View pl = main.findViewById(R.id.vivo_panel_left);
        if( pl != null )
            pl.setVisibility(View.GONE);
        View d = main.findViewById(R.id.vivo_dismiss);
        if( d != null )
            d.setVisibility(View.GONE);
    }

    public static void setup(final MainActivity main) {
        final View panel = main.findViewById(R.id.vivo_panel);
        if( panel == null )
            return;
        // v6.6: 左抽屉（画幅 / 录像 / 录音），入口是顶栏左二那个画幅图标
        final View panel_left = main.findViewById(R.id.vivo_panel_left);
        // v6.18: 抽屉外透明遮罩，点空白处关抽屉
        final View dismiss = main.findViewById(R.id.vivo_dismiss);
        if( dismiss != null ) {
            dismiss.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    hideAll(main);
                }
            });
        }

        // 入口一：顶部「更多」三点图标 → 右抽屉（快门 / 定时 / 构图线·水印·更多）
        final View popup = main.findViewById(R.id.popup);
        if( popup != null ) {
            popup.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if( panel.getVisibility() == View.VISIBLE ) {
                        hideAll(main);
                    }
                    else {
                        if( panel_left != null )
                            panel_left.setVisibility(View.GONE);
                        refresh(main);
                        panel.setVisibility(View.VISIBLE);
                        if( dismiss != null )
                            dismiss.setVisibility(View.VISIBLE);
                        // FORK v6.18: 横持时面板的 rotation/translation 在 GONE 状态下算不出来（宽高为 0），
                        // 显示后必须重排一次，否则面板转过 90° 跑到屏幕左侧外面，看起来就是"点了没反应"
                        panel.post(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    VivoBar.applyLayout(main);
                                }
                                catch(Exception e) {
                                }
                            }
                        });
                    }
                }
            });
        }

        // 入口二：顶部「画幅」图标 → 左抽屉。原来点一下循环切 4:3/16:9/1:1，
        // v6.6 改成抽屉（与「更多」同形态），画幅/录像/录音都收进来。
        final View aspect_button = main.findViewById(R.id.vivo_hdr);
        if( aspect_button != null && panel_left != null ) {
            aspect_button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if( panel_left.getVisibility() == View.VISIBLE ) {
                        hideAll(main);
                    }
                    else {
                        panel.setVisibility(View.GONE);
                        refresh(main);
                        panel_left.setVisibility(View.VISIBLE);
                        if( dismiss != null )
                            dismiss.setVisibility(View.VISIBLE);
                        panel_left.post(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    VivoBar.applyLayout(main);
                                }
                                catch(Exception e) {
                                }
                            }
                        });
                    }
                }
            });
        }

        for(int i = 0; i < ASPECT_IDS.length; i++) {
            final int aspect = i;
            View chip_view = main.findViewById(ASPECT_IDS[i]);
            if( chip_view != null ) {
                chip_view.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
                        prefs.edit().putInt(ASPECT_PREF, aspect).apply();
                        applyPhotoAspect(main);           // 按比例 + 当前模式挑实际尺寸
                        applyVideoQuality(main, -1);      // 录像档位跟着比例换算（-1 = 保持当前档位）
                        // 换分辨率必须重建相机会话（预览流、picture size、burst 能力全变）
                        main.updateForSettings(true, null, false, true);
                        VivoBar.applyLayout(main);
                        refresh(main);
                    }
                });
            }
        }

        // 录像档位：高/中/低。实际尺寸由当前画幅决定（4K/1080p/720p 只是「档位」标签）
        for(int i = 0; i < VIDEO_IDS.length; i++) {
            final int level = i;
            View chip_view = main.findViewById(VIDEO_IDS[i]);
            if( chip_view != null ) {
                chip_view.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if( !applyVideoQuality(main, level) )
                            return; // 这台机器在当前画幅下没有该档
                        main.updateForSettings(true, null, false, true); // 录像画质要重建会话才生效
                        VivoBar.applyLayout(main);
                        refresh(main);
                    }
                });
            }
        }

        // 录音开关
        for(int i = 0; i < VIDEO_AUDIO_IDS.length; i++) {
            final boolean enable = (i == 0);
            View chip_view = main.findViewById(VIDEO_AUDIO_IDS[i]);
            if( chip_view != null ) {
                chip_view.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
                        prefs.edit().putBoolean(PreferenceKeys.RecordAudioPreferenceKey, enable).apply();
                        apply(main);
                        refresh(main);
                    }
                });
            }
        }

        // 快捷快门：三档 触屏 / 无 / 声控（v6.11：音量键那一档挪走，音量键统一由下面的「音量键」设置管）
        for(int i = 0; i < SHUTTER_IDS.length; i++) {
            final int mode = i;
            View chip_view = main.findViewById(SHUTTER_IDS[i]);
            if( chip_view != null ) {
                chip_view.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
                        prefs.edit()
                                .putString(PreferenceKeys.TouchCapturePreferenceKey, mode == 0 ? TOUCH_SINGLE : TOUCH_NONE)
                                .putString(PreferenceKeys.AudioControlPreferenceKey, mode == 2 ? AUDIO_NOISE : AUDIO_NONE)
                                .apply();
                        apply(main);
                        refresh(main);
                    }
                });
            }
        }

        // 音量键功能四档（v6.10）：选非「拍照」时把快门方式回到触屏，避免一键两用
        for(int i = 0; i < VOLKEY_IDS.length; i++) {
            final int vol_mode = i;
            View chip_view = main.findViewById(VOLKEY_IDS[i]);
            if( chip_view != null ) {
                chip_view.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
                        // v6.11：音量键只管自己，不再去改「快捷快门」，两组各设各的
                        prefs.edit()
                                .putString(PreferenceKeys.VolumeKeysPreferenceKey, VOLKEY_VALUES[vol_mode])
                                .apply();
                        apply(main);
                        refresh(main);
                    }
                });
            }
        }

        bindTimer(main, R.id.vivo_timer_0, 0);        bindTimer(main, R.id.vivo_timer_3, 3);
        bindTimer(main, R.id.vivo_timer_5, 5);
        bindTimer(main, R.id.vivo_timer_10, 10);

        View grid = main.findViewById(R.id.vivo_tool_grid);
        if( grid != null ) {
            grid.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
                    String current = prefs.getString(PreferenceKeys.ShowGridPreferenceKey, "preference_grid_none");
                    int index = 0;
                    for(int i = 0; i < GRID_VALUES.length; i++) {
                        if( GRID_VALUES[i].equals(current) ) {
                            index = i;
                            break;
                        }
                    }
                    index = (index + 1) % GRID_VALUES.length;
                    prefs.edit().putString(PreferenceKeys.ShowGridPreferenceKey, GRID_VALUES[index]).apply();
                    apply(main);
                    refresh(main);
                }
            });
        }

        View stamp = main.findViewById(R.id.vivo_tool_stamp);
        if( stamp != null ) {
            stamp.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
                    // preference_show_stamp 是 boolean（预览是否画水印），preference_stamp 是 string（是否烧进照片）
                    boolean on = prefs.getBoolean(PreferenceKeys.ShowStampPreferenceKey, false);
                    prefs.edit()
                            .putString(PreferenceKeys.StampPreferenceKey, on ? "preference_stamp_no" : "preference_stamp_yes")
                            .putBoolean(PreferenceKeys.ShowStampPreferenceKey, !on)
                            .apply();
                    apply(main);
                    refresh(main);
                }
            });
        }

        View more = main.findViewById(R.id.vivo_tool_more);
        if( more != null ) {
            more.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    hideAll(main);
                    main.openSettings();
                }
            });
        }

        // FORK v6.6: 专业工具三行（RAW / 峰值 / 直方图）直接排在同一页，不做分页
        bindProToggle(main, R.id.vivo_pro_peak_off, R.id.vivo_pro_peak_on, PRO_PEAK);
        bindProToggle(main, R.id.vivo_pro_hist_off, R.id.vivo_pro_hist_on, PRO_HIST);

        // FORK v6.18: 前置镜像 关/开
        bindStringChip(main, R.id.vivo_mirror_off, MIRROR_KEY, "preference_front_camera_mirror_no");
        bindStringChip(main, R.id.vivo_mirror_on, MIRROR_KEY, "preference_front_camera_mirror_photo");

        // FORK v7.4: 峰值颜色 —— 单个 chip 循环 白→红→绿→蓝→黄
        View peak_color = main.findViewById(R.id.vivo_pro_peak_color);
        if( peak_color != null ) {
            peak_color.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
                    String cur = prefs.getString(PreferenceKeys.FocusPeakingColorPreferenceKey, "#ffffff");
                    int idx = 0;
                    for(int i = 0; i < PEAK_COLORS.length; i++) {
                        if( PEAK_COLORS[i].equalsIgnoreCase(cur) ) {
                            idx = i;
                            break;
                        }
                    }
                    idx = (idx + 1) % PEAK_COLORS.length;
                    prefs.edit().putString(PreferenceKeys.FocusPeakingColorPreferenceKey, PEAK_COLORS[idx]).apply();
                    // 颜色是 DrawPreview 缓存的字段，必须显式重读
                    try {
                        main.getApplicationInterface().getDrawPreview().updateSettings();
                    }
                    catch(Exception e) {
                        // 相机未就绪
                    }
                    refresh(main);
                }
            });
        }

        // FORK v7.4: 声控灵敏度 —— 单个 chip 循环 -3..3（对应原生 7 档）
        View audio_sens = main.findViewById(R.id.vivo_shutter_sens);
        if( audio_sens != null ) {
            audio_sens.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
                    String cur = prefs.getString(AUDIO_SENS_KEY, "0");
                    int value;
                    try {
                        value = Integer.parseInt(cur.trim());
                    }
                    catch(NumberFormatException e) {
                        value = 0;
                    }
                    value++;
                    if( value > AUDIO_SENS_MAX )
                        value = AUDIO_SENS_MIN;
                    prefs.edit().putString(AUDIO_SENS_KEY, "" + value).apply();
                    // 灵敏度只在 startAudioListener() 里读一次，改完得把监听重挂一遍
                    if( AUDIO_NOISE.equals(prefs.getString(PreferenceKeys.AudioControlPreferenceKey, "none")) ) {
                        try {
                            main.freeAudioListener(false);
                            main.startAudioListener();
                        }
                        catch(Exception e) {
                            // 权限未给等情况，忽略
                        }
                    }
                    refresh(main);
                }
            });
        }

        // FORK v6.18: 快门音 关/开
        bindBoolChip(main, R.id.vivo_snd_off, SND_KEY, false);
        bindBoolChip(main, R.id.vivo_snd_on, SND_KEY, true);
        // 连拍 / 连拍间隔不在抽屉里做：抽屉已经把横持时的可视区占满（再塞两行会被裁到屏外），
        // 这两项走「更多设置」→ 照片设置，原生 ListPreference 就在那儿，功能完全一致。

        // 水平仪开关（View 的显隐由 refresh 统一处理，启动时也会恢复上次状态）
        View level_off = main.findViewById(R.id.vivo_level_off);
        if( level_off != null ) {
            level_off.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
                    prefs.edit().putBoolean(LEVEL_KEY, false).apply();
                    refresh(main);
                }
            });
        }
        View level_on = main.findViewById(R.id.vivo_level_on);
        if( level_on != null ) {
            level_on.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
                    prefs.edit().putBoolean(LEVEL_KEY, true).apply();
                    refresh(main);
                }
            });
        }

        // FORK v6.9: 启动时按「比例 + 当前模式」校正一次分辨率。
        // 覆盖两种历史脏状态：v6.8 停在夜景退出（尺寸写着 5056x3792，夜景用不了）、
        // 以及老版本没存 vivo_aspect（这里会从尺寸反推后补上）。
        applyPhotoAspect(main);

        refresh(main);
    }

    /** 专业工具的开关项：RAW 是 ListPreference（preference_raw_no/yes），另两个是 boolean */
    private static void bindProToggle(final MainActivity main, int off_id, int on_id, final String kind) {
        View off = main.findViewById(off_id);
        View on = main.findViewById(on_id);
        if( off != null ) {
            off.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    setProValue(main, kind, false);
                }
            });
        }
        if( on != null ) {
            on.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    setProValue(main, kind, true);
                }
            });
        }
    }

    private static void setProValue(MainActivity main, String kind, boolean on) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
        SharedPreferences.Editor editor = prefs.edit();
        if( PRO_PEAK.equals(kind) ) {

            // 也是 String：preference_focus_peaking_off / _on（不是 boolean）
            editor.putString(PreferenceKeys.FocusPeakingPreferenceKey,
                    on ? "preference_focus_peaking_on" : "preference_focus_peaking_off");
        }
        else if( PRO_HIST.equals(kind) ) {
            // String 四档：off / rgb / luminance / value，这里只做 关 / RGB
            editor.putString(PreferenceKeys.HistogramPreferenceKey,
                    on ? "preference_histogram_rgb" : "preference_histogram_off");
        }
        editor.apply();
        apply(main);
        refresh(main);
    }

    /** 当前相机的分辨率 pref 键（主摄 0 / 前摄 1 各有自己的）
     *  注意：不要用 PreferenceKeys.getResolutionPreferenceKey(id, "") —— 它对空 physical 会拼出 "camera_resolution_0_"
     *  （多一个下划线），而 App 真正读的是 "camera_resolution_0"，写错键会表现为「点了画幅但分辨率没变」。 */
    private static String resolutionKey(MainActivity main) {
        int camera_id = 0;
        try {
            camera_id = main.getPreview().getCameraId();
        }
        catch(Exception e) {
            // 未就绪时按主摄算
        }
        return "camera_resolution_" + camera_id;
    }

    /** 录像画质 pref 键：主摄是 video_quality_0，前摄 video_quality_1（与 PreferenceKeys 的拼法一致） */
    private static String videoQualityKey(MainActivity main) {
        int camera_id = 0;
        try {
            camera_id = main.getPreview().getCameraId();
        }
        catch(Exception e) {
            // 未就绪时按主摄算
        }
        return "video_quality_" + camera_id;
    }

    /** 当前选中的画幅比例：0=4:3  1=16:9  2=1:1 */
    static int aspectIndex(MainActivity main) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
        int aspect = prefs.getInt(ASPECT_PREF, -1);
        if( aspect >= 0 && aspect < ASPECT_NAMES.length )
            return aspect;
        // 老版本只存了尺寸，没存比例：按尺寸反推一次，保证升级后不跳档
        String size = prefs.getString(resolutionKey(main), "");
        String[] parts = size.trim().split("\\s+");
        if( parts.length == 2 ) {
            try {
                int w = Integer.parseInt(parts[0]);
                int h = Integer.parseInt(parts[1]);
                double ratio = (double)w / (double)h;
                if( Math.abs(ratio - 16.0/9.0) < 0.05 )
                    return 1;
                if( Math.abs(ratio - 1.0) < 0.05 )
                    return 2;
            }
            catch(NumberFormatException e) {
                // 落到 4:3
            }
        }
        return 0;
    }

    /** 当前照片模式是不是「多帧」类（夜景/HDR/堆栈/全景）—— 这类模式不能用 19MP 档 */
    private static boolean isBurstMode(MainActivity main) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
        String mode = prefs.getString(PreferenceKeys.PhotoModePreferenceKey, "preference_photo_mode_std");
        return mode != null && (
                mode.contains("noise_reduction") || mode.contains("hdr")
                        || mode.contains("stack") || mode.contains("panorama"));
    }

    /** 按「比例 + 当前模式」把 camera_resolution_0 写成该比例下能用的最大尺寸。
     *  这是「夜景跟随画幅」的关键：以前切夜景时硬写 5056x3792，19MP 建不起 burst 会话就回落 16:9。 */
    static void applyPhotoAspect(MainActivity main) {
        int aspect = aspectIndex(main);
        boolean burst = isBurstMode(main);
        String size = pickPhotoSize(main, aspect, burst);
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
        if( size == null ) {
            // 该比例当前模式没有可用档（夜景 + 1:1）：只记比例，尺寸交给系统回落，
            // 这样切回拍照/录像时能立刻恢复 1:1
            prefs.edit().putInt(ASPECT_PREF, aspect).apply();
            return;
        }
        prefs.edit().putInt(ASPECT_PREF, aspect).putString(resolutionKey(main), size).apply();
    }

    private static String pickPhotoSize(MainActivity main, int aspect, boolean burst) {
        // 优先问 HAL 的真实能力：Size.supports_burst 是 HAL 自己报的（设置页里标「不曝光」的就是 false）。
        // 真机实测：4:3 里 5056x3792 / 4000x3000 都不支持 burst，3264x2448 才是 4:3 能连拍的最大档。
        try {
            List<net.sourceforge.opencamera.cameracontroller.CameraController.Size> sizes =
                    main.getPreview().getSupportedPictureSizes(false);
            if( sizes != null && !sizes.isEmpty() ) {
                net.sourceforge.opencamera.cameracontroller.CameraController.Size best = null;
                for(net.sourceforge.opencamera.cameracontroller.CameraController.Size s : sizes) {
                    if( !aspectMatches(s.width, s.height, aspect) )
                        continue;
                    if( burst && !s.supports_burst )
                        continue;
                    if( best == null || (long)s.width * s.height > (long)best.width * best.height )
                        best = s;
                }
                if( best != null )
                    return best.width + " " + best.height;
                if( burst )
                    return null; // 该比例没有能连拍的档（1:1 就是这种情况），交给系统自己回落
            }
        }
        catch(Exception e) {
            // 相机未就绪，走下面的兜底表
        }
        String[][] table = burst ? PHOTO_SIZES_BURST : PHOTO_SIZES;
        String[] candidates = table[aspect];
        return candidates.length > 0 ? candidates[0] : null;
    }

    /** 宽高比是否落在该画幅（容差 4%，能排除 3:2 / 9:5 这类近似档） */
    private static boolean aspectMatches(int w, int h, int aspect) {
        if( w <= 0 || h <= 0 )
            return false;
        double ratio = (double)w / (double)h;
        if( aspect == 1 )
            return Math.abs(ratio - 16.0/9.0) < 0.04;
        if( aspect == 2 )
            return Math.abs(ratio - 1.0) < 0.04;
        return Math.abs(ratio - 4.0/3.0) < 0.04;
    }

    /** "5056 3792" → "1917 万像素"（标题栏用，随模式变化） */
    private static String mpText(String size) {
        if( size == null )
            return "—";
        String[] parts = size.trim().split("\\s+");
        if( parts.length != 2 )
            return "—";
        try {
            long pixels = Long.parseLong(parts[0]) * Long.parseLong(parts[1]);
            return String.format(java.util.Locale.US, "%.0f 万像素", pixels / 10000.0);
        }
        catch(NumberFormatException e) {
            return "—";
        }
    }

    /** 某一档的「宽x高」描述（供 camcorder profile 描述反查）
     *  FORK v7.4：当前档位优先返回 pref 里真正生效的尺寸 —— 之前 4:3 下标题写「1440x1080」
     *  但实际录出来是 1920x1080（pref 停在 QUALITY_1080P），前后对不上。 */
    private static String videoDims(MainActivity main, int level) {
        int aspect = aspectIndex(main);
        if( level == currentVideoLevel(main) ) {
            String real = realVideoDims(main);
            if( real != null ) {
                String[] p = real.split("x");
                if( p.length == 2 ) {
                    try {
                        if( aspectMatches(Integer.parseInt(p[0]), Integer.parseInt(p[1]), aspect) )
                            return real;
                    }
                    catch(NumberFormatException e) {
                        // 落到表值
                    }
                }
            }
        }
        String[] dims = VIDEO_DIMS_BY_ASPECT[aspect];
        if( level < 0 || level >= dims.length )
            level = 1;
        return dims[level];
    }

    /** pref 里当前录像档位对应的真实尺寸，形如 "1920x1080"；读不到返回 null */
    private static String realVideoDims(MainActivity main) {
        String quality = PreferenceManager.getDefaultSharedPreferences(main)
                .getString(videoQualityKey(main), "");
        String desc = "";
        try {
            desc = main.getPreview().getCamcorderProfileDescriptionShort(quality);
        }
        catch(Exception e) {
            // 相机未就绪
        }
        if( desc == null )
            return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)x(\\d+)").matcher(desc);
        return m.find() ? m.group(1) + "x" + m.group(2) : null;
    }

    /** 录像档位 chip 的显示文案：16:9 沿用 4K/1080p/720p，其它画幅直接标宽度 */
    private static String videoChipLabel(MainActivity main, int level) {
        int aspect = aspectIndex(main);
        if( aspect == 1 )
            return VIDEO_LABELS[level];
        String dims = VIDEO_DIMS_BY_ASPECT[aspect][level];
        int index = dims.indexOf('x');
        return index > 0 ? dims.substring(0, index) : dims;
    }

    /** 按当前画幅写录像画质。level = -1 表示保持当前档位（只做比例换算）。
     *  返回 false 表示当前画幅下找不到该档（不写 pref）。 */
    static boolean applyVideoQuality(MainActivity main, int level) {
        if( level < 0 )
            level = currentVideoLevel(main);
        String dims = videoDims(main, level);
        String quality = findVideoQuality(main, dims);
        if( quality == null ) {
            // 真机 4:3 的支持列表里根本没有 "1440x1080" 这种描述，硬匹配必然落空，
            // 结果就是 pref 一直停在 16:9 的 1080p、录出来也是 1920x1080。
            // 这里按「同画幅 + 宽度排序」兜底挑一个。
            quality = findQualityByAspect(main, aspectIndex(main), level);
        }
        android.util.Log.d("VIVOLAND", "applyVideoQuality level=" + level + " dims=" + dims + " quality=" + quality);
        try {
            List<String> all = main.getPreview().getVideoQualityHander().getSupportedVideoQuality();
            StringBuilder sb = new StringBuilder();
            if( all != null ) {
                for(String q : all) {
                    sb.append(q).append(':').append(main.getPreview().getCamcorderProfileDescriptionShort(q)).append("  ");
                }
            }
            android.util.Log.d("VIVOLAND", "supported video quality: " + sb);
        }
        catch(Exception e) {
            android.util.Log.d("VIVOLAND", "supported video quality: read failed " + e);
        }
        if( quality == null )
            return false;
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
        prefs.edit().putString(videoQualityKey(main), quality).apply();
        return true;
    }

    /** 按画幅（4:3 / 16:9 / 1:1）+ 档位（0 最大、1 中、2 最小）从设备支持列表里挑 quality。
     *  描述解析失败或没有同画幅档位时返回 null。 */
    private static String findQualityByAspect(MainActivity main, int aspect, int level) {
        try {
            List<String> list = main.getPreview().getVideoQualityHander().getSupportedVideoQuality();
            if( list == null || list.isEmpty() )
                return null;
            java.util.ArrayList<String> qualities = new java.util.ArrayList<>();
            java.util.ArrayList<Integer> widths = new java.util.ArrayList<>();
            java.util.regex.Pattern pattern = java.util.regex.Pattern.compile("(\\d+)x(\\d+)");
            for(String q : list) {
                String desc = main.getPreview().getCamcorderProfileDescriptionShort(q);
                if( desc == null )
                    continue;
                java.util.regex.Matcher m = pattern.matcher(desc);
                if( !m.find() )
                    continue;
                int w, h;
                try {
                    w = Integer.parseInt(m.group(1));
                    h = Integer.parseInt(m.group(2));
                }
                catch(NumberFormatException e) {
                    continue;
                }
                if( !aspectMatches(w, h, aspect) )
                    continue;
                // 按宽降序插入
                int pos = 0;
                while( pos < widths.size() && widths.get(pos) >= w )
                    pos++;
                widths.add(pos, w);
                qualities.add(pos, q);
            }
            if( qualities.isEmpty() )
                return null;
            int idx = Math.min(Math.max(level, 0), qualities.size() - 1);
            return qualities.get(idx);
        }
        catch(Exception e) {
            return null;
        }
    }

    /** 把当前 video_quality 的描述映射回「档位」（0=高 1=中 2=低）。
     *  老值是 16:9 三档，所以先按 16:9 表匹配，匹配不到再按当前画幅表匹配。 */
    private static int currentVideoLevel(MainActivity main) {
        String quality = PreferenceManager.getDefaultSharedPreferences(main)
                .getString(videoQualityKey(main), "");
        String desc = "";
        try {
            desc = main.getPreview().getCamcorderProfileDescriptionShort(quality);
        }
        catch(Exception e) {
            // 相机未就绪
        }
        if( desc == null )
            desc = "";
        // 三张表全扫一遍：调用方可能已经先把 vivo_aspect 改成新比例了，
        // 只按「当前比例」查表会把 2048x1536 这种 4:3 档认错。
        for(String[] table : VIDEO_DIMS_BY_ASPECT) {
            for(int i = 0; i < table.length; i++) {
                if( desc.indexOf(table[i]) >= 0 )
                    return i;
            }
        }
        return 1; // 默认 1080p 档
    }

    /** 在设备支持的录像档位里找目标尺寸对应的 quality 索引；找不到返回 null */
    private static String findVideoQuality(MainActivity main, String dims) {
        try {
            List<String> list = main.getPreview().getVideoQualityHander().getSupportedVideoQuality();
            if( list == null )
                return null;
            for(String quality : list) {
                String desc = main.getPreview().getCamcorderProfileDescriptionShort(quality);
                if( desc != null && desc.indexOf(dims) >= 0 )
                    return quality;
            }
        }
        catch(Exception e) {
            // 相机未就绪
        }
        return null;
    }

    /** 改完 pref 后的统一收尾：让 DrawPreview 重读设置，再把被 OpenCamera 重置的图标位重新排一遍 */
    private static void apply(MainActivity main) {
        try {
            // DrawPreview 把网格/水印等值缓存在自己字段里，必须显式 updateSettings 才会重读
            main.getApplicationInterface().getDrawPreview().updateSettings();
        }
        catch(Exception e) {
            // 相机未就绪时忽略
        }
        main.updateForSettings(false);
        VivoBar.applyLayout(main);
    }

    private static void bindTimer(final MainActivity main, int view_id, final int seconds) {
        View v = main.findViewById(view_id);
        if( v == null )
            return;
        v.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
                prefs.edit().putString(PreferenceKeys.TimerPreferenceKey, "" + seconds).apply(); // OpenCamera 这个键存的是「秒」
                apply(main);
                refresh(main);
            }
        });
    }

    /** 给别的类用的刷新入口：切模式后抽屉里的标题（画幅实际像素、录像档位）要跟着变 */
    static void refreshPanel(MainActivity main) {
        refresh(main);
    }

    /** 把当前 pref 状态刷到卡片上：选中=黄底黑字，未选=白 15% 底白字 */
    private static void refresh(MainActivity main) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);

        // 画幅：按比例索引高亮（v6.9 起比例与尺寸解耦，夜景下同一比例对应更小的尺寸）
        int aspect = aspectIndex(main);
        boolean burst_mode = isBurstMode(main);
        boolean video_mode = main.getPreview() != null && main.getPreview().isVideo();
        int video_level_now = currentVideoLevel(main);
        for(int i = 0; i < ASPECT_IDS.length; i++) {
            boolean on = (i == aspect);
            chip(main, ASPECT_IDS[i], on);
            if( on ) {
                TextView title = main.findViewById(R.id.vivo_panel_aspect);
                if( title != null ) {
                    String tail;
                    if( burst_mode && PHOTO_SIZES_BURST[i].length == 0 )
                        tail = "· 连拍模式不支持";                 // 夜景/HDR 在 1:1 下确实没有可连拍的档
                    else if( video_mode )
                        tail = "· 录像 " + videoDims(main, video_level_now); // 录像态显示视频分辨率，不是照片分辨率
                    else
                        tail = "· " + mpText(prefs.getString(resolutionKey(main), ""));
                    title.setText("画幅  " + ASPECT_NAMES[i] + " " + tail);
                }
            }
        }

        // 录像：档位（高/中/低）按画幅换算后的实际尺寸高亮
        String video_quality = prefs.getString(videoQualityKey(main), "");
        String video_desc = "";
        try {
            video_desc = main.getPreview().getCamcorderProfileDescriptionShort(video_quality);
        }
        catch(Exception e) {
            // 相机未就绪
        }
        if( video_desc == null )
            video_desc = "";
        int video_level = currentVideoLevel(main);
        int video_index = -1;
        for(int i = 0; i < VIDEO_IDS.length; i++) {
            boolean on = (i == video_level);
            chip(main, VIDEO_IDS[i], on);
            // chip 文案跟着画幅走：16:9 才叫 4K/1080p/720p，4:3 下直接标真实宽度，避免「4K 却只有 2048」
            View chip_view = main.findViewById(VIDEO_IDS[i]);
            if( chip_view instanceof TextView )
                ((TextView)chip_view).setText(videoChipLabel(main, i));
            if( on )
                video_index = i;
        }
        TextView video_title = main.findViewById(R.id.vivo_panel_video);
        if( video_title != null )
            video_title.setText("录像  " + (video_index >= 0
                    ? videoChipLabel(main, video_index) + " · " + videoDims(main, video_index)
                    : "—"));

        // 录音开关
        boolean record_audio = prefs.getBoolean(PreferenceKeys.RecordAudioPreferenceKey, true);
        chip(main, R.id.vivo_video_audio_on, record_audio);
        chip(main, R.id.vivo_video_audio_off, !record_audio);

        // 快捷快门：只由触屏 / 声控两个原生键反推，音量键不参与（音量键在下面单独一组）
        String volume_keys = prefs.getString(PreferenceKeys.VolumeKeysPreferenceKey, "volume_take_photo");
        String audio_control = prefs.getString(PreferenceKeys.AudioControlPreferenceKey, "none");
        boolean touch_capture = TOUCH_SINGLE.equals(prefs.getString(PreferenceKeys.TouchCapturePreferenceKey, TOUCH_NONE));
        int shutter_index = 1;
        if( AUDIO_NOISE.equals(audio_control) )
            shutter_index = 2;
        else if( touch_capture )
            shutter_index = 0;
        for(int i = 0; i < SHUTTER_IDS.length; i++)
            chip(main, SHUTTER_IDS[i], i == shutter_index);
        TextView shutter_title = main.findViewById(R.id.vivo_panel_shutter);
        if( shutter_title != null )
            shutter_title.setText("快捷快门  " + SHUTTER_LABELS[shutter_index]);

        // FORK v7.4: 声控灵敏度数字，只有声控模式那段才是黄底
        int audio_sens;
        try {
            audio_sens = Integer.parseInt(prefs.getString(AUDIO_SENS_KEY, "0").trim());
        }
        catch(NumberFormatException e) {
            audio_sens = 0;
        }
        View audio_sens_view = main.findViewById(R.id.vivo_shutter_sens);
        if( audio_sens_view instanceof TextView ) {
            ((TextView) audio_sens_view).setText("灵敏 " + (audio_sens > 0 ? "+" : "") + audio_sens);
        }
        chip(main, R.id.vivo_shutter_sens, shutter_index == 2);

        // 音量键功能（v6.10）：陌生值（原生设置里选的 focus / auto_stabilise 等）不高亮任何 chip
        int vol_index = -1;
        for(int i = 0; i < VOLKEY_VALUES.length; i++) {
            if( VOLKEY_VALUES[i].equals(volume_keys) ) {
                vol_index = i;
                break;
            }
        }
        for(int i = 0; i < VOLKEY_IDS.length; i++)
            chip(main, VOLKEY_IDS[i], i == vol_index);
        TextView vol_title = main.findViewById(R.id.vivo_panel_volkey);
        if( vol_title != null )
            vol_title.setText("音量键  " + (vol_index >= 0 ? VOLKEY_LABELS[vol_index] : "关"));

        // 定时
        long timer = 0;
        try {
            timer = Long.parseLong(prefs.getString(PreferenceKeys.TimerPreferenceKey, "0"));
        }
        catch(NumberFormatException e) {
            // 保持 0
        }
        chip(main, R.id.vivo_timer_0, timer == 0);
        chip(main, R.id.vivo_timer_3, timer == 3);
        chip(main, R.id.vivo_timer_5, timer == 5);
        chip(main, R.id.vivo_timer_10, timer == 10);

        // 构图线：chip 文字直接显示当前档
        String grid_value = prefs.getString(PreferenceKeys.ShowGridPreferenceKey, "preference_grid_none");
        int grid_index = 0;
        for(int i = 0; i < GRID_VALUES.length; i++) {
            if( GRID_VALUES[i].equals(grid_value) ) {
                grid_index = i;
                break;
            }
        }
        View grid = main.findViewById(R.id.vivo_tool_grid);
        if( grid instanceof TextView ) {
            ((TextView) grid).setText(GRID_LABELS[grid_index]);
        }
        chip(main, R.id.vivo_tool_grid, grid_index != 0);

        boolean stamp_on = prefs.getBoolean(PreferenceKeys.ShowStampPreferenceKey, false);
        chip(main, R.id.vivo_tool_stamp, stamp_on);

        // 专业工具：峰值对焦 / 直方图（都是 String 型 ListPreference，不是 boolean）
        boolean peak_on = "preference_focus_peaking_on".equals(
                prefs.getString(PreferenceKeys.FocusPeakingPreferenceKey, "preference_focus_peaking_off"));
        chip(main, R.id.vivo_pro_peak_off, !peak_on);
        chip(main, R.id.vivo_pro_peak_on, peak_on);

        // FORK v7.4: 颜色 chip 文案跟着当前颜色走，只在峰值开着时高亮
        String peak_color = prefs.getString(PreferenceKeys.FocusPeakingColorPreferenceKey, "#ffffff");
        int peak_color_index = 0;
        for(int i = 0; i < PEAK_COLORS.length; i++) {
            if( PEAK_COLORS[i].equalsIgnoreCase(peak_color) ) {
                peak_color_index = i;
                break;
            }
        }
        View peak_color_view = main.findViewById(R.id.vivo_pro_peak_color);
        if( peak_color_view instanceof TextView ) {
            ((TextView) peak_color_view).setText("颜色 " + PEAK_COLOR_LABELS[peak_color_index]);
        }
        chip(main, R.id.vivo_pro_peak_color, peak_on);

        boolean hist_on = !"preference_histogram_off".equals(
                prefs.getString(PreferenceKeys.HistogramPreferenceKey, "preference_histogram_off"));
        chip(main, R.id.vivo_pro_hist_off, !hist_on);
        chip(main, R.id.vivo_pro_hist_on, hist_on);

        // 水平仪：自定义键 + View 显隐
        boolean level_on = prefs.getBoolean(LEVEL_KEY, false);
        chip(main, R.id.vivo_level_off, !level_on);
        chip(main, R.id.vivo_level_on, level_on);
        View level_view = main.findViewById(R.id.vivo_level);
        if( level_view != null )
            level_view.setVisibility(level_on ? View.VISIBLE : View.GONE);

        // FORK v6.18: 前置镜像 / 快门音
        boolean mirror_on = "preference_front_camera_mirror_photo".equals(
                prefs.getString(MIRROR_KEY, "preference_front_camera_mirror_no"));
        chip(main, R.id.vivo_mirror_off, !mirror_on);
        chip(main, R.id.vivo_mirror_on, mirror_on);
        TextView mirror_title = main.findViewById(R.id.vivo_panel_mirror);
        if( mirror_title != null )
            mirror_title.setText("前置镜像  " + (mirror_on ? "开" : "关"));

        boolean snd_on = prefs.getBoolean(SND_KEY, true);
        chip(main, R.id.vivo_snd_off, !snd_on);
        chip(main, R.id.vivo_snd_on, snd_on);
        TextView snd_title = main.findViewById(R.id.vivo_panel_snd);
        if( snd_title != null )
            snd_title.setText("快门音  " + (snd_on ? "开" : "关"));
    }

    private static void chip(MainActivity main, int view_id, boolean on) {        View v = main.findViewById(view_id);
        if( !(v instanceof TextView) )
            return;
        TextView tv = (TextView) v;
        tv.setBackgroundResource(on ? R.drawable.vivo_chip_on : R.drawable.vivo_chip_off);
        tv.setTextColor(on ? 0xFF000000 : 0xFFFFFFFF);
    }

    // FORK v6.18: 写 String 型 pref 的 chip
    private static void bindStringChip(final MainActivity main, int view_id, final String key, final String value) {
        View v = main.findViewById(view_id);
        if( v == null )
            return;
        v.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
                prefs.edit().putString(key, value).apply();
                refresh(main);
            }
        });
    }

    // FORK v6.18: 写 boolean 型 pref 的 chip
    private static void bindBoolChip(final MainActivity main, int view_id, final String key, final boolean value) {
        View v = main.findViewById(view_id);
        if( v == null )
            return;
        v.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
                prefs.edit().putBoolean(key, value).apply();
                refresh(main);
            }
        });
    }
}
