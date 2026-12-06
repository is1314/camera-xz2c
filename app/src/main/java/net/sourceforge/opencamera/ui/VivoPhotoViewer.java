package net.sourceforge.opencamera.ui;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Environment;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import net.sourceforge.opencamera.MainActivity;
import net.sourceforge.opencamera.R;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * FORK v7.1: 应用内相册回看。
 *
 * 取代原来「点缩略图直接跳系统图库」的行为：全屏显示 DCIM/OpenCamera 下自己拍的照片，
 * 左右滑切换、分享（FileProvider）、删除（删文件 + 通知媒体库）。
 * 只用 File API 读本 App 自己创建的媒体文件，不需要额外存储权限；目录为空时退回系统图库。
 */
public class VivoPhotoViewer {
    private static final String TAG = "VivoPhotoViewer";

    private static final List<File> files = new ArrayList<>();
    private static int index = 0;
    private static MainActivity activity;

    public static void setup(final MainActivity main) {
        activity = main;
        final View root = main.findViewById(R.id.vivo_photo_view);
        if( root == null )
            return;

        View close = main.findViewById(R.id.vivo_photo_close);
        if( close != null ) {
            close.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    root.setVisibility(View.GONE);
                }
            });
        }

        View delete = main.findViewById(R.id.vivo_photo_delete);
        if( delete != null ) {
            delete.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    deleteCurrent();
                }
            });
        }

        View share = main.findViewById(R.id.vivo_photo_share);
        if( share != null ) {
            share.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    shareCurrent();
                }
            });
        }

        View image = main.findViewById(R.id.vivo_photo_image);
        if( image != null ) {
            image.setOnTouchListener(new View.OnTouchListener() {
                private float down_x;
                private float down_y;

                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    if( event.getAction() == MotionEvent.ACTION_DOWN ) {
                        down_x = event.getX();
                        down_y = event.getY();
                    }
                    else if( event.getAction() == MotionEvent.ACTION_UP ) {
                        float dx = event.getX() - down_x;
                        float dy = event.getY() - down_y;
                        if( Math.abs(dx) > 90 && Math.abs(dx) > Math.abs(dy) * 1.5f ) {
                            if( dx > 0 )
                                step(-1);
                            else
                                step(1);
                            return true;
                        }
                    }
                    return true;
                }
            });
        }
    }

    /** 打开相册；目录里没有照片时退回系统图库 */
    public static void open(MainActivity main) {
        activity = main;
        files.clear();
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), "OpenCamera");
        File[] all = dir.listFiles();
        if( all != null ) {
            List<File> tmp = new ArrayList<>();
            for(File f : all) {
                if( !f.isFile() )
                    continue;
                String n = f.getName().toLowerCase(Locale.US);
                if( n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") )
                    tmp.add(f);
            }
            Collections.sort(tmp, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return Long.compare(b.lastModified(), a.lastModified());
                }
            });
            files.addAll(tmp);
        }
        if( files.isEmpty() ) {
            Log.d(TAG, "no local photos, fall back to gallery");
            try {
                main.openSystemGalleryFork();
            }
            catch(Exception e) {
                Toast.makeText(main, "没有可显示的照片", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        index = 0;
        View root = main.findViewById(R.id.vivo_photo_view);
        if( root != null )
            root.setVisibility(View.VISIBLE);
        show();
    }

    private static void step(int delta) {
        if( files.isEmpty() )
            return;
        int next = index + delta;
        if( next < 0 || next >= files.size() )
            return;
        index = next;
        show();
    }

    private static void show() {
        if( activity == null || files.isEmpty() )
            return;
        final File f = files.get(index);
        ImageView iv = activity.findViewById(R.id.vivo_photo_image);
        TextView tv = activity.findViewById(R.id.vivo_photo_index);
        if( iv == null )
            return;
        Bitmap bmp = decode(f, iv.getWidth() > 0 ? iv.getWidth() : 1080, iv.getHeight() > 0 ? iv.getHeight() : 1600);
        if( bmp != null )
            iv.setImageBitmap(bmp);
        if( tv != null )
            tv.setText((index + 1) + " / " + files.size());
    }

    private static Bitmap decode(File f, int req_w, int req_h) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), bounds);
            int sample = 1;
            if( bounds.outWidth > 0 && bounds.outHeight > 0 ) {
                while( bounds.outWidth / (sample * 2) >= req_w && bounds.outHeight / (sample * 2) >= req_h )
                    sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
        }
        catch(Exception e) {
            Log.e(TAG, "decode failed: " + e);
            return null;
        }
    }

    private static void deleteCurrent() {
        if( activity == null || files.isEmpty() )
            return;
        final File f = files.get(index);
        boolean ok = f.delete();
        MediaScannerConnection.scanFile(activity, new String[]{ f.getAbsolutePath() }, null, null);
        Toast.makeText(activity, ok ? "已删除" : "删除失败", Toast.LENGTH_SHORT).show();
        if( ok ) {
            files.remove(index);
            if( files.isEmpty() ) {
                View root = activity.findViewById(R.id.vivo_photo_view);
                if( root != null )
                    root.setVisibility(View.GONE);
            }
            else {
                if( index >= files.size() )
                    index = files.size() - 1;
                show();
            }
        }
    }

    private static void shareCurrent() {
        if( activity == null || files.isEmpty() )
            return;
        final File f = files.get(index);
        try {
            Uri uri = FileProvider.getUriForFile(activity, "net.sourceforge.opencamera.fileprovider", f);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("image/jpeg");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(Intent.createChooser(intent, "分享照片"));
        }
        catch(Exception e) {
            Log.e(TAG, "share failed: " + e);
            Toast.makeText(activity, "分享失败", Toast.LENGTH_SHORT).show();
        }
    }
}
