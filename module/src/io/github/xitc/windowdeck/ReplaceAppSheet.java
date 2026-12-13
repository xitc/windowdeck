package io.github.xitc.windowdeck;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.icu.text.Transliterator;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/** Split-screen-style in-place app picker sheet. Zero ROM obfuscation or Launcher dependency. */
final class ReplaceAppSheet {
 private static final String TAG="WindowDeck";
 private static final int COLUMNS=4,MAX_RECENT=8;
 private static final long OPEN_MS=240,CLOSE_MS=140;
 private static final Handler MAIN=new Handler(Looper.getMainLooper());
 private static final ExecutorService IO=Executors.newSingleThreadExecutor(r->new Thread(r,"WindowDeck-replace-sheet"));
 private static final LruCache<String,Drawable> ICONS=new LruCache<>(96);
 private static volatile List<Entry> cachedCatalog=Collections.emptyList();
 private static Transliterator pinyin;
 private static boolean pinyinInitialized;

 private static final class Entry {
  final ComponentName component;
  final String pkg,label,haystack,key;
  final int user;
  Entry(ComponentName component,String label,int user,String pinyinFull,String pinyinInitials){
   this.component=component;this.pkg=component.getPackageName();this.label=label;this.user=user;
   this.key=pkg+"/"+user;
   StringBuilder sb=new StringBuilder(label.toLowerCase(Locale.ROOT)).append(' ')
     .append(pkg.toLowerCase(Locale.ROOT));
   if(pinyinFull!=null&&!pinyinFull.isEmpty())sb.append(' ').append(pinyinFull);
   if(pinyinInitials!=null&&!pinyinInitials.isEmpty())sb.append(' ').append(pinyinInitials);
   this.haystack=sb.toString();
  }
 }

 static void show(WorkbenchActivity activity,CanvasContract contract,Set<String> excluded,NativeAppPicker.Selection callback){
  if(activity==null||activity.isFinishing()||activity.isDestroyed())return;
  final boolean night=MenuChrome.night(activity);
  final int surfaceColor=night?0xff1e2026:0xfff7f8fa;
  final int strokeColor=night?0x26ffffff:0x14000000;
  final int searchBg=night?0xff2b2e36:0xffebedf2;
  final int titleColor=night?0xfff2f4f8:0xff14161a;
  final int secondaryColor=night?0xff9aa1b0:0xff666d7a;
  final int hintColor=night?0xff767d8c:0xff8b929e;
  final int iconBg=night?0xff2b2e36:0xffe9ecf2;
  final int dmW=activity.getResources().getDisplayMetrics().widthPixels;
  final int dmH=activity.getResources().getDisplayMetrics().heightPixels;
  final int sheetW=Math.min(dmW-Ui.dp(activity,24),Ui.dp(activity,420));
  final int sheetH=(int)(dmH*.74f);
  final int initPadX=Math.max(Ui.dp(activity,12),(dmW-sheetW)/2);
  final int initPadV=Math.max(Ui.dp(activity,48),(dmH-sheetH)/2);

  final FrameLayout backdrop=new FrameLayout(activity);
  backdrop.setBackgroundColor(0x52000000);
  backdrop.setAlpha(0f);
  backdrop.setPadding(initPadX,initPadV,initPadX,initPadV);
  backdrop.setOnApplyWindowInsetsListener((v,insets)->{
   android.graphics.Insets sys=insets.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout());
   android.graphics.Insets ime=insets.getInsets(android.view.WindowInsets.Type.ime());
   boolean imeOpen=insets.isVisible(android.view.WindowInsets.Type.ime());
   int padX=Math.max(Math.max(sys.left,sys.right)+Ui.dp(activity,12),(dmW-sheetW)/2);
   int topInset=Math.max(sys.top,ime.top),bottomInset=Math.max(sys.bottom,ime.bottom);
   int padTop=imeOpen?topInset+Ui.dp(activity,12):Math.max(topInset+Ui.dp(activity,20),(dmH-sheetH)/2);
   int padBottom=imeOpen?bottomInset+Ui.dp(activity,12):Math.max(bottomInset+Ui.dp(activity,20),(dmH-sheetH)/2);
   v.setPadding(padX,padTop,padX,padBottom);
   return insets;
  });

