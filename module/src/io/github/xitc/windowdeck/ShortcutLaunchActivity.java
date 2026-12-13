package io.github.xitc.windowdeck;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Toast;

/**
 * Trampoline Activity launched by pinned desktop app-group shortcuts.
 *
 * <p>Plays an immediate spring-driven icon-lift preview from {@link android.content.Intent#getSourceBounds()}
 * while dispatching the workbench launch command in parallel, eliminating cold-launch dead air.
 */
public final class ShortcutLaunchActivity extends Activity {
 private static final String TAG="WindowDeck";
 private static final long WATCHDOG_MS=2600;

 private final Handler main=new Handler(Looper.getMainLooper());
 private ValueAnimator animator;
 private boolean launchedHost,finished;
 private final Runnable watchdog=()->{
  if(!finished){
   Log.i(TAG,"shortcut_launch_watchdog_finish");
   finishQuietly();
  }
 };

 @Override protected void onCreate(Bundle state){
  super.onCreate(state);
  overrideActivityTransition(OVERRIDE_TRANSITION_OPEN,0,0);
  configureWindow();

  String[] rawComponents=getIntent().getStringArrayExtra(ShortcutGroup.EXTRA_COMPONENTS);
  String[] normalized=ShortcutGroup.normalize(rawComponents);
  if(normalized==null){
   Toast.makeText(getApplicationContext(),"应用组合快捷方式配置无效。",Toast.LENGTH_SHORT).show();
   finishQuietly();
   return;
  }

  int layoutMode=ShortcutGroup.normalizeLayoutMode(
    getIntent().getIntExtra(ShortcutGroup.EXTRA_LAYOUT_MODE,PaneLayout.LEFT_RIGHT));
  boolean sideRight=getIntent().getBooleanExtra(ShortcutGroup.EXTRA_SIDE_RIGHT,
    MainWindowSettings.readLayout(this).getBoolean(SideWindowSettings.RIGHT,false));
  String title=getIntent().getStringExtra(ShortcutGroup.EXTRA_SHORTCUT_LABEL);
  if(title==null||title.trim().isEmpty()){
   String[] labels=ShortcutGroup.alignLabels(rawComponents,
     getIntent().getStringArrayExtra(ShortcutGroup.EXTRA_LABELS),normalized);
   title=ShortcutGroup.defaultLabel(labels);
  }

  Rect displayBounds=getWindowManager().getMaximumWindowMetrics().getBounds();
  Rect rawSource=getIntent().getSourceBounds();
  int[] sourceBounds=rawSource==null?null:ShortcutGroup.sanitizeSourceBounds(
    new int[]{rawSource.left,rawSource.top,rawSource.width(),rawSource.height()},
    displayBounds.width(),displayBounds.height());

  Drawable[] icons=ShortcutIconRenderer.loadIcons(this,normalized);
  PreludeView prelude=new PreludeView(this,icons,layoutMode,sideRight,title,sourceBounds);
  setContentView(prelude);

  animator=ValueAnimator.ofFloat(0f,1f);
  animator.setDuration(ShortcutEntranceMotion.PRELUDE_MS);
  animator.setInterpolator(null);
  animator.addUpdateListener(a->prelude.setFraction((Float)a.getAnimatedValue()));
  prelude.post(()->{if(!finished&&animator!=null)animator.start();});

  boolean atomicRotate=SideWindowSettings.local(this);
  String command=WorkbenchLaunch.command(normalized,atomicRotate,false,layoutMode,true,sourceBounds);
  if(command==null){
   Toast.makeText(getApplicationContext(),WorkbenchLaunch.SELECT_APPS,Toast.LENGTH_SHORT).show();
   finishQuietly();
   return;
  }

  Log.i(TAG,"shortcut_launch_dispatch count="+normalized.length+" mode="+layoutMode+" source="+(sourceBounds!=null));
  main.postDelayed(watchdog,WATCHDOG_MS);
  WorkbenchLaunch.send(command,(success,message)->{
   if(finished)return;
   if(!success){
    Toast.makeText(getApplicationContext(),message,Toast.LENGTH_LONG).show();
    finishQuietly();
   }else{
    launchedHost=true;
    // Allow container handoff via onStop; keep a short grace fallback if container was already front.
    main.removeCallbacks(watchdog);
    main.postDelayed(watchdog,1200);
   }
  });
 }

 @Override protected void onStop(){
  super.onStop();
  if(launchedHost||!isChangingConfigurations())finishQuietly();
 }

 @Override protected void onDestroy(){
  main.removeCallbacksAndMessages(null);
  if(animator!=null){animator.cancel();animator=null;}
  super.onDestroy();
 }

 private void configureWindow(){
  Window window=getWindow();
  window.setDecorFitsSystemWindows(false);
  window.setStatusBarColor(Color.TRANSPARENT);
  window.setNavigationBarColor(Color.TRANSPARENT);
  WindowManager.LayoutParams lp=window.getAttributes();
  lp.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
  window.setAttributes(lp);
 }

