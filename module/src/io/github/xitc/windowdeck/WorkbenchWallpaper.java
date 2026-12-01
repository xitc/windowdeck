package io.github.xitc.windowdeck;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;

/** A normalized private copy; only the state provider exposes it to the two hosts. */
final class WorkbenchWallpaper {
 static final int REQUEST=4207;
 static final String PATH="wallpaper";
 static Uri uri(){return Uri.parse(BuildIdentity.STATE_URI+"/"+PATH);}
 static AtomicFile file(Context c){return new AtomicFile(new File(c.getFilesDir(),"workbench-wallpaper.png"));}
 static Bitmap decode(ImageDecoder.Source source) throws java.io.IOException {
  return ImageDecoder.decodeBitmap(source,(decoder,info,src)->{
   int w=info.getSize().getWidth(),h=info.getSize().getHeight();
   float scale=Math.min(1f,2048f/Math.max(w,h));
   decoder.setTargetSize(Math.max(1,Math.round(w*scale)),Math.max(1,Math.round(h*scale)));
   decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
  });
 }
 static void importImage(Context c,Uri uri) throws java.io.IOException {
  Bitmap bitmap=decode(ImageDecoder.createSource(c.getContentResolver(),uri));
  AtomicFile target=file(c);FileOutputStream out=null;
  try{
   out=target.startWrite();
   if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,out))throw new java.io.IOException("Image encoding failed");
   target.finishWrite(out);out=null;
  }finally{if(out!=null)target.failWrite(out);bitmap.recycle();}
 }
 static Bitmap read(Context c){
  try{return decode(ImageDecoder.createSource(c.getContentResolver(),uri()));}
  catch(Exception e){return null;}
 }
 private WorkbenchWallpaper(){}
}
