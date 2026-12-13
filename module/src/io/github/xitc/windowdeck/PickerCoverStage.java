package io.github.xitc.windowdeck;

import android.animation.ValueAnimator;
import android.content.ComponentName;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.view.ViewTreeObserver;
import android.view.animation.AnimationUtils;
import android.widget.FrameLayout;
import java.util.Arrays;
import java.util.function.Supplier;

/** Owns the launcher picker icon, surface, and backdrop prelude shown over a handoff cover. */
final class PickerCoverStage {
 private static final String TAG="WindowDeck";

 interface Host {
  boolean closed();
  boolean dispatched();
  boolean displaySnapshot();
  boolean bitmapHasContent();
  String reason();
  Handler main();
  long started();
  FrameLayout view();
  SnapshotMotionView scene();
  Bitmap bitmap();
  int captureWidth();
  int captureHeight();
  int captureRotation();
  int viewportTurns();
 }

 private final Host host;
 private Bundle origin;
 private Supplier<Bitmap> wallpaper;
 private PickerIconDrawable icon;
 private PickerPoseSurface surface;
 private Bitmap content;
 private Bitmap hardwarePreview;
 private ArrivalMotion.DesktopPath path;
 private PickerBackdrop background;
 private Runnable frame;
 private boolean surfaceAttached;
 private long lastFrame,frameGap;
 private int frames,movedFrames;

 PickerCoverStage(Host host){this.host=host;}