  final LinearLayout card=new LinearLayout(activity);
  card.setOrientation(LinearLayout.VERTICAL);
  card.setClickable(true);
  GradientDrawable cardBg=new GradientDrawable();
  cardBg.setColor(surfaceColor);
  cardBg.setCornerRadius(Ui.dp(activity,26));
  cardBg.setStroke(Math.max(1,Ui.dp(activity,1)),strokeColor);
  card.setBackground(cardBg);
  card.setElevation(Ui.dp(activity,16));
  int padH=Ui.dp(activity,16),padV=Ui.dp(activity,14);
  card.setPadding(padH,padV,padH,Ui.dp(activity,12));

  // Header row: title + close pill
  LinearLayout header=new LinearLayout(activity);
  header.setOrientation(LinearLayout.HORIZONTAL);
  header.setGravity(Gravity.CENTER_VERTICAL);
  TextView title=Ui.text(activity,"替换应用",18,titleColor);
  title.setTypeface(Typeface.DEFAULT_BOLD);
  header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
  TextView closeBtn=Ui.text(activity,"取消",14,secondaryColor);
  closeBtn.setPadding(Ui.dp(activity,10),Ui.dp(activity,6),Ui.dp(activity,4),Ui.dp(activity,6));
  closeBtn.setClickable(true);
  header.addView(closeBtn,new LinearLayout.LayoutParams(-2,-2));
  LinearLayout.LayoutParams headerLp=new LinearLayout.LayoutParams(-1,-2);
  headerLp.bottomMargin=Ui.dp(activity,10);
  card.addView(header,headerLp);

  // Pill search bar (keyboard stays closed until explicitly tapped)
  LinearLayout searchRow=new LinearLayout(activity);
  searchRow.setOrientation(LinearLayout.HORIZONTAL);
  searchRow.setGravity(Gravity.CENTER_VERTICAL);
  searchRow.setBackground(Ui.bg(searchBg,Ui.dp(activity,18)));
  searchRow.setPadding(Ui.dp(activity,14),Ui.dp(activity,8),Ui.dp(activity,10),Ui.dp(activity,8));
  EditText search=new EditText(activity);
  search.setBackground(null);
  search.setSingleLine(true);
  search.setTextSize(14);
  search.setTextColor(titleColor);
  search.setHint("搜索应用或拼音首字母");
  search.setHintTextColor(hintColor);
  search.setPadding(0,0,0,0);
  search.setFocusable(false);
  search.setFocusableInTouchMode(false);
  searchRow.addView(search,new LinearLayout.LayoutParams(0,-2,1));
  TextView clearSearch=Ui.text(activity,"清除",13,secondaryColor);
  clearSearch.setPadding(Ui.dp(activity,8),Ui.dp(activity,2),Ui.dp(activity,4),Ui.dp(activity,2));
  clearSearch.setVisibility(View.GONE);
  searchRow.addView(clearSearch,new LinearLayout.LayoutParams(-2,-2));
  LinearLayout.LayoutParams searchLp=new LinearLayout.LayoutParams(-1,-2);
  searchLp.bottomMargin=Ui.dp(activity,10);
  card.addView(searchRow,searchLp);

  // Recent section (hidden while searching or when no recent external tasks exist)
  final LinearLayout recentBox=new LinearLayout(activity);
  recentBox.setOrientation(LinearLayout.VERTICAL);
  recentBox.setVisibility(View.GONE);
  TextView recentHeader=Ui.text(activity,"最近使用",12,secondaryColor);
  recentHeader.setPadding(Ui.dp(activity,4),0,0,Ui.dp(activity,6));
  recentBox.addView(recentHeader,new LinearLayout.LayoutParams(-1,-2));
  final GridView recentGrid=gridView(activity);
  recentBox.addView(recentGrid,new LinearLayout.LayoutParams(-1,-2));
  LinearLayout.LayoutParams recentLp=new LinearLayout.LayoutParams(-1,-2);
  recentLp.bottomMargin=Ui.dp(activity,10);
  card.addView(recentBox,recentLp);

  // All apps header + scrollable 4-column grid
  final TextView allHeader=Ui.text(activity,"全部应用",12,secondaryColor);
  allHeader.setPadding(Ui.dp(activity,4),0,0,Ui.dp(activity,6));
  card.addView(allHeader,new LinearLayout.LayoutParams(-1,-2));

