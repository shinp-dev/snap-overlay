package com.shinpstudio.snapoverlay;
import android.content.*;import android.database.Cursor;import android.graphics.Bitmap;import android.net.Uri;import android.provider.MediaStore;import java.io.*;import java.security.*;import java.text.SimpleDateFormat;import java.util.*;import java.util.zip.*;
final class CaptureStore {
    final Context ctx;final ContentResolver cr;CaptureStore(Context c){ctx=c;cr=c.getContentResolver();}
    static String folder(String s){s=s.trim();if(s.isEmpty()||s.length()>60||s.equals(".")||s.equals("..")||s.matches(".*[\\\\/:*?\"<>|\\p{Cntrl}].*"))throw new IllegalArgumentException("フォルダ名が無効です");return s;}
    String path(String folder){return "Pictures/SnapOverlay/"+folder(folder)+"/";}
    static String stamp(){return new SimpleDateFormat("yyyyMMdd_HHmmss_SSS",Locale.US).format(new Date());}
    static String hash(Bitmap b)throws Exception{MessageDigest d=MessageDigest.getInstance("SHA-256");java.nio.ByteBuffer buf=java.nio.ByteBuffer.allocate((b.getWidth()+2)*4);buf.putInt(b.getWidth()).putInt(b.getHeight());d.update(buf.array(),0,8);int[] row=new int[b.getWidth()];for(int y=0;y<b.getHeight();y++){b.getPixels(row,0,row.length,0,y,row.length,1);buf.clear();for(int v:row)buf.putInt(v);d.update(buf.array(),0,row.length*4);}StringBuilder hex=new StringBuilder();for(byte v:d.digest())hex.append(String.format(Locale.US,"%02x",v&255));return hex.toString();}
    Uri images=MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
    int count(String f){try(Cursor c=cr.query(images,new String[]{MediaStore.MediaColumns._ID},MediaStore.MediaColumns.RELATIVE_PATH+"=? AND "+MediaStore.MediaColumns.IS_PENDING+"=0",new String[]{path(f)},null)){return c==null?0:c.getCount();}}
    boolean exists(String f,String hash){try(Cursor c=cr.query(images,new String[]{MediaStore.MediaColumns._ID},MediaStore.MediaColumns.RELATIVE_PATH+"=? AND "+MediaStore.MediaColumns.DISPLAY_NAME+" LIKE ? AND "+MediaStore.MediaColumns.IS_PENDING+"=0",new String[]{path(f),"%_"+hash+".png"},null)){return c!=null&&c.moveToFirst();}}
    boolean save(Bitmap b,String f,boolean dedupe)throws Exception{String h=hash(b);if(dedupe&&exists(f,h))return false;write(images,path(f),stamp()+"_"+h+".png","image/png",o->{if(!b.compress(Bitmap.CompressFormat.PNG,100,o))throw new IOException("PNG保存失敗");});return true;}

    Uri saveStep(Bitmap bitmap,String dest,String batch,int step)throws Exception {
        return writePng(bitmap,dest,String.format(Locale.US,"%s_step_%02d.png",batch,step));
    }
    Uri saveSheet(Bitmap bitmap,String dest,String batch)throws Exception {
        return writePng(bitmap,dest,batch+"_steps.png");
    }
    private Uri writePng(Bitmap bitmap,String dest,String name)throws Exception {
        return write(images,path(dest),name,"image/png",out->{
            if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("PNG保存失敗");
        });
    }
    Uri videos=MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
    String videoPath(String f){return "Movies/SnapOverlay/"+folder(f)+"/";}
    int videoCount(String f){try(Cursor c=cr.query(videos,new String[]{MediaStore.MediaColumns._ID},MediaStore.MediaColumns.RELATIVE_PATH+"=? AND "+MediaStore.MediaColumns.IS_PENDING+"=0",new String[]{videoPath(f)},null)){return c==null?0:c.getCount();}}
    void saveVideo(File file,String f)throws Exception{
        write(videos,videoPath(f),stamp()+"_"+UUID.randomUUID().toString().substring(0,8)+".mp4","video/mp4",o->{try(InputStream in=new FileInputStream(file)){byte[] buf=new byte[65536];int n;while((n=in.read(buf))!=-1)o.write(buf,0,n);}});
    }
    interface Writer{void write(OutputStream o)throws Exception;}
    Uri write(Uri collection,String path,String name,String mime,Writer writer)throws Exception{ContentValues v=new ContentValues();v.put(MediaStore.MediaColumns.DISPLAY_NAME,name);v.put(MediaStore.MediaColumns.MIME_TYPE,mime);v.put(MediaStore.MediaColumns.RELATIVE_PATH,path);v.put(MediaStore.MediaColumns.IS_PENDING,1);Uri uri=cr.insert(collection,v);if(uri==null)throw new IOException("保存先作成失敗");try{try(OutputStream o=cr.openOutputStream(uri)){if(o==null)throw new IOException("保存先を開けません");writer.write(o);}v.clear();v.put(MediaStore.MediaColumns.IS_PENDING,0);if(cr.update(uri,v,null,null)!=1)throw new IOException("保存確定失敗");}catch(Exception|OutOfMemoryError e){cr.delete(uri,null,null);throw e;}return uri;}
    void zip(String f)throws Exception{write(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),"Download/SnapOverlay/",folder(f)+"_"+stamp()+".zip","application/zip",o->{try(ZipOutputStream z=new ZipOutputStream(o);Cursor c=cr.query(images,new String[]{MediaStore.MediaColumns._ID,MediaStore.MediaColumns.DISPLAY_NAME},MediaStore.MediaColumns.RELATIVE_PATH+"=? AND "+MediaStore.MediaColumns.IS_PENDING+"=0",new String[]{path(f)},"_id ASC")){if(c==null||!c.moveToFirst())throw new IOException("画像がありません");do{z.putNextEntry(new ZipEntry(c.getString(1)));try(InputStream in=cr.openInputStream(ContentUris.withAppendedId(images,c.getLong(0)))){if(in==null)throw new IOException("画像を開けません");byte[] buf=new byte[65536];int n;while((n=in.read(buf))!=-1)z.write(buf,0,n);}z.closeEntry();}while(c.moveToNext());z.finish();}});}
}