 // Launcher 17.5.5 ht7.a -> f9.n reads the system's existing thumbnail by task ID.
 private static Bitmap cachedPickerFrame(int task,ComponentName selected,int rotation){
  if(selected==null)return null;
  try{
   Class<?> api=Class.forName("android.window.TaskSnapshotManager");
   Object manager=api.getMethod("getInstance").invoke(null);
   Object snapshot=api.getMethod("getTaskSnapshot",int.class,int.class).invoke(manager,task,1);
   if(snapshot==null)return null;
   Class<?> type=snapshot.getClass();
   try{
    ComponentName top=(ComponentName)type.getMethod("getTopActivityComponent").invoke(snapshot);
    if(top==null||!selected.getPackageName().equals(top.getPackageName())
      ||!Boolean.TRUE.equals(type.getMethod("isRealSnapshot").invoke(snapshot))
      ||!Integer.valueOf(rotation).equals(type.getMethod("getRotation").invoke(snapshot))
      ||!Boolean.TRUE.equals(type.getMethod("isBufferValid").invoke(snapshot)))return null;
    return (Bitmap)type.getMethod("wrapToBitmap").invoke(snapshot);
   }finally{type.getMethod("closeBuffer").invoke(snapshot);}
  }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
   Log.w(TAG,"picker_cached_snapshot_unavailable task="+task,e);return null;
  }
 }

 void prepare(Bundle origin,Supplier<Bitmap> wallpaper){
  if(!host.closed()&&!host.dispatched()&&host.displaySnapshot()&&host.bitmapHasContent()&&"hang_front".equals(host.reason())
    &&origin!=null&&HandoffCapture.usable(wallpaper.get())){
   this.origin=origin;this.wallpaper=wallpaper;
   FrameLayout view=host.view();
   // Layout resolves the screen coordinates before the first buffer is drawn.
   // Raising the destination still requires that buffer's commit callback.
   view.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener(){
    public boolean onPreDraw(){
     FrameLayout current=host.view();
     if(current!=null)current.getViewTreeObserver().removeOnPreDrawListener(this);
     if(!host.closed()&&!host.dispatched())tryStart();
     return true;
    }
   });
   int task=origin.getInt("previewTask",-1);
   if(task>=0)new Thread(()->{
    ComponentName selected=ComponentName.unflattenFromString(origin.getString("component"));
    Bitmap cached=cachedPickerFrame(task,selected,origin.getInt("rotation",-1));
    boolean fromCache=HandoffCapture.usable(cached)&&cached.getWidth()<cached.getHeight();
    Bitmap captured=fromCache?cached:HandoffCapture.captureTask(task);
    if(HandoffCapture.usable(captured)&&captured.getWidth()<captured.getHeight()&&(fromCache||HandoffCapture.visibleTaskFrame(captured))){
     // Build the opaque HARDWARE bitmap off the UI and VSync threads.
     Bitmap prepared=PickerPoseSurface.preparePreview(captured,origin.getInt("previewColor",Ui.CARD));
     host.main().post(()->{if(!host.closed()&&PickerCoverStage.this.origin==origin){
      content=captured;hardwarePreview=prepared!=null?prepared:captured;
      if(surface!=null)surface.preview(hardwarePreview);
      Log.i(TAG,"picker_preview_task_ready task="+task+" cached="+fromCache+" hw="+(prepared!=null));
     }});
    }
   },"WindowDeck-picker-preview").start();
  }
 }

 void tryStart(){
  if(path!=null||origin==null)return;
  try{start();}
  catch(RuntimeException e){clear();Log.w(TAG,"picker_icon_motion_unavailable",e);}
 }

 void onViewportChanged(int viewportTurns,int vw,int vh){
  if(path!=null&&(viewportTurns!=0||vw!=host.captureWidth()||vh!=host.captureHeight())){
   path.abandon();
   clear();
  }
 }

 boolean needsFallbackFrameBeforeDispatch(){
  return path!=null&&movedFrames==0&&surface==null;
 }

 private void start(){
  FrameLayout view=host.view();
  SnapshotMotionView scene=host.scene();
  int captureWidth=host.captureWidth(),captureHeight=host.captureHeight();
  if(origin==null||view==null||host.viewportTurns()!=0||host.captureRotation()!=0
    ||origin.getInt("rotation",-1)!=0||origin.getInt("display",-1)!=0)return;
  Rect viewport=origin.getParcelable("viewport",Rect.class);
  Rect bounds=origin.getParcelable("bounds",Rect.class);
  if(viewport==null||bounds==null||bounds.isEmpty()||!viewport.contains(bounds)
    ||viewport.width()!=captureWidth||viewport.height()!=captureHeight
    ||view.getWidth()!=captureWidth||view.getHeight()!=captureHeight)return;
  int[] location=new int[2];view.getLocationOnScreen(location);
  if(location[0]!=0||location[1]!=0||viewport.left!=0||viewport.top!=0||!ValueAnimator.areAnimatorsEnabled())return;
  float[] target=origin.getFloatArray("previewBox");
  if(target==null||target.length!=4)return;
  for(float v:target)if(!Float.isFinite(v))return;
  if(target[0]<0||target[1]<0||target[2]<=0||target[3]<=0
    ||target[0]+target[2]>captureWidth||target[1]+target[3]>captureHeight)return;
  Bitmap wallpaperBitmap=wallpaper.get();
  if(!HandoffCapture.usable(wallpaperBitmap))return;
  int[] source=ArrivalMotion.desktopIconBox(bounds.left-location[0],bounds.top-location[1],bounds.width(),bounds.height());
  long clockStart=AnimationUtils.currentAnimationTimeMillis();
  path=LauncherOpenChannels.path(origin,source,target,clockStart);
  if(path==null)return;
  if(scene.isHardwareAccelerated())background=PickerBackdrop.create(origin,path,host.bitmap(),wallpaperBitmap);
  if(background!=null){
   scene.pickerBackground(background);
   Log.i(TAG,"picker_backdrop_cover blur="+origin.getBoolean("openBackdropBlur"));
  }
  float endRadius=Ui.dp(view.getContext(),Ui.MAIN_RADIUS);
  PickerIconDrawable drawable=new PickerIconDrawable(origin);
  drawable.placePreview(new float[]{bounds.left,bounds.top,bounds.width(),bounds.height()},origin.getFloat("openRadius"),0f,null);
  view.getOverlay().add(drawable);
  icon=drawable;
  surfaceAttached=false;
  surface=PickerPoseSurface.start(view,drawable,background,origin,
    LauncherOpenChannels.path(origin,source,target,clockStart),endRadius,
    ()->{
     if(host.closed()||surface==null)return;
     surfaceAttached=true;
     if(surface.hasBackdrop()){
      SnapshotMotionView currentScene=host.scene();
      FrameLayout currentView=host.view();
      if(currentScene!=null)currentScene.pickerSurfaceOwned(true);
      if(frame!=null&&currentView!=null)currentView.removeCallbacks(frame);
     }
    },
    ()->{
     if(host.closed())return;
     surfaceAttached=false;
     SnapshotMotionView currentScene=host.scene();
     FrameLayout currentView=host.view();
     if(currentScene!=null)currentScene.pickerSurfaceOwned(false);
     if(frame!=null&&currentView!=null){currentView.removeCallbacks(frame);currentView.postOnAnimation(frame);}
    });
  if(surface!=null&&hardwarePreview!=null)surface.preview(hardwarePreview);
  frame=()->{
   FrameLayout currentView=host.view();
   SnapshotMotionView currentScene=host.scene();
   if(path==null||currentView==null)return;
   if(surfaceAttached&&surface!=null&&surface.hasBackdrop())return;
   long now=SystemClock.uptimeMillis();
   if(frames>0)frameGap=Math.max(frameGap,now-lastFrame);
   lastFrame=now;
   frames++;
   ArrivalMotion.DesktopFrame sample=path.prelude(AnimationUtils.currentAnimationTimeMillis());
   float[] box=sample.box(0,0);
   currentView.postOnAnimation(frame);
   Bitmap backdrop=HandoffCapture.usable(wallpaperBitmap)?wallpaperBitmap:wallpaper.get();
   float windowAlpha=path.windowAlpha(box);
   if(background==null)currentScene.pickerBackdrop(backdrop,windowAlpha);
   if(surfaceAttached)return;
   if(Log.isLoggable("WindowDeckMotion",Log.DEBUG))
    Log.d("WindowDeckMotion","picker_cover center_size="+Arrays.toString(sample.value)
     +" velocity_px_ms="+Arrays.toString(sample.velocity));
   if(!drawable.placePreview(box,path.radius(path.lastPreludeTime(),endRadius),windowAlpha,content))return;
   if(++movedFrames==1)
    currentView.getViewTreeObserver().registerFrameCommitCallback(()->host.main().post(()->{
     if(!host.closed()&&icon==drawable)Log.i(TAG,"picker_icon_motion_frame ms="+(SystemClock.uptimeMillis()-host.started()));
    }));
  };
  Log.i(TAG,"picker_icon_motion_start glyph="+drawable.hasGlyph()+" surface="+(surface!=null)+" ms="+(SystemClock.uptimeMillis()-host.started()));
  view.postOnAnimation(frame);
 }

 ArrivalMotion.DesktopPath path(Bundle expectedOrigin,Rect viewport){
  FrameLayout view=host.view();
  if(host.closed()||origin!=expectedOrigin||path==null||view==null||host.viewportTurns()!=0
    ||view.getWidth()!=host.captureWidth()||view.getHeight()!=host.captureHeight())return null;
  int[] location=new int[2];view.getLocationOnScreen(location);
  if(location[0]!=viewport.left||location[1]!=viewport.top)return null;
  return path;
 }

 /** Advance path to at least the latest frame submitted by the VSync surface. */
 long syncPath(long frameTime){
  if(path==null)return 0;
  long submitted=surface==null?0:surface.submittedTime();
  long target=Math.max(frameTime,submitted);
  if(target>0&&path.elapsed(target)>path.lastPreludeTime())path.prelude(target);
  return target;
 }

 void continueBackground(PickerBackdrop.Root root){
  if(background==null||background.finished(AnimationUtils.currentAnimationTimeMillis())){
   root.show(null);return;
  }
  root.show(background);
  Log.i(TAG,"picker_backdrop_host elapsed_ms="+path.elapsed(AnimationUtils.currentAnimationTimeMillis()));
 }

 void clear(){
  FrameLayout view=host.view();
  SnapshotMotionView scene=host.scene();
  if(frame!=null&&view!=null)view.removeCallbacks(frame);
  if(frames>0)Log.i(TAG,"picker_icon_motion_stats callbacks="+frames+" moved="+movedFrames
   +" callback_gap_max_ms="+frameGap);
  frames=movedFrames=0;
  lastFrame=frameGap=0;
  surfaceAttached=false;
  if(surface!=null){
   long time=surface.submittedTime();
   if(time>0&&path!=null&&path.elapsed(time)>path.lastPreludeTime())path.prelude(time);
   surface.close();surface=null;
  }
  frame=null;path=null;
  if(icon!=null&&view!=null)view.getOverlay().remove(icon);
  icon=null;origin=null;wallpaper=null;content=null;hardwarePreview=null;
  background=null;
  if(scene!=null){scene.pickerSurfaceOwned(false);scene.pickerBackground(null);scene.pickerBackdrop(null,0f);}
 }
}
