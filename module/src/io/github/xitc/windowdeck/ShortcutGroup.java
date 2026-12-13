package io.github.xitc.windowdeck;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;

/** Pure data model, validation, naming and icon geometry for pinned app-group shortcuts. */
final class ShortcutGroup {
 static final int MIN_APPS=2;
 static final int MAX_APPS=Caps.MAX_TASKS;
 static final int MAX_LABEL_LENGTH=20;

 static final String ACTION_LAUNCH_SUFFIX=".LAUNCH_GROUP_SHORTCUT";
 static final String ACTION_PIN_SUFFIX=".PIN_GROUP_SHORTCUT";

 static final String EXTRA_COMPONENTS="windowdeck_shortcut_components";
 static final String EXTRA_LABELS="windowdeck_shortcut_labels";
 static final String EXTRA_LAYOUT_MODE="windowdeck_layout_mode";
 static final String EXTRA_SIDE_RIGHT="windowdeck_shortcut_side_right";
 static final String EXTRA_SHORTCUT_ENTRANCE="windowdeck_shortcut_entrance";
 static final String EXTRA_SOURCE_BOUNDS="windowdeck_shortcut_source_bounds";
 static final String EXTRA_SHORTCUT_LABEL="windowdeck_shortcut_label";

 private ShortcutGroup(){}

 static int normalizeLayoutMode(int mode){
  return mode==PaneLayout.TOP_BOTTOM||mode==PaneLayout.TASKBAR?mode:PaneLayout.LEFT_RIGHT;
 }

 /** Splits "pkg/cls|user" into [pkg/cls, userIdString], defaulting user to 0. */
 static String[] splitComponentAndUser(String raw){
  if(raw==null)return new String[]{"","0"};
  String trimmed=raw.trim();
  int bar=trimmed.lastIndexOf('|');
  if(bar>=0){
   String suffix=trimmed.substring(bar+1);
   if(!suffix.isEmpty()){
    try{
     int user=Integer.parseInt(suffix);
     if(user>=0)return new String[]{trimmed.substring(0,bar).trim(),String.valueOf(user)};
    }catch(NumberFormatException ignored){}
   }
  }
  return new String[]{trimmed,"0"};
 }

 /** Extracts the package name from a flattened component ("pkg/cls" or "pkg/.Cls"), or null if invalid. */
 static String packageOf(String flatComponent){
  if(flatComponent==null||flatComponent.isEmpty())return null;
  int slash=flatComponent.indexOf('/');
  if(slash<=0||slash>=flatComponent.length()-1)return null;
  if(flatComponent.indexOf('/',slash+1)>=0)return null;
  for(int i=0;i<flatComponent.length();i++){
   if(Character.isWhitespace(flatComponent.charAt(i)))return null;
  }
  return flatComponent.substring(0,slash);
 }

 /** Normalizes and deduplicates 2..5 app components, preserving clone user suffixes. */
 static String[] normalize(String[] raw){
  if(raw==null||raw.length<MIN_APPS)return null;
  ArrayList<String> out=new ArrayList<>(MAX_APPS);
  HashSet<String> seen=new HashSet<>();
  for(String entry:raw){
   if(entry==null)continue;
   String[] parts=splitComponentAndUser(entry);
   String pkg=packageOf(parts[0]);
   if(pkg==null)continue;
   String key=pkg+"|"+parts[1];
   if(!seen.add(key))continue;
   int user=Integer.parseInt(parts[1]);
   out.add(user>0?parts[0]+"|"+user:parts[0]);
   if(out.size()>=MAX_APPS)break;
  }
  return out.size()>=MIN_APPS?out.toArray(new String[0]):null;
 }

 /** Aligns optional display labels with normalized components using fallback package names. */
 static String[] alignLabels(String[] rawComponents,String[] rawLabels,String[] normalized){
  if(normalized==null)return new String[0];
  String[] result=new String[normalized.length];
  for(int i=0;i<normalized.length;i++){
   String chosen=null;
   if(rawComponents!=null&&rawLabels!=null){
    String[] targetParts=splitComponentAndUser(normalized[i]);
    String targetKey=packageOf(targetParts[0])+"|"+targetParts[1];
    for(int j=0;j<rawComponents.length&&j<rawLabels.length;j++){
     if(rawComponents[j]==null)continue;
     String[] parts=splitComponentAndUser(rawComponents[j]);
     String pkg=packageOf(parts[0]);
     if(pkg!=null&&targetKey.equals(pkg+"|"+parts[1])){
      String candidate=cleanText(rawLabels[j]);
      if(!candidate.isEmpty()){chosen=candidate;break;}
     }
    }
   }
   if(chosen==null){
    String[] parts=splitComponentAndUser(normalized[i]);
    String pkg=packageOf(parts[0]);
    chosen=pkg==null?"应用":shortPackageFallback(pkg);
   }
   result[i]=chosen;
  }
  return result;
 }

 /** Produces a concise, readable default desktop shortcut title for 2..5 apps. */
 static String defaultLabel(String[] labels){
  if(labels==null||labels.length==0)return "多窗组合";
  ArrayList<String> clean=new ArrayList<>(labels.length);
  for(String item:labels){
   String text=cleanText(item);
   if(!text.isEmpty())clean.add(text);
  }
  if(clean.isEmpty())return "多窗组合";
  if(clean.size()==1)return clampLabel(clean.get(0));
  if(clean.size()==2){
   String joined=clean.get(0)+" · "+clean.get(1);
   if(joined.length()<=MAX_LABEL_LENGTH)return joined;
   return clampLabel(clean.get(0)+"+"+clean.get(1));
  }
  String first=clean.get(0);
  String suffix="等"+clean.size()+"个";
  int maxFirst=Math.max(1,MAX_LABEL_LENGTH-suffix.length());
  if(first.length()>maxFirst)first=first.substring(0,maxFirst);
  return first+suffix;
 }