  final FrameLayout gridPane=new FrameLayout(activity);
  final GridView allGrid=gridView(activity);
  final TextView empty=Ui.text(activity,"正在加载应用…",14,secondaryColor);
  empty.setGravity(Gravity.CENTER);
  gridPane.addView(allGrid,new FrameLayout.LayoutParams(-1,-1));
  gridPane.addView(empty,new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER));
  card.addView(gridPane,new LinearLayout.LayoutParams(-1,0,1));

  FrameLayout.LayoutParams cardLp=new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER);
  backdrop.addView(card,cardLp);

  final PopupWindow popup=new PopupWindow(backdrop,-1,-1,true);
  popup.setOutsideTouchable(true);
  popup.setBackgroundDrawable(new ColorDrawable(0));
  popup.setClippingEnabled(false);
  popup.setIsLaidOutInScreen(true);
  popup.setAnimationStyle(0);
  popup.setWindowLayoutType(WindowManager.LayoutParams.TYPE_APPLICATION_SUB_PANEL);
  popup.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);

  final boolean[] closed={false},selected={false},animatingClose={false};
  final Runnable finishTrack=activity.trackPickerPopup(popup,()->!selected[0]);
  final Runnable hideKeyboard=()->{
   InputMethodManager imm=activity.getSystemService(InputMethodManager.class);
   if(imm!=null)imm.hideSoftInputFromWindow(search.getWindowToken(),0);
  };
  final Runnable dismissAnimated=()->{
   if(closed[0]||animatingClose[0])return;
   animatingClose[0]=true;
   hideKeyboard.run();
   float startAlpha=backdrop.getAlpha(),startScale=card.getScaleX(),startY=card.getTranslationY();
   float endY=Ui.dp(activity,24);
   ValueAnimator out=ValueAnimator.ofFloat(0f,1f);
   out.setDuration(CLOSE_MS);
   out.addUpdateListener(a->{
    if(closed[0]){a.cancel();return;}
    float t=(Float)a.getAnimatedValue();
    backdrop.setAlpha(startAlpha*(1f-t));
    card.setScaleX(startScale+(.94f-startScale)*t);
    card.setScaleY(startScale+(.94f-startScale)*t);
    card.setTranslationY(startY+(endY-startY)*t);
   });
   out.addListener(new AnimatorListenerAdapter(){
    @Override public void onAnimationEnd(Animator animation){
     if(popup.isShowing())try{popup.dismiss();}catch(Throwable ignored){}
    }
   });
   out.start();
  };

  backdrop.setOnClickListener(v->dismissAnimated.run());
  closeBtn.setOnClickListener(v->dismissAnimated.run());
  search.setOnClickListener(v->{
   if(!search.isFocusable()){
    search.setFocusable(true);search.setFocusableInTouchMode(true);
    search.requestFocus();
    InputMethodManager imm=activity.getSystemService(InputMethodManager.class);
    if(imm!=null)imm.showSoftInput(search,InputMethodManager.SHOW_IMPLICIT);
   }
  });
  clearSearch.setOnClickListener(v->{search.setText("");hideKeyboard.run();});

  final ArrayList<Entry> recentItems=new ArrayList<>();
  final ArrayList<Entry> allItems=new ArrayList<>();
  final Set<String> excludedSet=new HashSet<>(excluded);
  final AtomicReference<List<Entry>> catalogRef=new AtomicReference<>(cachedCatalog);
  final AtomicReference<List<String>> recentKeysRef=new AtomicReference<>(Collections.emptyList());

  final CellAdapter recentAdapter=new CellAdapter(activity,recentItems,titleColor,iconBg,night,()->closed[0]);
  final CellAdapter allAdapter=new CellAdapter(activity,allItems,titleColor,iconBg,night,()->closed[0]);
  recentGrid.setAdapter(recentAdapter);
  allGrid.setAdapter(allAdapter);

  final Runnable bind=()->{
   if(closed[0])return;
   String q=search.getText().toString().trim().toLowerCase(Locale.ROOT).replace(" ","");
   boolean searching=!q.isEmpty();
   clearSearch.setVisibility(searching?View.VISIBLE:View.GONE);
   List<Entry> catalog=catalogRef.get();
   allItems.clear();
   Map<String,Entry> byKey=new HashMap<>(catalog.size());
   for(Entry e:catalog){
    if(excludedSet.contains(e.pkg)||excludedSet.contains(e.key))continue;
    byKey.put(e.key,e);
    if(!searching||e.haystack.contains(q))allItems.add(e);
   }
   recentItems.clear();
   if(!searching){
    for(String rk:recentKeysRef.get()){
     Entry match=byKey.get(rk);
     if(match!=null){recentItems.add(match);if(recentItems.size()>=MAX_RECENT)break;}
    }
   }
   recentBox.setVisibility(recentItems.isEmpty()?View.GONE:View.VISIBLE);
   if(!recentItems.isEmpty()){
    int rows=(recentItems.size()+COLUMNS-1)/COLUMNS;
    int cellH=Ui.dp(activity,82);
    recentGrid.getLayoutParams().height=rows*cellH+Math.max(0,rows-1)*Ui.dp(activity,6);
    recentGrid.requestLayout();
   }
   allHeader.setText(searching?"搜索结果 ("+allItems.size()+")":"全部应用");
   recentAdapter.notifyDataSetChanged();
   allAdapter.notifyDataSetChanged();
   boolean emptyState=allItems.isEmpty();
   empty.setText(catalog.isEmpty()?"正在加载应用…":"没有匹配的应用");
   empty.setVisibility(emptyState?View.VISIBLE:View.GONE);
   allGrid.setVisibility(emptyState?View.INVISIBLE:View.VISIBLE);
  };

  final java.util.function.Consumer<Entry> pick=entry->{
   if(closed[0]||selected[0]||entry==null)return;
   selected[0]=true;
   hideKeyboard.run();
   Intent launch=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(entry.component);
   Log.i(TAG,"replace_sheet_selected package="+entry.pkg+" user="+entry.user);
   if(popup.isShowing())try{popup.dismiss();}catch(Throwable ignored){}
   callback.select(launch,entry.user);
  };
  recentGrid.setOnItemClickListener((p,v,pos,id)->{if(pos>=0&&pos<recentItems.size())pick.accept(recentItems.get(pos));});
  allGrid.setOnItemClickListener((p,v,pos,id)->{if(pos>=0&&pos<allItems.size())pick.accept(allItems.get(pos));});

  search.addTextChangedListener(new TextWatcher(){
   public void beforeTextChanged(CharSequence s,int a,int b,int c){}
   public void onTextChanged(CharSequence s,int a,int b,int c){bind.run();}
   public void afterTextChanged(Editable s){}
  });

  popup.setOnDismissListener(()->{
   closed[0]=true;
   finishTrack.run();
  });

  // Render cached catalog immediately on Frame 0, then animate sheet in smoothly.
  bind.run();
  card.setScaleX(.93f);card.setScaleY(.93f);card.setTranslationY(Ui.dp(activity,28));
  try{
   popup.showAtLocation(activity.getWindow().getDecorView(),Gravity.TOP|Gravity.LEFT,0,0);
   Log.i(TAG,"replace_sheet_open cached="+catalogRef.get().size()+" night="+night);
  }catch(Throwable e){
   Log.w(TAG,"replace_sheet_show_failed",e);
   closed[0]=true;finishTrack.run();return;
  }

  float startTrans=card.getTranslationY();
  ValueAnimator in=ValueAnimator.ofFloat(0f,1f);
  in.setDuration(OPEN_MS);
  in.addUpdateListener(a->{
   if(closed[0]||animatingClose[0]){a.cancel();return;}
   float f=MotionSpec.geometry((Float)a.getAnimatedValue());
   backdrop.setAlpha(Math.min(1f,((Float)a.getAnimatedValue())*1.4f));
   card.setScaleX(.93f+.07f*f);
   card.setScaleY(.93f+.07f*f);
   card.setTranslationY(startTrans*(1f-f));
  });
  in.start();

  // Refresh recent tasks + full app/clone catalog off the UI thread.
  final Context appCtx=activity.getApplicationContext();
  IO.execute(()->{
   List<String> recentKeys=loadRecentKeys(contract);
   List<Entry> fresh=loadCatalog(appCtx);
   cachedCatalog=fresh;
   MAIN.post(()->{
    if(closed[0])return;
    recentKeysRef.set(recentKeys);
    catalogRef.set(fresh);
    bind.run();
   });
  });
 }

 private static GridView gridView(Context context){
  GridView grid=new GridView(context);
  grid.setNumColumns(COLUMNS);
  grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
  grid.setHorizontalSpacing(Ui.dp(context,4));
  grid.setVerticalSpacing(Ui.dp(context,6));
  grid.setSelector(android.R.color.transparent);
  grid.setCacheColorHint(0);
  grid.setVerticalScrollBarEnabled(false);
  grid.setOverScrollMode(View.OVER_SCROLL_NEVER);
  return grid;
 }

 private static List<String> loadRecentKeys(CanvasContract contract){
  List<String> out=new ArrayList<>();
  if(contract==null)return out;
  try{
   Set<String> seen=new HashSet<>();
   for(Object value:contract.tasks()){
    ActivityManager.RunningTaskInfo task=(ActivityManager.RunningTaskInfo)value;
    if(task==null||task.baseActivity==null)continue;
    int mode=((Number)task.getClass().getMethod("getWindowingMode").invoke(task)).intValue();
    if(mode!=1)continue;
    String pkg=task.baseActivity.getPackageName();
    if("com.android.launcher".equals(pkg)||"com.oplus.pscanvas".equals(pkg)||ModulePackages.isModule(pkg))continue;
    int user=task.getClass().getField("userId").getInt(task);
    String key=pkg+"/"+user;
    if(seen.add(key))out.add(key);
    if(out.size()>=MAX_RECENT*2)break;
   }
  }catch(Throwable e){Log.w(TAG,"replace_sheet_recent_failed",e);}
  return out;
 }

 private static List<Entry> loadCatalog(Context context){
  ArrayList<Entry> list=new ArrayList<>();
  Set<String> seen=new HashSet<>();
  PackageManager pm=context.getPackageManager();
  int self=android.os.Process.myUid()/100000;
  List<ResolveInfo> infos=pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0);
  for(ResolveInfo r:infos){
   if(r.activityInfo==null)continue;
   String pkg=r.activityInfo.packageName;
   if("com.oplus.pscanvas".equals(pkg)||"com.android.launcher".equals(pkg)||ModulePackages.isModule(pkg))continue;
   String key=pkg+"/"+self;
   if(!seen.add(key))continue;
   CharSequence raw=r.loadLabel(pm);
   String label=raw==null||raw.length()==0?pkg:raw.toString();
   String[] py=pinyinKeys(label);
   list.add(new Entry(new ComponentName(pkg,r.activityInfo.name),label,self,py[0],py[1]));
  }
  try{
   LauncherApps apps=context.getSystemService(LauncherApps.class);
   if(apps!=null){
    for(UserHandle profile:apps.getProfiles()){
     int id;
     try{id=(Integer)UserHandle.class.getMethod("getIdentifier").invoke(profile);}
     catch(Throwable ignored){continue;}
     if(id==self)continue;
     for(LauncherActivityInfo info:apps.getActivityList(null,profile)){
      ComponentName cn=info.getComponentName();
      if(cn==null)continue;
      String pkg=cn.getPackageName();
      if("com.oplus.pscanvas".equals(pkg)||"com.android.launcher".equals(pkg)||ModulePackages.isModule(pkg))continue;
      String key=pkg+"/"+id;
      if(!seen.add(key))continue;
      CharSequence raw=info.getLabel();
      String base=raw==null||raw.length()==0?pkg:raw.toString();
      String label=base+"·分身";
      String[] py=pinyinKeys(base);
      list.add(new Entry(cn,label,id,py[0],py[1]));
     }
    }
   }
  }catch(Throwable e){Log.w(TAG,"replace_sheet_profiles_failed",e);}
  Collator collator=Collator.getInstance(Locale.CHINA);
  list.sort((a,b)->collator.compare(a.label,b.label));
  return list;
 }

 private static String[] pinyinKeys(String text){
  if(!pinyinInitialized){
   pinyinInitialized=true;
   try{pinyin=Transliterator.getInstance("Han-Latin; NFD; [:Nonspacing Mark:] Remove; NFC");}
   catch(Throwable ignored){pinyin=null;}
  }
  if(pinyin==null||text==null||text.isEmpty())return new String[]{"",""};
  try{
   String latin=pinyin.transliterate(text).toLowerCase(Locale.ROOT);
   StringBuilder full=new StringBuilder(latin.length());
   StringBuilder initials=new StringBuilder();
   boolean wordStart=true;
   for(int i=0;i<latin.length();i++){
    char c=latin.charAt(i);
    if((c>='a'&&c<='z')||(c>='0'&&c<='9')){
     full.append(c);
     if(wordStart){initials.append(c);wordStart=false;}
    }else wordStart=true;
   }
   return new String[]{full.toString(),initials.toString()};
  }catch(Throwable ignored){return new String[]{"",""};}
 }

 private static final class CellAdapter extends BaseAdapter {
  private final Context context;
  private final List<Entry> items;
  private final int textColor,iconBg;
  private final boolean night;
  private final java.util.function.BooleanSupplier closed;
  private final int iconSize,cellPadV;
  CellAdapter(Context context,List<Entry> items,int textColor,int iconBg,boolean night,java.util.function.BooleanSupplier closed){
   this.context=context;this.items=items;this.textColor=textColor;this.iconBg=iconBg;this.night=night;this.closed=closed;
   this.iconSize=Ui.dp(context,50);this.cellPadV=Ui.dp(context,6);
  }
  public int getCount(){return items.size();}
  public Entry getItem(int position){return items.get(position);}
  public long getItemId(int position){return position;}
  public View getView(int position,View convert,ViewGroup parent){
   LinearLayout cell;ImageView icon;TextView label;
   if(convert instanceof LinearLayout){
    cell=(LinearLayout)convert;
    icon=(ImageView)cell.getChildAt(0);
    label=(TextView)cell.getChildAt(1);
   }else{
    cell=new LinearLayout(context);
    cell.setOrientation(LinearLayout.VERTICAL);
    cell.setGravity(Gravity.CENTER_HORIZONTAL);
    cell.setPadding(Ui.dp(context,2),cellPadV,Ui.dp(context,2),cellPadV);
    cell.setBackground(new RippleDrawable(ColorStateList.valueOf(night?0x26ffffff:0x18000000),null,Ui.bg(0xffffffff,Ui.dp(context,14))));
    icon=new ImageView(context);
    icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
    Ui.round(icon,Ui.dp(context,12));
    LinearLayout.LayoutParams iconLp=new LinearLayout.LayoutParams(iconSize,iconSize);
    iconLp.bottomMargin=Ui.dp(context,5);
    cell.addView(icon,iconLp);
    label=Ui.text(context,"",12,textColor);
    label.setSingleLine(true);
    label.setEllipsize(TextUtils.TruncateAt.END);
    label.setGravity(Gravity.CENTER);
    cell.addView(label,new LinearLayout.LayoutParams(-1,-2));
   }
   Entry entry=items.get(position);
   label.setText(entry.label);
   icon.setTag(entry.key);
   Drawable cached=ICONS.get(entry.key);
   if(cached!=null){
    icon.setBackground(null);
    icon.setImageDrawable(cached);
   }else{
    icon.setBackground(Ui.bg(iconBg,Ui.dp(context,12)));
    icon.setImageDrawable(null);
    final String key=entry.key;
    IO.execute(()->{
     Drawable loaded=loadIcon(context,entry);
     if(loaded!=null)ICONS.put(key,loaded);
     MAIN.post(()->{
      if(closed.getAsBoolean()||!key.equals(icon.getTag()))return;
      if(loaded!=null){icon.setBackground(null);icon.setImageDrawable(loaded);}
     });
    });
   }
   return cell;
  }
  private static Drawable loadIcon(Context context,Entry entry){
   try{
    int self=android.os.Process.myUid()/100000;
    if(entry.user!=self){
     LauncherApps apps=context.getSystemService(LauncherApps.class);
     if(apps!=null){
      List<LauncherActivityInfo> list=apps.getActivityList(entry.pkg,UserHandle.getUserHandleForUid(entry.user*100000));
      for(LauncherActivityInfo info:list){
       if(entry.component.equals(info.getComponentName()))return info.getBadgedIcon(0);
      }
      if(!list.isEmpty())return list.get(0).getBadgedIcon(0);
     }
    }
    return context.getPackageManager().getActivityIcon(entry.component);
   }catch(Throwable ignored){
    try{return context.getPackageManager().getApplicationIcon(entry.pkg);}
    catch(Throwable ignored2){return context.getDrawable(android.R.drawable.sym_def_app_icon);}
   }
  }
 }
 private ReplaceAppSheet(){}
}
