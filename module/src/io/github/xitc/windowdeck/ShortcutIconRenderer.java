package io.github.xitc.windowdeck;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Process;
import android.os.UserHandle;
import android.util.Log;
import java.util.Collections;
import java.util.List;

/** Renders combined multi-app workbench icons and pins desktop shortcuts via ShortcutManager. */
final class ShortcutIconRenderer {
 private static final String TAG="WindowDeck";
 static final int ICON_SIZE_PX=288;

 enum PinResult { REQUESTED, UPDATED, UNSUPPORTED, INVALID, FAILED }

 private ShortcutIconRenderer(){}

 /** Loads an app icon for either the owner user or an 应用分身 profile. */
 static Drawable loadAppIcon(Context context,String componentWithUser){
  String[] parts=ShortcutGroup.splitComponentAndUser(componentWithUser);
  ComponentName cn=ComponentName.unflattenFromString(parts[0]);
  int user=0;
  try{user=Integer.parseInt(parts[1]);}catch(NumberFormatException ignored){}
  if(cn==null)return context.getDrawable(android.R.drawable.sym_def_app_icon);
  int selfUser=Process.myUid()/100000;
  if(user>0&&user!=selfUser){
   try{
    LauncherApps launcherApps=(LauncherApps)context.getSystemService(Context.LAUNCHER_APPS_SERVICE);
    if(launcherApps!=null){
     for(UserHandle profile:launcherApps.getProfiles()){
      int id=(Integer)UserHandle.class.getMethod("getIdentifier").invoke(profile);
      if(id!=user)continue;
      List<LauncherActivityInfo> activities=launcherApps.getActivityList(cn.getPackageName(),profile);
      for(LauncherActivityInfo info:activities){
       if(cn.equals(info.getComponentName())){
        Drawable badged=info.getBadgedIcon(0);
        if(badged!=null)return badged;
       }
      }
      if(!activities.isEmpty()){
       Drawable badged=activities.get(0).getBadgedIcon(0);
       if(badged!=null)return badged;
      }
     }
    }
   }catch(Throwable e){Log.w(TAG,"shortcut_clone_icon_failed comp="+componentWithUser,e);}
  }
  PackageManager pm=context.getPackageManager();
  try{
   Drawable activityIcon=pm.getActivityIcon(cn);
   if(activityIcon!=null)return activityIcon;
  }catch(Throwable ignored){}
  try{
   return pm.getApplicationIcon(cn.getPackageName());
  }catch(Throwable ignored){}
  return context.getDrawable(android.R.drawable.sym_def_app_icon);
 }

 /** Loads icons for all normalized components in order. */
 static Drawable[] loadIcons(Context context,String[] normalized){
  Drawable[] out=new Drawable[normalized.length];
  for(int i=0;i<normalized.length;i++)out[i]=loadAppIcon(context,normalized[i]);
  return out;
 }

 /** Renders a single Drawable into a square ARGB_8888 Bitmap for Compose/Canvas reuse. */
 static Bitmap drawableToBitmap(Drawable drawable,int size){
  int dim=Math.max(1,size);
  Bitmap bmp=Bitmap.createBitmap(dim,dim,Bitmap.Config.ARGB_8888);
  Canvas canvas=new Canvas(bmp);
  if(drawable!=null){
   Drawable copy=drawable.getConstantState()!=null?drawable.getConstantState().newDrawable().mutate():drawable;
   copy.setBounds(0,0,dim,dim);
   copy.draw(canvas);
  }
  return bmp;
 }

 /**
  * Renders the combined desktop shortcut bitmap mirroring the actual workbench layout.
  * Index 0 is the primary app; indices 1..n-1 are side-rail apps.
  */
 static Bitmap renderShortcutBitmap(Context context,String[] normalized,int layoutMode,boolean sideRight,int sizePx){
  Drawable[] icons=loadIcons(context,normalized);
  return renderShortcutBitmap(icons,normalized,layoutMode,sideRight,sizePx,false);
 }