 /** Sanitizes user-edited shortcut name, falling back to defaultLabel if blank. */
 static String resolveLabel(String edited,String[] fallbackLabels){
  String clean=cleanText(edited);
  return clean.isEmpty()?defaultLabel(fallbackLabels):clampLabel(clean);
 }

 /** Stable ASCII shortcut ID capturing app order, clone users and layout mode. */
 static String shortcutId(String[] normalized,int layoutMode){
  if(normalized==null||normalized.length<MIN_APPS)return null;
  int mode=normalizeLayoutMode(layoutMode);
  String tag=mode==PaneLayout.TASKBAR?"dock":mode==PaneLayout.TOP_BOTTOM?"tb":"lr";
  StringBuilder canonical=new StringBuilder(tag+":");
  for(int i=0;i<normalized.length;i++){
   if(i>0)canonical.append(',');
   String[] parts=splitComponentAndUser(normalized[i]);
   String pkg=packageOf(parts[0]);
   canonical.append(pkg==null?parts[0]:pkg).append('|').append(parts[1]);
  }
  long hash=0xcbf29ce484222325L;
  String text=canonical.toString();
  for(int i=0;i<text.length();i++){
   hash^=text.charAt(i);
   hash*=0x100000001b3L;
  }
  return String.format(Locale.ROOT,"wdg_%s_%d_%016x",
    tag,normalized.length,hash);
 }

 /**
  * Computes miniature workbench icon tile rectangles inside a [0, size] x [0, size] canvas.
  * Index 0 is the primary (large) app; indices 1..count-1 are side-rail apps in order.
  * Each entry is {left, top, width, height, cornerRadius}.
  */
 static float[][] iconTiles(int count,int layoutMode,boolean sideRight,float size){
  int clamped=Math.max(MIN_APPS,Math.min(MAX_APPS,count));
  int mode=normalizeLayoutMode(layoutMode);
  float[][] tiles=new float[clamped][5];
  if(size<=0f)return tiles;
  int sideCount=clamped-1;
  float mainFrac;
  float sideFrac;
  float railGapFrac;
  float splitGapFrac;
  if(clamped==2){
   mainFrac=0.42f;sideFrac=0.32f;railGapFrac=0f;splitGapFrac=0.05f;
  }else if(clamped==3){
   mainFrac=0.44f;sideFrac=0.28f;railGapFrac=0.045f;splitGapFrac=0.05f;
  }else if(clamped==4){
   mainFrac=0.47f;sideFrac=0.225f;railGapFrac=0.032f;splitGapFrac=0.048f;
  }else{
   mainFrac=0.50f;sideFrac=0.175f;railGapFrac=0.024f;splitGapFrac=0.048f;
  }
  float mainSize=size*mainFrac;
  float sideSize=size*sideFrac;
  float railGap=size*railGapFrac;
  float splitGap=size*splitGapFrac;
  float railSpan=sideCount*sideSize+(sideCount-1)*railGap;
  float totalDepth=sideSize+splitGap+mainSize;
  float mainRadius=mainSize*0.24f;
  float sideRadius=sideSize*0.26f;

  if(mode==PaneLayout.LEFT_RIGHT){
   float startX=(size-totalDepth)*0.5f;
   float sideX=sideRight?(startX+mainSize+splitGap):startX;
   float mainX=sideRight?startX:(startX+sideSize+splitGap);
   float mainY=(size-mainSize)*0.5f;
   tiles[0]=new float[]{mainX,mainY,mainSize,mainSize,mainRadius};
   float sideStartY=(size-railSpan)*0.5f;
   for(int i=0;i<sideCount;i++){
    float y=sideStartY+i*(sideSize+railGap);
    tiles[i+1]=new float[]{sideX,y,sideSize,sideSize,sideRadius};
   }
  }else{
   float startY=(size-totalDepth)*0.5f;
   float sideY=mode==PaneLayout.TASKBAR?startY+mainSize+splitGap:startY;
   float mainY=mode==PaneLayout.TASKBAR?startY:startY+sideSize+splitGap;
   float mainX=(size-mainSize)*0.5f;
   tiles[0]=new float[]{mainX,mainY,mainSize,mainSize,mainRadius};
   float sideStartX=(size-railSpan)*0.5f;
   for(int i=0;i<sideCount;i++){
    float x=sideStartX+i*(sideSize+railGap);
    tiles[i+1]=new float[]{x,sideY,sideSize,sideSize,sideRadius};
   }
  }
  return tiles;
 }

 /** Validates optional screen sourceBounds [left, top, width, height] against display bounds. */
 static int[] sanitizeSourceBounds(int[] bounds,int screenW,int screenH){
  if(bounds==null||bounds.length!=4||screenW<=0||screenH<=0)return null;
  int l=bounds[0],t=bounds[1],w=bounds[2],h=bounds[3];
  if(w<=0||h<=0||w>screenW||h>screenH)return null;
  if(l+w<=0||t+h<=0||l>=screenW||t>=screenH)return null;
  return new int[]{l,t,w,h};
 }

 private static String cleanText(String raw){
  if(raw==null)return "";
  String trimmed=raw.replace('\n',' ').replace('\r',' ').trim();
  return trimmed.replaceAll("\\s+"," ");
 }

 private static String clampLabel(String text){
  return text.length()<=MAX_LABEL_LENGTH?text:text.substring(0,MAX_LABEL_LENGTH);
 }

 private static String shortPackageFallback(String pkg){
  int dot=pkg.lastIndexOf('.');
  return dot>=0&&dot<pkg.length()-1?pkg.substring(dot+1):pkg;
 }
}
