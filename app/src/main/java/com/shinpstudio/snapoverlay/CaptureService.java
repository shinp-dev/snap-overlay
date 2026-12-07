package com.shinpstudio.snapoverlay;

import android.app.*;import android.content.*;import android.content.res.Configuration;import android.graphics.*;import android.graphics.drawable.GradientDrawable;import android.hardware.display.*;import android.media.*;import android.media.projection.*;import android.os.*;import android.view.*;import android.widget.*;import org.json.*;import java.io.*;import java.util.*;import java.util.concurrent.*;

public class CaptureService extends Service {
    public static volatile boolean active=false;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService work=Executors.newSingleThreadExecutor();
    private WindowManager wm; private MediaProjection projection; private VirtualDisplay display; private ImageReader reader;
    private int width,height,dpi; private long lastTimestamp; private Image candidate; private boolean waiting,busy,closing;
    private long captureToken; private java.util.function.Consumer<Bitmap> captureAction;
    private TextView bubble; private WindowManager.LayoutParams bubbleParams; private View panel; private View selector;
    private CaptureStore store; private android.content.SharedPreferences prefs;
    private String folder="Default",region="全画面",mode="通常";private boolean dedupe=true; private int count=0;
    private final Map<String,RectF> regions=new LinkedHashMap<>();private final Set<String> folders=new LinkedHashSet<>();
    private MediaRecorder recorder; private File videoFile; private String videoFolder; private boolean videoStarting,recording; private long videoStarted; private int videoCount;
    // Capture and export mutate this list on the single work executor.
    private final List<android.net.Uri> steps=new ArrayList<>();
    private volatile int stepCount=0;
    private String stepBatch=null;
    private Mosaic mosaic; private int targetWidth=0;private String message="";private int generation=0;
    private final MediaProjection.Callback projectionCallback=new MediaProjection.Callback(){
        @Override public void onStop(){stopSelf();}
        @Override public void onCapturedContentResize(int w,int h){if(!closing&&display!=null&&w>0&&h>0&&(w!=width||h!=height))resize(w,h);}
    };
    @Override public IBinder onBind(Intent i){return null;}
    @Override public void onCreate(){super.onCreate();wm=getSystemService(WindowManager.class);prefs=getSharedPreferences("settings",MODE_PRIVATE);store=new CaptureStore(this);load();}
    @Override public int onStartCommand(Intent i,int flags,int id){if(i!=null&&"stop".equals(i.getAction())){stopSelf();return START_NOT_STICKY;}if(i!=null&&"stop-video".equals(i.getAction())){if(active&&(recording||videoStarting))stopVideo(true);return START_NOT_STICKY;}if(active)return START_NOT_STICKY;if(i==null){stopSelf();return START_NOT_STICKY;}try{
        startForeground(5,captureNotification(false),android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        Intent data=Build.VERSION.SDK_INT>=33?i.getParcelableExtra("data",Intent.class):i.getParcelableExtra("data");if(data==null)throw new IllegalArgumentException("撮影許可がありません");
        projection=getSystemService(MediaProjectionManager.class).getMediaProjection(i.getIntExtra("code",Activity.RESULT_CANCELED),data);if(projection==null)throw new IllegalStateException("撮影許可がありません");projection.registerCallback(projectionCallback,main);
        Rect bounds=wm.getMaximumWindowMetrics().getBounds();width=bounds.width();height=bounds.height();dpi=getResources().getDisplayMetrics().densityDpi;reader=newReader(width,height);
        display=projection.createVirtualDisplay("SnapOverlay",width,height,dpi,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader.getSurface(),null,main);
        active=true;createBubble();refreshCount();
    }catch(Exception e){Toast.makeText(this,"開始失敗: "+e.getMessage(),Toast.LENGTH_LONG).show();stopSelf();}return START_NOT_STICKY;}
    // Notification stop is processed even when a projection is already running.
    @Override public void onTaskRemoved(Intent root){super.onTaskRemoved(root);}

    private Notification captureNotification(boolean video){
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("capture","撮影中",NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop=PendingIntent.getService(this,2,new Intent(this,CaptureService.class).setAction("stop"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent open=PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent finish=PendingIntent.getService(this,3,new Intent(this,CaptureService.class).setAction("stop-video"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder n=new Notification.Builder(this,"capture").setSmallIcon(R.drawable.ic_snap).setContentTitle(video?"Snap Overlay 録画中":"Snap Overlay 撮影中").setContentText(video?"録画停止でMP4保存":"短押しで撮影・長押しで設定").setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open);
        if(video)n.setWhen(System.currentTimeMillis()).setUsesChronometer(true).addAction(new Notification.Action.Builder(null,"録画停止",finish).build());
        else n.addAction(new Notification.Action.Builder(null,"終了",stop).build());
        return n.build();
    }
    private void notifyVideo(boolean video){getSystemService(NotificationManager.class).notify(5,captureNotification(video));}
    private void startVideo(){
        if(busy||closing||recording||videoStarting)return;
        NotificationManager nm=getSystemService(NotificationManager.class);
        NotificationChannel channel=nm.getNotificationChannel("capture");
        if(!nm.areNotificationsEnabled()||channel==null||channel.getImportance()==NotificationManager.IMPORTANCE_NONE){feedback("録画停止用の通知を許可してください");return;}
        busy=true;closePanel();closeSelector();videoStarting=true;bubble.setVisibility(View.INVISIBLE);videoFolder=folder;
        int gen=generation;
        main.postDelayed(()->{
            if(closing||!videoStarting||gen!=generation)return;
            try{
                File dir=new File(getFilesDir(),"pending-video");if(!dir.exists()&&!dir.mkdirs())throw new IOException("録画用フォルダ作成失敗");
                videoFile=File.createTempFile("recording-",".mp4",dir);
                // Keep the existing MediaProjection / VirtualDisplay; only switch its surface.
                recorder=Build.VERSION.SDK_INT>=31?new MediaRecorder(this):new MediaRecorder();
                recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
                recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
                recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
                double scale=Math.min(1.0,1920.0/Math.max(width,height));
                int w=Math.max(2,((int)(width*scale))/2*2),h=Math.max(2,((int)(height*scale))/2*2);
                recorder.setVideoSize(w,h);recorder.setVideoFrameRate(30);
                recorder.setVideoEncodingBitRate(Math.max(2000000,Math.min(12000000,w*h*5)));
                recorder.setOutputFile(videoFile.getAbsolutePath());
                recorder.setMaxDuration(60*60*1000);recorder.setMaxFileSize(1024L*1024*1024);
                recorder.setOnInfoListener((mr,what,extra)->{if(mr==recorder&&(what==MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED||what==MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED))main.post(()->{if(mr==recorder)stopVideo(true);});});
                recorder.setOnErrorListener((mr,what,extra)->main.post(()->{if(mr==recorder)stopVideo(true);}));
                recorder.prepare();display.setSurface(recorder.getSurface());recorder.start();
                videoStarted=SystemClock.elapsedRealtime();recording=true;videoStarting=false;notifyVideo(true);
            }catch(Exception e){videoStarting=false;releaseVideo();if(videoFile!=null){videoFile.delete();videoFile=null;}try{display.setSurface(reader.getSurface());}catch(Exception ignored){}notifyVideo(false);feedback("録画開始失敗: "+e.getMessage());}
        },350);
    }
    private void releaseVideo(){if(recorder!=null){try{recorder.release();}catch(Exception ignored){}recorder=null;}}
    private void stopVideo(boolean restore){
        boolean wasRecording=recording;recording=false;videoStarting=false;File file=videoFile;videoFile=null;String dest=videoFolder;boolean valid=false;
        if(wasRecording&&recorder!=null){try{recorder.stop();valid=file!=null&&file.length()>0;}catch(RuntimeException e){android.util.Log.w("SnapOverlay","Recording stop failed",e);}}
        if(display!=null&&restore&&!closing){try{display.setSurface(reader.getSurface());}catch(Exception e){android.util.Log.w("SnapOverlay","Restore capture surface failed",e);}}
        releaseVideo();
        if(!valid){if(file!=null)file.delete();if(restore&&!closing){notifyVideo(false);feedback(wasRecording?"録画が短すぎるか停止失敗":"録画開始を取消");}return;}
        if(restore&&!closing){notifyVideo(false);bubble.setVisibility(View.VISIBLE);job(()->{store.saveVideo(file,dest);if(!file.delete())android.util.Log.w("SnapOverlay","Temporary recording retained");return "動画保存済み";});}
        else {work.execute(()->{try{store.saveVideo(file,dest);file.delete();}catch(Exception e){android.util.Log.e("SnapOverlay","Recording retained in "+file,e);}});}
    }

    private int dp(float v){return Math.round(v*getResources().getDisplayMetrics().density);}
    private ImageReader newReader(int w,int h){ImageReader r=ImageReader.newInstance(w,h,PixelFormat.RGBA_8888,3);r.setOnImageAvailableListener(this::onFrame,main);return r;}
    private void resize(int w,int h){if(recording||videoStarting)stopVideo(true);generation++;if(waiting)abortCapture("画面サイズ変更。再撮影してください");closePanel();closeSelector();ImageReader old=reader;try{reader=newReader(w,h);display.resize(w,h,dpi);display.setSurface(reader.getSurface());width=w;height=h;lastTimestamp=0;}catch(Exception e){stopSelf();}finally{if(old!=null)old.close();}if(bubbleParams!=null){bubbleParams.x=Math.max(0,Math.min(bubbleParams.x,w-dp(75)));bubbleParams.y=Math.max(0,Math.min(bubbleParams.y,h-dp(100)));try{wm.updateViewLayout(bubble,bubbleParams);}catch(Exception ignored){}}}
    private void onFrame(ImageReader r){if(closing||r!=reader)return;Image image=null;try{image=r.acquireLatestImage();if(image==null)return;long ts=image.getTimestamp();if(waiting&&ts>lastTimestamp){if(candidate!=null)candidate.close();candidate=image;image=null;}lastTimestamp=Math.max(lastTimestamp,ts);}catch(IllegalStateException ignored){}finally{if(image!=null)image.close();}}
    private void cleanCapture(java.util.function.Consumer<Bitmap> action){if(busy||waiting||closing)return;busy=true;closePanel();closeSelector();bubble.setVisibility(View.INVISIBLE);captureAction=action;waiting=false;if(candidate!=null){candidate.close();candidate=null;}long token=++captureToken;int gen=generation;
        // Drain old images, then collect fresh frames after hiding the overlay. Keep latest.
        try{Image old=reader.acquireLatestImage();if(old!=null){lastTimestamp=Math.max(lastTimestamp,old.getTimestamp());old.close();}}catch(Exception ignored){}
        waiting=true;main.postDelayed(()->finishCapture(token,gen,0),260);
    }
    private void finishCapture(long token,int gen,int retry){if(closing||token!=captureToken||!waiting)return;if(gen!=generation){abortCapture("画面サイズ変更");return;}if(candidate==null){if(retry<5){main.postDelayed(()->finishCapture(token,gen,retry+1),180);return;}abortCapture("新しい画面を取得できません。画面を少し動かして再撮影");return;}
        Image img=candidate;candidate=null;waiting=false;Bitmap b=null;try{Image.Plane p=img.getPlanes()[0];int stride=p.getRowStride(),pixel=p.getPixelStride();if(pixel!=4||stride%4!=0)throw new IOException("画面フォーマット非対応");int iw=img.getWidth(),ih=img.getHeight();Bitmap padded=Bitmap.createBitmap(stride/4,ih,Bitmap.Config.ARGB_8888);try{java.nio.ByteBuffer src=p.getBuffer();int need=stride*ih;java.nio.ByteBuffer buf;if(src.remaining()<need){buf=java.nio.ByteBuffer.allocate(need);buf.put(src);buf.rewind();}else buf=src;padded.copyPixelsFromBuffer(buf);b=Bitmap.createBitmap(padded,0,0,iw,ih);if(b==padded)b=padded.copy(Bitmap.Config.ARGB_8888,false);}finally{padded.recycle();}}catch(Exception|OutOfMemoryError e){abortCapture("画面取得失敗: "+e.getMessage());return;}finally{img.close();}
        bubble.setVisibility(View.VISIBLE);var action=captureAction;captureAction=null;action.accept(b);
    }
    private void abortCapture(String s){waiting=false;captureToken++;captureAction=null;if(candidate!=null){candidate.close();candidate=null;}busy=false;feedback(s);}
    private void createBubble(){bubble=new TextView(this);bubble.setTextColor(Color.WHITE);bubble.setTextSize(10);bubble.setSingleLine(true);bubble.setIncludeFontPadding(false);bubble.setGravity(Gravity.CENTER);bubble.setPadding(dp(6),dp(3),dp(6),dp(3));bubble.setBackground(bg(0xe6254241,10));bubble.setMinWidth(dp(48));bubble.setMinHeight(dp(24));bubble.setContentDescription("撮影ボタン。長押しでメニュー");bubbleParams=params(-2,-2,false);bubbleParams.gravity=Gravity.TOP|Gravity.LEFT;bubbleParams.x=Math.max(0,width-dp(76));bubbleParams.y=Math.max(dp(64),height/2);wm.addView(bubble,bubbleParams);renderBubble();
        bubble.setOnTouchListener(new View.OnTouchListener(){float x,y;int bx,by;boolean drag,longPress;Runnable hold=()->{if(!drag&&!busy){longPress=true;showMenu();}};public boolean onTouch(View v,android.view.MotionEvent e){switch(e.getActionMasked()){case MotionEvent.ACTION_DOWN:x=e.getRawX();y=e.getRawY();bx=bubbleParams.x;by=bubbleParams.y;drag=false;longPress=false;main.postDelayed(hold,550);return true;case MotionEvent.ACTION_MOVE:float dx=e.getRawX()-x,dy=e.getRawY()-y;if(Math.hypot(dx,dy)>dp(9)){drag=true;main.removeCallbacks(hold);}if(drag&&!longPress&&!busy){bubbleParams.x=Math.max(0,Math.min(width-bubble.getWidth(),bx+(int)dx));bubbleParams.y=Math.max(0,Math.min(height-bubble.getHeight(),by+(int)dy));wm.updateViewLayout(bubble,bubbleParams);}return true;case MotionEvent.ACTION_UP:main.removeCallbacks(hold);if(!drag&&!longPress&&!busy){v.performClick();capture();}return true;case MotionEvent.ACTION_CANCEL:main.removeCallbacks(hold);return true;default:return true;}}});}
    private WindowManager.LayoutParams params(int w,int h,boolean focus){int f=WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;if(!focus)f|=WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;WindowManager.LayoutParams p=new WindowManager.LayoutParams(w,h,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,f,PixelFormat.TRANSLUCENT);if(Build.VERSION.SDK_INT>=30)p.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;return p;}
    private GradientDrawable bg(int c,int radius){GradientDrawable d=new GradientDrawable();d.setColor(c);d.setCornerRadius(dp(radius));return d;}
    private void renderBubble(){if(bubble==null)return;String line=mode.equals("動画")?"録画 "+videoCount+"本":mode.equals("採番")?"採番 "+stepCount+"枚":mode.equals("合成")?(mosaic==null?"基準":"部分")+" "+(mosaic==null?0:mosaic.parts.size())+"枚":"撮影 "+count+"枚";bubble.setText(busy?"処理中":line);}
    private void feedback(String s){if(closing)return;busy=false;message=s==null?"":s;if(!message.isEmpty())Toast.makeText(this,message,Toast.LENGTH_SHORT).show();bubble.setVisibility(View.VISIBLE);renderBubble();main.postDelayed(()->{if(!busy){message="";renderBubble();}},2600);}
    private void refreshCount(){try{count=store.count(folder);videoCount=store.videoCount(folder);}catch(Exception ignored){}renderBubble();}
    private void vibrate(){try{Vibrator v=getSystemService(Vibrator.class);if(v.hasVibrator())v.vibrate(VibrationEffect.createOneShot(35,VibrationEffect.DEFAULT_AMPLITUDE));}catch(Exception ignored){}}
    private Bitmap crop(Bitmap b,RectF f){if(f==null)return b;int l=Math.max(0,Math.min(b.getWidth()-1,Math.round(f.left*b.getWidth()))),t=Math.max(0,Math.min(b.getHeight()-1,Math.round(f.top*b.getHeight())));int r=Math.max(l+1,Math.min(b.getWidth(),Math.round(f.right*b.getWidth()))),bot=Math.max(t+1,Math.min(b.getHeight(),Math.round(f.bottom*b.getHeight())));Bitmap cropped=Bitmap.createBitmap(b,l,t,r-l,bot-t);if(cropped!=b)b.recycle();return cropped;}
    private interface Job{String run()throws Exception;}
    private void job(Job task){busy=true;renderBubble();work.execute(()->{String result;try{result=task.run();}catch(Exception|OutOfMemoryError e){result="失敗: "+(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage());}String text=result;main.post(()->{if(!closing){refreshCount();feedback(text);vibrate();}});});}
    private void capture(){if(mode.equals("動画")){startVideo();return;}if(mode.equals("採番")){captureStep();return;}RectF f=regions.get(region);String dest=folder;boolean unique=dedupe,combine=mode.equals("合成");cleanCapture(b->job(()->{Bitmap tile=crop(b,f);boolean keep=false;try{if(!combine)return store.save(tile,dest,unique)?"保存済み":"重複を除外";if(mosaic==null){int w=targetWidth>0?targetWidth:tile.getWidth()*2;mosaic=new Mosaic(tile,getCacheDir(),w);keep=true;return "基準保存。拡大して撮影";}boolean ok=mosaic.add(tile);keep=!ok;return ok?String.format(Locale.JAPAN,"目標密度 %.1f%%",100*mosaic.coverage().qualified()):"位置未特定。長押しで確認";}finally{if(!keep&&!tile.isRecycled())tile.recycle();}}));}
    private void captureStep(){
        if(stepCount>=NumberedLayout.LIMIT){feedback("12枚撮影済み。長押しから手順画像を書き出してください");return;}
        RectF bounds=regions.get(region);
        String dest=folder;
        cleanCapture(frame->job(()->{
            Bitmap tile=frame;
            try{
                tile=crop(frame,bounds);
                if(steps.isEmpty())stepBatch=CaptureStore.stamp();
                int number=steps.size()+1;
                steps.add(store.saveStep(tile,dest,stepBatch,number));
                stepCount=steps.size();
                return "手順 "+number+" を保存";
            }finally{if(!tile.isRecycled())tile.recycle();}
        }));
    }
    private void exportSteps(){
        if(busy||closing)return;
        if(stepCount==0){Toast.makeText(this,"採番モードで先に撮影してください",Toast.LENGTH_SHORT).show();return;}
        String dest=folder;
        closePanel();
        job(()->{
            Bitmap sheet=NumberedSheet.render(getContentResolver(),steps);
            try{
                store.saveSheet(sheet,dest,stepBatch);
                steps.clear();
                stepCount=0;
                stepBatch=null;
                return "手順画像を保存。元画像はそのまま";
            }finally{sheet.recycle();}
        });
    }
    private void load(){folder=prefs.getString("folder","Default");mode=prefs.getString("mode","通常");if(!List.of("通常","合成","動画","採番").contains(mode))mode="通常";region=prefs.getString("region","全画面");dedupe=prefs.getBoolean("dedupe",true);targetWidth=prefs.getInt("targetWidth",0);try{JSONArray a=new JSONArray(prefs.getString("folders","[]"));for(int i=0;i<a.length();i++)folders.add(a.getString(i));JSONObject o=new JSONObject(prefs.getString("regions","{}"));Iterator<String> k=o.keys();while(k.hasNext()){String n=k.next();JSONArray v=o.getJSONArray(n);regions.put(n,new RectF((float)v.getDouble(0),(float)v.getDouble(1),(float)v.getDouble(2),(float)v.getDouble(3)));}}catch(JSONException ignored){}folders.add(folder);if(!regions.containsKey(region))region="全画面";}
    private void persist(){JSONObject o=new JSONObject();try{for(var e:regions.entrySet()){RectF r=e.getValue();o.put(e.getKey(),new JSONArray().put(r.left).put(r.top).put(r.right).put(r.bottom));}}catch(JSONException ignored){}prefs.edit().putString("mode",mode).putString("folder",folder).putString("region",region).putBoolean("dedupe",dedupe).putInt("targetWidth",targetWidth).putString("folders",new JSONArray(folders).toString()).putString("regions",o.toString()).apply();}
    private LinearLayout layout(){LinearLayout l=new LinearLayout(this);l.setOrientation(1);l.setPadding(dp(16),dp(12),dp(16),dp(12));l.setBackground(bg(0xfff4f7f6,14));return l;}
    private TextView label(LinearLayout l,String s,int size){TextView t=new TextView(this);t.setText(s);t.setTextColor(0xff183c3a);t.setTextSize(size);t.setPadding(0,dp(7),0,dp(5));l.addView(t);return t;}
    private void button(LinearLayout l,String s,Runnable r){Button b=new Button(this);b.setAllCaps(false);b.setText(s);b.setOnClickListener(v->{try{r.run();}catch(Exception e){label(l,"エラー: "+e.getMessage(),13);}});l.addView(b,new LinearLayout.LayoutParams(-1,-2));}
    private EditText edit(LinearLayout l,String hint,String value,boolean number){EditText t=new EditText(this);t.setSingleLine(true);t.setHint(hint);t.setText(value);if(number)t.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL|android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);l.addView(t,new LinearLayout.LayoutParams(-1,-2));return t;}
    private void openPanel(LinearLayout l){closePanel();bubble.setVisibility(View.INVISIBLE);ScrollView s=new ScrollView(this);s.setFillViewport(false);s.addView(l);panel=s;WindowManager.LayoutParams p=params(Math.min(width-dp(24),dp(420)),Math.min(height-dp(100),dp(630)),true);p.gravity=Gravity.CENTER;p.softInputMode=WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;wm.addView(panel,p);}
    private void closePanel(){if(panel!=null){try{wm.removeViewImmediate(panel);}catch(Exception ignored){}panel=null;}if(bubble!=null&&!waiting&&!closing&&!recording&&!videoStarting)bubble.setVisibility(View.VISIBLE);}
    private void choose(LinearLayout l,Collection<String> names,String selected,java.util.function.Consumer<String> cb){Spinner s=new Spinner(this);List<String> list=new ArrayList<>(names);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,list);s.setAdapter(a);s.setSelection(Math.max(0,list.indexOf(selected)));s.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onNothingSelected(android.widget.AdapterView<?> p){}public void onItemSelected(android.widget.AdapterView<?> p,View v,int i,long id){cb.accept(list.get(i));}});l.addView(s);}
    private void showMenu(){if(busy||closing)return;LinearLayout l=layout();label(l,"Snap Overlay",24);button(l,"閉じる",this::closePanel);label(l,"撮影モード",15);choose(l,List.of("通常","合成","動画","採番"),mode,s->{mode=s;persist();renderBubble();});label(l,"動画: 全画面・音声なし。短押しで開始、通知欄から停止。録画中はボタン非表示。",12);label(l,"採番: 短押しで順に撮影。元画像も保存（1組12枚まで）。",12);button(l,"手順画像を書き出す（"+stepCount+"枚）",this::exportSteps);label(l,"保存フォルダ",15);choose(l,folders,folder,s->{folder=s;persist();refreshCount();});EditText fn=edit(l,"新規フォルダ名","",false);button(l,"フォルダ作成・切り替え",()->{folder=CaptureStore.folder(fn.getText().toString());folders.add(folder);persist();refreshCount();showMenu();});CheckBox cb=new CheckBox(this);cb.setText("完全一致の重複画像を除外");cb.setChecked(dedupe);cb.setOnCheckedChangeListener((v,c)->{dedupe=c;persist();});l.addView(cb);label(l,"撮影範囲（画面比率で記憶）",15);List<String> names=new ArrayList<>();names.add("全画面");names.addAll(regions.keySet());choose(l,names,region,s->{region=s;persist();renderBubble();});EditText rn=edit(l,"新規範囲名","",false);button(l,"画面上で範囲を指定",()->{String n=rn.getText().toString().trim();if(n.isEmpty()||n.equals("全画面"))throw new IllegalArgumentException("範囲名を入力してください");selectRegion(n);});button(l,"選択中の範囲を削除",()->{if(!region.equals("全画面")){regions.remove(region);region="全画面";persist();showMenu();}});button(l,"フォルダをZIP出力",()->{String f=folder;closePanel();job(()->{store.zip(f);return "ZIP出力完了";});});button(l,"高解像度合成の詳細",this::showMosaic);button(l,"撮影を終了",this::stopSelf);openPanel(l);}
    private void selectRegion(String name){closePanel();bubble.setVisibility(View.INVISIBLE);View v=new View(this){float x1,y1,x2,y2;boolean started=false;final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);@Override protected void onDraw(Canvas c){c.drawColor(0x44000000);p.setColor(Color.WHITE);p.setTextSize(dp(17));c.drawText("ドラッグで範囲指定（タップで取消）",dp(12),dp(36),p);if(started){p.setColor(0x6636dc89);p.setStyle(Paint.Style.FILL);c.drawRect(Math.min(x1,x2),Math.min(y1,y2),Math.max(x1,x2),Math.max(y1,y2),p);p.setColor(0xff34e495);p.setStrokeWidth(dp(2));p.setStyle(Paint.Style.STROKE);c.drawRect(Math.min(x1,x2),Math.min(y1,y2),Math.max(x1,x2),Math.max(y1,y2),p);p.setStyle(Paint.Style.FILL);}}@Override public boolean onTouchEvent(MotionEvent e){switch(e.getActionMasked()){case MotionEvent.ACTION_DOWN:started=true;x1=x2=e.getX();y1=y2=e.getY();invalidate();return true;case MotionEvent.ACTION_MOVE:x2=e.getX();y2=e.getY();invalidate();return true;case MotionEvent.ACTION_UP:x2=e.getX();y2=e.getY();int[] loc=new int[2];getLocationOnScreen(loc);if(Math.abs(x1-x2)>dp(12)&&Math.abs(y1-y2)>dp(12)){RectF r=new RectF(clamp((Math.min(x1,x2)+loc[0])/width),clamp((Math.min(y1,y2)+loc[1])/height),clamp((Math.max(x1,x2)+loc[0])/width),clamp((Math.max(y1,y2)+loc[1])/height));regions.put(name,r);region=name;persist();}closeSelector();renderBubble();return true;case MotionEvent.ACTION_CANCEL:closeSelector();return true;default:return true;}}};selector=v;WindowManager.LayoutParams p=params(-1,-1,false);p.gravity=Gravity.TOP|Gravity.LEFT;wm.addView(v,p);}
    private float clamp(float a){return Math.min(1,Math.max(0,a));}
    private void closeSelector(){if(selector!=null){try{wm.removeViewImmediate(selector);}catch(Exception ignored){}selector=null;}if(bubble!=null&&!waiting&&!closing&&!recording&&!videoStarting)bubble.setVisibility(View.VISIBLE);}
    private void showMosaic(){if(busy)return;LinearLayout l=layout();label(l,"高解像度合成",23);button(l,"戻る",this::showMenu);label(l,"全体画像にぴったり合わせた撮影範囲で基準を撮影。拡大後は画像以外のUIを範囲から除外してください。緑=目標密度達成、橙=不足。元解像度・鮮明度は保証されません。",14);
        EditText tw=edit(l,"目標幅 px (0=基準の2倍)",String.valueOf(mosaic==null?targetWidth:mosaic.outW),true);button(l,"目標幅を設定",()->{int v=Integer.parseInt(tw.getText().toString());if(v<0)throw new IllegalArgumentException("0以上を指定");if(mosaic!=null)mosaic.target(v==0?mosaic.reference.getWidth()*2:v);targetWidth=v;persist();showMosaic();});
        if(mosaic==null){button(l,"基準撮影を開始（次の短押し）",()->{mode="合成";closePanel();renderBubble();});}else{Mosaic m=mosaic;label(l,m.status(),16);label(l,"基準座標: "+m.reference.getWidth()+"×"+m.reference.getHeight()+" px（左上0,0）",13);ImageView preview=new ImageView(this);preview.setImageBitmap(m.preview());preview.setAdjustViewBounds(true);preview.setMaxHeight(dp(300));l.addView(preview,new LinearLayout.LayoutParams(-1,-2));
            button(l,"部分撮影を続ける",()->{mode="合成";closePanel();renderBubble();});button(l,"直前の部分を取り消す",()->{m.undo();showMosaic();});
            if(!m.parts.isEmpty()){var last=m.parts.get(m.parts.size()-1);var t=last.tile();label(l,String.format(Locale.JAPAN,"直前の画像: 密度 %.2f倍 / 鮮明度参考値 %.1f / %s",t.density(),last.sharpness(),last.manual()?"手動":"自動"),13);ImageView combined=new ImageView(this);combined.setImageBitmap(m.compositePreview());combined.setAdjustViewBounds(true);combined.setMaxHeight(dp(260));label(l,"合成プレビュー（黒=未撮影）",13);l.addView(combined,new LinearLayout.LayoutParams(-1,-2));EditText ax=edit(l,"X",String.format(Locale.US,"%.2f",t.x()),true),ay=edit(l,"Y",String.format(Locale.US,"%.2f",t.y()),true),aw=edit(l,"幅",String.format(Locale.US,"%.2f",t.w()),true);button(l,"直前の位置を手動補正",()->{m.adjustLast(Double.parseDouble(ax.getText().toString()),Double.parseDouble(ay.getText().toString()),Double.parseDouble(aw.getText().toString()));showMosaic();});}
            if(m.pending!=null){label(l,"手動配置: 基準画像の左上座標と基準上の幅を指定（未検証）",13);EditText x=edit(l,"X","0",true),y=edit(l,"Y","0",true),w=edit(l,"幅","",true);button(l,"手動で配置",()->{double xx=Double.parseDouble(x.getText().toString()),yy=Double.parseDouble(y.getText().toString()),ww=Double.parseDouble(w.getText().toString());closePanel();job(()->{m.manual(xx,yy,ww);return "手動配置完了";});});}
            if(m.coverage().qualified()>=1-1e-12){label(l,"全範囲の目標密度を達成。画像の継ぎ目・手動配置は目視確認してください。",14);button(l,"1枚のPNGに書き出す",()->{String dest=folder;boolean unique=dedupe;closePanel();job(()->{Bitmap out=m.render();try{return store.save(out,dest,unique)?"合成PNG保存完了":"重複を除外";}finally{out.recycle();}});});}else label(l,"目標密度100%になると書き出し可能になります。",14);
            button(l,"合成を破棄して新規開始",()->{LinearLayout confirm=layout();label(confirm,"現在の合成作業を破棄しますか？",18);button(confirm,"破棄",()->{m.close();mosaic=null;mode="合成";closePanel();renderBubble();});button(confirm,"取消",this::showMosaic);openPanel(confirm);});}
        openPanel(l);}
    @Override public void onDestroy(){closing=true;if(recording||videoStarting)stopVideo(false);active=false;waiting=false;captureToken++;main.removeCallbacksAndMessages(null);if(candidate!=null){candidate.close();candidate=null;}closePanel();closeSelector();if(bubble!=null){try{wm.removeViewImmediate(bubble);}catch(Exception ignored){}}if(display!=null)display.release();if(reader!=null)reader.close();if(projection!=null){projection.unregisterCallback(projectionCallback);projection.stop();}work.execute(()->{if(mosaic!=null){mosaic.close();mosaic=null;}});work.shutdown();stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
}