 static Bitmap renderShortcutBitmap(Drawable[] icons,String[] normalized,int layoutMode,
   boolean sideRight,int sizePx,boolean darkPlate){
  int dim=Math.max(64,sizePx);
  Bitmap bitmap=Bitmap.createBitmap(dim,dim,Bitmap.Config.ARGB_8888);
  Canvas canvas=new Canvas(bitmap);
  float s=dim;

  // Frosted squircle workbench plate — readable on both light and dark wallpapers.
  float outerRadius=s*0.24f;
  RectF plate=new RectF(0f,0f,s,s);
  Paint bgPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
  bgPaint.setShader(new LinearGradient(
    0f,0f,s,s,
    darkPlate?0xFF282C34:0xFFF9FAFC,
    darkPlate?0xFF1B1E25:0xFFE7ECF3,
    Shader.TileMode.CLAMP));
  canvas.drawRoundRect(plate,outerRadius,outerRadius,bgPaint);

  // Subtle top highlight sheen for COUI glass-card depth.
  Paint sheenPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
  sheenPaint.setShader(new LinearGradient(
    0f,0f,0f,s*0.52f,
    darkPlate?0x1AFFFFFF:0x88FFFFFF,
    0x00FFFFFF,
    Shader.TileMode.CLAMP));
  canvas.drawRoundRect(plate,outerRadius,outerRadius,sheenPaint);

  // Subtle rail backdrop pocket separating side apps from primary app.
  float[][] tiles=ShortcutGroup.iconTiles(icons.length,layoutMode,sideRight,s);
  drawRailPocket(canvas,tiles,layoutMode,s,darkPlate);

  // Draw miniature app tiles: side apps first, primary app slightly elevated on top.
  for(int i=icons.length-1;i>=0;i--){
   if(i>=tiles.length)continue;
   boolean isPrimary=i==0;
   float[] t=tiles[i];
   RectF rect=new RectF(t[0],t[1],t[0]+t[2],t[1]+t[3]);
   float r=t[4];

   // Soft drop shadow beneath each app tile.
   Paint shadow=new Paint(Paint.ANTI_ALIAS_FLAG);
   shadow.setColor(darkPlate?0x44000000:0x1C101828);
   RectF shadowRect=new RectF(rect);
   shadowRect.offset(0f,s*(isPrimary?0.016f:0.010f));
   canvas.drawRoundRect(shadowRect,r,r,shadow);

   // Crisp tile backing so transparent adaptive icons still form clean cards.
   Paint tileBg=new Paint(Paint.ANTI_ALIAS_FLAG);
   tileBg.setColor(darkPlate?0xFF333844:0xFFFFFFFF);
   canvas.drawRoundRect(rect,r,r,tileBg);

   // Draw clipped app icon inside tile.
   int save=canvas.save();
   Path clip=new Path();
   clip.addRoundRect(rect,r,r,Path.Direction.CW);
   canvas.clipPath(clip);
   Drawable icon=icons[i];
   if(icon!=null){
    Drawable draw=icon.getConstantState()!=null?icon.getConstantState().newDrawable().mutate():icon;
    draw.setBounds(Math.round(rect.left),Math.round(rect.top),Math.round(rect.right),Math.round(rect.bottom));
    draw.draw(canvas);
   }
   canvas.restoreToCount(save);

   // Hairline border around each tile for definition.
   Paint stroke=new Paint(Paint.ANTI_ALIAS_FLAG);
   stroke.setStyle(Paint.Style.STROKE);
   stroke.setStrokeWidth(Math.max(1f,s*(isPrimary?0.009f:0.007f)));
   stroke.setColor(isPrimary?(darkPlate?0x33FFFFFF:0x22000000):(darkPlate?0x22FFFFFF:0x16000000));
   canvas.drawRoundRect(rect,r,r,stroke);

   // Primary accent dot indicator at top-center (subtle nod to workbench 3-dot bar).
   if(isPrimary){
    Paint dotPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
    dotPaint.setColor(darkPlate?0xCCFFFFFF:0xB31D2433);
    float dotR=Math.max(1.2f,s*0.010f);
    float dotY=Math.max(dotR*2f,rect.top-s*0.030f);
    float cx=rect.centerX();
    float step=dotR*3.0f;
    canvas.drawCircle(cx-step,dotY,dotR,dotPaint);
    canvas.drawCircle(cx,dotY,dotR,dotPaint);
    canvas.drawCircle(cx+step,dotY,dotR,dotPaint);
   }
  }

  // Outer hairline rim.
  Paint rim=new Paint(Paint.ANTI_ALIAS_FLAG);
  rim.setStyle(Paint.Style.STROKE);
  rim.setStrokeWidth(Math.max(1.5f,s*0.010f));
  rim.setColor(darkPlate?0x26FFFFFF:0x18000000);
  float inset=rim.getStrokeWidth()*0.5f;
  canvas.drawRoundRect(new RectF(inset,inset,s-inset,s-inset),outerRadius-inset,outerRadius-inset,rim);
  return bitmap;
 }

