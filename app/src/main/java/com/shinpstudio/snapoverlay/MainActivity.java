package com.shinpstudio.snapoverlay;
import android.app.*;import android.content.*;import android.media.projection.*;import android.net.Uri;import android.os.*;import android.provider.Settings;import android.view.*;import android.widget.*;
public class MainActivity extends Activity {
    @Override public void onCreate(Bundle b){super.onCreate(b);LinearLayout root=new LinearLayout(this);root.setOrientation(1);root.setPadding(dp(24),dp(28),dp(24),dp(24));
        TextView title=new TextView(this);title.setText("Snap Overlay");title.setTextSize(32);title.setTextColor(0xff216c65);root.addView(title);
        TextView desc=new TextView(this);desc.setText("ワンタップ撮影 / 高解像度合成 / 動画録画\n\n撮影開始後、別のアプリへ移動してください。\n短押し: 撮影　ドラッグ: 移動　長押し: メニュー\n動画モード: 短押しで録画開始、通知欄で録画停止（音声なし）\n\n合成モードは画像全体を基準撮影し、拡大した各部分を撮影します。目標密度を満たした範囲が100%になれば1枚のPNGに書き出せます。\n\n画像: Pictures/SnapOverlay\n動画: Movies/SnapOverlay\nZIP: Download/SnapOverlay\n\n撮影許可は開始ごとに必要です。端末全体の共有を選択してください。撮影禁止画面は取得できません。");desc.setTextSize(16);desc.setPadding(0,dp(16),0,dp(24));root.addView(desc);
        Button start=new Button(this);start.setText("撮影を開始");start.setOnClickListener(v->startCapture());root.addView(start);Button stop=new Button(this);stop.setText("撮影を終了");stop.setOnClickListener(v->stopService(new Intent(this,CaptureService.class)));root.addView(stop);
        ScrollView scroll=new ScrollView(this);scroll.addView(root);setContentView(scroll);}
    int dp(int v){return Math.round(v*getResources().getDisplayMetrics().density);}
    void startCapture(){if(CaptureService.active){moveTaskToBack(true);return;}if(!Settings.canDrawOverlays(this)){startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+getPackageName())));return;}if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},12);else requestProjection();}
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==12)requestProjection();}
    void requestProjection(){MediaProjectionManager m=getSystemService(MediaProjectionManager.class);Intent i=Build.VERSION.SDK_INT>=34?m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()):m.createScreenCaptureIntent();startActivityForResult(i,10);}
    @Override protected void onActivityResult(int r,int c,Intent data){super.onActivityResult(r,c,data);if(r==10&&c==RESULT_OK&&data!=null){Intent i=new Intent(this,CaptureService.class).putExtra("code",c).putExtra("data",data);startForegroundService(i);moveTaskToBack(true);}}
}
