package com.agentoffice.app;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import android.graphics.*;
import android.media.ExifInterface;
import android.net.Uri;
import android.util.Base64;
import android.webkit.WebResourceResponse;
import java.io.*;
import java.util.UUID;
import org.json.JSONObject;

final class PhotoStore extends SQLiteOpenHelper {
    private final File dir;
    private final ContentResolver resolver;
    PhotoStore(Context context) {
        super(context,"attachments.db",null,1);
        dir=new File(context.getFilesDir(),"photos");
        resolver=context.getContentResolver();
    }
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE photos(id TEXT PRIMARY KEY,path TEXT NOT NULL,bytes INTEGER,w INTEGER,h INTEGER)");
    }
    public void onUpgrade(SQLiteDatabase db,int oldV,int newV) { throw new IllegalStateException(); }
    private File file(String id,String suffix) throws IOException {
        if(!id.matches("[0-9a-f-]{36}"))throw new IOException();
        return new File(dir,id+suffix);
    }
    private static Bitmap decode(File f,int edge) throws IOException {
        BitmapFactory.Options o=new BitmapFactory.Options();
        o.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(f.getPath(),o);
        int max=Math.max(o.outWidth,o.outHeight);
        o.inSampleSize=1;
        while(max/o.inSampleSize>edge*1.25)o.inSampleSize*=2;
        o.inJustDecodeBounds=false;
        Bitmap b=BitmapFactory.decodeFile(f.getPath(),o);
        if(b==null)throw new IOException();
        int orientation=1;
        try { orientation=new ExifInterface(f.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION,1); }
        catch(IOException ignored){}
        Matrix m=new Matrix();
        switch(orientation){
            case 2:m.setScale(-1,1);break;
            case 3:m.setRotate(180);break;
            case 4:m.setScale(1,-1);break;
            case 5:m.setRotate(90);m.postScale(-1,1);break;
            case 6:m.setRotate(90);break;
            case 7:m.setRotate(-90);m.postScale(-1,1);break;
            case 8:m.setRotate(-90);break;
        }
        float scale=Math.min(1f,(float)edge/Math.max(b.getWidth(),b.getHeight()));
        m.postScale(scale,scale);
        Bitmap result=Bitmap.createBitmap(b,0,0,b.getWidth(),b.getHeight(),m,true);
        if(result!=b)b.recycle();
        return result;
    }
    JSONObject importPhoto(Uri uri) throws Exception {
        if(!"content".equals(uri.getScheme()))throw new IOException();
        dir.mkdirs();
        String id=UUID.randomUUID().toString();
        File original=file(id,".original"), thumb=file(id,".jpg");
        boolean done=false;
        try {
            int size=0;
            try(InputStream in=resolver.openInputStream(uri);OutputStream out=new FileOutputStream(original)){
                byte[] buf=new byte[32768];
                for(int n;(n=in.read(buf))!=-1;){
                    size+=n;
                    if(size>20*1024*1024)return new JSONObject().put("error","原图超过 20 MB，请先缩小图片。");
                    out.write(buf,0,n);
                }
            }
            BitmapFactory.Options o=new BitmapFactory.Options();
            o.inJustDecodeBounds=true;
            BitmapFactory.decodeFile(original.getPath(),o);
            int w=o.outWidth,h=o.outHeight;
            if(w<=0||h<=0||!java.util.Arrays.asList("image/jpeg","image/png","image/webp").contains(o.outMimeType))
                return new JSONObject().put("error","无法读取，请选择 JPG、PNG 或 WebP 图片。");
            if((long)w*h>40000000||Math.max(w,h)>12000)
                return new JSONObject().put("error","原图超过 4000 万像素或长边超过 12000，请先缩小。");
            Bitmap b=decode(original,360);
            try(OutputStream out=new FileOutputStream(thumb)){
                if(!b.compress(Bitmap.CompressFormat.JPEG,83,out))throw new IOException();
            }finally{b.recycle();}
            ContentValues v=new ContentValues();
            v.put("id",id);v.put("path",original.getAbsolutePath());v.put("bytes",size);v.put("w",w);v.put("h",h);
            getWritableDatabase().insertOrThrow("photos",null,v);
            done=true;
            return new JSONObject().put("id",id).put("label","[图片：截图，"+w+"×"+h+"，约"+((size+1023)/1024)+" KB]").put("w",w).put("h",h);
        }finally{if(!done){original.delete();thumb.delete();}}
    }
    void remove(String id)throws IOException{
        File original=file(id,".original");
        getWritableDatabase().delete("photos","id=?",new String[]{id});
        original.delete();file(id,".jpg").delete();
    }
    private File lookup(String id)throws IOException{
        File f=file(id,".original");
        try(Cursor c=getReadableDatabase().rawQuery("SELECT path FROM photos WHERE id=?",new String[]{id})){
            if(!c.moveToFirst()||!f.getAbsolutePath().equals(c.getString(0)))throw new IOException();
        }
        return f;
    }
    WebResourceResponse open(String id,boolean full)throws IOException{
        File f=lookup(id);
        BitmapFactory.Options o=new BitmapFactory.Options();
        if(full){o.inJustDecodeBounds=true;BitmapFactory.decodeFile(f.getPath(),o);}
        return new WebResourceResponse(full?o.outMimeType:"image/jpeg",null,200,"OK",
            java.util.Collections.singletonMap("Cache-Control","no-store"),new FileInputStream(full?f:file(id,".jpg")));
    }
    synchronized String encode(String id,int kb)throws Exception{
        File f=lookup(id);
        int limit=Math.min(2048,Math.max(128,kb))*1024;
        for(int edge:new int[]{1600,1024,640,384}){
            Bitmap b=decode(f,edge);
            try{
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                for(int q:new int[]{86,66,46}){
                    out.reset();
                    if(b.compress(Bitmap.CompressFormat.JPEG,q,out)&&out.size()<=limit)
                        return Base64.encodeToString(out.toByteArray(),Base64.NO_WRAP);
                }
            }finally{b.recycle();}
        }
        throw new IOException();
    }
}