 private static void drawRailPocket(Canvas canvas,float[][] tiles,int layoutMode,float size,boolean darkPlate){
  if(tiles.length<2)return;
  float left=Float.MAX_VALUE,top=Float.MAX_VALUE,right=-Float.MAX_VALUE,bottom=-Float.MAX_VALUE;
  for(int i=1;i<tiles.length;i++){
   left=Math.min(left,tiles[i][0]);
   top=Math.min(top,tiles[i][1]);
   right=Math.max(right,tiles[i][0]+tiles[i][2]);
   bottom=Math.max(bottom,tiles[i][1]+tiles[i][3]);
  }
  float pad=size*0.028f;
  RectF pocket=new RectF(left-pad,top-pad,right+pad,bottom+pad);
  float radius=Math.min(pocket.width(),pocket.height())*0.30f;
  Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
  paint.setColor(darkPlate?0x22FFFFFF:0x10182738);
  canvas.drawRoundRect(pocket,radius,radius,paint);
 }

 /** Builds and pins (or updates) a desktop shortcut for the given app combination. */
 static PinResult requestPin(Context context,String[] rawComponents,String[] rawLabels,
   String customLabel,int layoutMode,boolean sideRight){
  String[] normalized=ShortcutGroup.normalize(rawComponents);
  if(normalized==null)return PinResult.INVALID;
  ShortcutManager manager=context.getSystemService(ShortcutManager.class);
  if(manager==null||!manager.isRequestPinShortcutSupported())return PinResult.UNSUPPORTED;

  int mode=ShortcutGroup.normalizeLayoutMode(layoutMode);
  String[] alignedLabels=ShortcutGroup.alignLabels(rawComponents,rawLabels,normalized);
  String label=ShortcutGroup.resolveLabel(customLabel,alignedLabels);
  String id=ShortcutGroup.shortcutId(normalized,mode);
  if(id==null)return PinResult.INVALID;

  try{
   Bitmap iconBitmap=renderShortcutBitmap(context,normalized,mode,sideRight,ICON_SIZE_PX);
   Intent launchIntent=new Intent(context.getPackageName()+ShortcutGroup.ACTION_LAUNCH_SUFFIX);
   launchIntent.setClass(context,ShortcutLaunchActivity.class);
   launchIntent.putExtra(ShortcutGroup.EXTRA_COMPONENTS,normalized);
   launchIntent.putExtra(ShortcutGroup.EXTRA_LABELS,alignedLabels);
   launchIntent.putExtra(ShortcutGroup.EXTRA_LAYOUT_MODE,mode);
   launchIntent.putExtra(ShortcutGroup.EXTRA_SIDE_RIGHT,sideRight);
   launchIntent.putExtra(ShortcutGroup.EXTRA_SHORTCUT_LABEL,label);

   ShortcutInfo info=new ShortcutInfo.Builder(context,id)
     .setShortLabel(label)
     .setLongLabel(label)
     .setIcon(Icon.createWithBitmap(iconBitmap))
     .setIntent(launchIntent)
     .build();

   List<ShortcutInfo> existing=manager.getPinnedShortcuts();
   if(existing!=null){
    for(ShortcutInfo pinned:existing){
     if(id.equals(pinned.getId())){
      boolean updated=manager.updateShortcuts(Collections.singletonList(info));
      Log.i(TAG,"shortcut_pin_updated id="+id+" count="+normalized.length+" mode="+mode+" ok="+updated);
      return updated?PinResult.UPDATED:PinResult.FAILED;
     }
    }
   }
   boolean requested=manager.requestPinShortcut(info,null);
   Log.i(TAG,"shortcut_pin_requested id="+id+" count="+normalized.length+" mode="+mode+" ok="+requested);
   return requested?PinResult.REQUESTED:PinResult.FAILED;
  }catch(Throwable e){
   Log.e(TAG,"shortcut_pin_failed id="+id,e);
   return PinResult.FAILED;
  }
 }
}