 private void finishQuietly(){
  if(finished)return;
  finished=true;
  main.removeCallbacksAndMessages(null);
  if(animator!=null){animator.cancel();animator=null;}
  finish();
  overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE,0,0);
 }

 private static final class PreludeView extends View {
  private final Drawable[] icons;
  private final int layoutMode;
  private final boolean sideRight;
  private final String title;
  private final int[] sourceBounds;
  private final Paint scrimPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint cardPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint rimPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint pocketPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint tileBgPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint tileStrokePaint=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint titlePaint=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF cardRect=new RectF();
  private final RectF tileRect=new RectF();
  private final Path clipPath=new Path();
  private float fraction;

  PreludeView(Context context,Drawable[] icons,int layoutMode,boolean sideRight,String title,int[] sourceBounds){
   super(context);
   this.icons=icons;
   this.layoutMode=layoutMode;
   this.sideRight=sideRight;
   this.title=title;
   this.sourceBounds=sourceBounds;
   float density=context.getResources().getDisplayMetrics().density;
   rimPaint.setStyle(Paint.Style.STROKE);
   rimPaint.setStrokeWidth(Math.max(1f,density));
   rimPaint.setColor(0x28FFFFFF);
   pocketPaint.setColor(0x16182738);
   tileBgPaint.setColor(0xFFFFFFFF);
   tileStrokePaint.setStyle(Paint.Style.STROKE);
   tileStrokePaint.setStrokeWidth(Math.max(1f,density*0.75f));
   tileStrokePaint.setColor(0x1A000000);
   titlePaint.setColor(0xFFF5F7FB);
   titlePaint.setTextSize(15f*density);
   titlePaint.setTextAlign(Paint.Align.CENTER);
  }

  void setFraction(float value){
   fraction=value;
   invalidate();
  }

  @Override protected void onDraw(Canvas canvas){
   int w=getWidth(),h=getHeight();
   if(w<=0||h<=0)return;

   // Smooth scrim ramp over desktop wallpaper.
   int scrimAlpha=Math.round(255f*ShortcutEntranceMotion.preludeScrimAlpha(fraction));
   scrimPaint.setColor(Color.argb(scrimAlpha,12,15,22));
   canvas.drawRect(0,0,w,h,scrimPaint);

   // Spring-driven card lifting from sourceBounds toward stage center.
   float[] box=ShortcutEntranceMotion.preludeBox(sourceBounds,w,h,fraction);
   cardRect.set(box[0],box[1],box[0]+box[2],box[1]+box[3]);
   float minSide=Math.min(box[2],box[3]);
   float radius=MotionSpec.lerp(minSide*0.24f,Ui.dp(getContext(),26),MotionSpec.geometry(fraction));

   cardPaint.setShader(new LinearGradient(
     cardRect.left,cardRect.top,cardRect.right,cardRect.bottom,
     0xF4F7F9FC,0xEBE4EAF3,Shader.TileMode.CLAMP));
   canvas.drawRoundRect(cardRect,radius,radius,cardPaint);
   canvas.drawRoundRect(cardRect,radius,radius,rimPaint);

   // Centered miniature workbench tile preview scaling cleanly inside the lifting card.
   float square=Math.min(box[2],box[3])*0.86f;
   float ox=cardRect.centerX()-square*0.5f;
   float oy=cardRect.centerY()-square*0.5f;
   float[][] tiles=ShortcutGroup.iconTiles(icons.length,layoutMode,sideRight,square);
   if(tiles.length>=2){
    float pl=Float.MAX_VALUE,pt=Float.MAX_VALUE,pr=-Float.MAX_VALUE,pb=-Float.MAX_VALUE;
    for(int i=1;i<tiles.length;i++){
     pl=Math.min(pl,ox+tiles[i][0]);
     pt=Math.min(pt,oy+tiles[i][1]);
     pr=Math.max(pr,ox+tiles[i][0]+tiles[i][2]);
     pb=Math.max(pb,oy+tiles[i][1]+tiles[i][3]);
    }
    float pad=square*0.03f;
    float pRadius=Math.min(pr-pl+pad*2f,pb-pt+pad*2f)*0.28f;
    canvas.drawRoundRect(pl-pad,pt-pad,pr+pad,pb+pad,pRadius,pRadius,pocketPaint);
   }
   for(int i=icons.length-1;i>=0;i--){
    if(i>=tiles.length)continue;
    float[] t=tiles[i];
    tileRect.set(ox+t[0],oy+t[1],ox+t[0]+t[2],oy+t[1]+t[3]);
    float tr=t[4];
    canvas.drawRoundRect(tileRect,tr,tr,tileBgPaint);
    int save=canvas.save();
    clipPath.rewind();
    clipPath.addRoundRect(tileRect,tr,tr,Path.Direction.CW);
    canvas.clipPath(clipPath);
    Drawable icon=icons[i];
    if(icon!=null){
     icon.setBounds(Math.round(tileRect.left),Math.round(tileRect.top),
       Math.round(tileRect.right),Math.round(tileRect.bottom));
     icon.draw(canvas);
    }
    canvas.restoreToCount(save);
    canvas.drawRoundRect(tileRect,tr,tr,tileStrokePaint);
   }

   // Subtle label fade below preview card.
   float labelProgress=Math.max(0f,Math.min(1f,(fraction-0.18f)/0.45f));
   if(labelProgress>0f&&title!=null&&!title.isEmpty()){
    titlePaint.setAlpha(Math.round(235f*labelProgress));
    canvas.drawText(title,cardRect.centerX(),cardRect.bottom+Ui.dp(getContext(),28),titlePaint);
   }
  }
 }
}
