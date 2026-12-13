package io.github.xitc.windowdeck;

import android.app.Activity;
import android.content.*;
import android.graphics.Bitmap;
import android.os.*;
import android.text.*;
import android.util.*;
import android.view.*;
import android.view.animation.Animation;
import android.view.animation.AnimationUtils;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import de.robv.android.xposed.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Reuses C17 com.oplus.pscanvas native app-list UI, COUI theme, material blur,
 * AppListContainer directory preload, and parallel batch icon loading, while
 * keeping selection and lifetime owned by WindowDeck.
 */
final class NativeAppPicker {
 interface Selection {void select(Intent launch,int user);}
 private static final String TAG="WindowDeck";
 private static final String CONTROL="com.oplus.pscanvas.canvasmode.canvas.v";
 private static final String UTIL="com.oplus.pscanvas.canvasmode.canvas.util.FlexibleWindowUtil";
 private static final Map<Object,Session> OWNED=Collections.synchronizedMap(new WeakHashMap<>());
 private static final Handler MAIN=new Handler(Looper.getMainLooper());
 private static final ExecutorService COORDINATOR=Executors.newSingleThreadExecutor(r->new Thread(r,"WindowDeck-picker-load"));
 private static final ExecutorService ICON_POOL=Executors.newFixedThreadPool(4,r->new Thread(r,"WindowDeck-picker-icon"));
 private static boolean hooked;
 private static volatile Object sharedDirectory;
 private static final Object DIR_LOCK=new Object();

 /** Preload pscanvas AppListContainer once per process, matching ContainerActivity.onCreate. */
 static void warmUp(Context context){
  if(context==null||sharedDirectory!=null)return;
  final Context appCtx=context.getApplicationContext();
  if(appCtx==null)return;
  COORDINATOR.execute(()->ensureDirectory(appCtx));
 }

 private static Object ensureDirectory(Context appCtx){
  Object dir=sharedDirectory;
  if(dir!=null)return dir;
  synchronized(DIR_LOCK){
   if(sharedDirectory!=null)return sharedDirectory;
   try{
    ClassLoader loader=appCtx.getClassLoader();
    Object created=Class.forName("i2.b",false,loader).getConstructor(Context.class).newInstance(appCtx);
    try{call(created,"p");}catch(Throwable e){Log.w(TAG,"native_picker_dir_receiver_failed",e);}
    sharedDirectory=created;
    Log.i(TAG,"native_picker_dir_preloaded");
    return created;
   }catch(Throwable e){
    Log.w(TAG,"native_picker_dir_init_failed",e);
    return null;
   }
  }
 }

 private static final class Session {
  volatile boolean closed;
  boolean selected,searchMode;
  WorkbenchActivity activity;
  Context themed;
  CanvasContract contract;
  Set<String> excluded;
  Object controller,searchBar;
  PopupWindow popup;
  Selection callback;
  Future<?> loadFuture;
  View body,all,results,loading,loadingIcon,searchContent,empty;
  Animation loadingAnim;
  EditText edit;
  Comparator<Object> comparator;
  final List<Object> catalog=new ArrayList<>(),shown=new ArrayList<>(),searched=new ArrayList<>();
  final Object iconLock=new Object();
  String lastQuery="";

  Session(WorkbenchActivity a,Context themed,CanvasContract contract,Set<String> excluded,Selection c){
   this.activity=a;this.themed=themed;this.contract=contract;this.excluded=excluded;this.callback=c;
  }

  void close(){
   synchronized(iconLock){
    if(closed)return;
    closed=true;
    recycleIconsLocked();
   }
   if(loadFuture!=null){loadFuture.cancel(false);loadFuture=null;}
   if(loadingAnim!=null){loadingAnim.cancel();loadingAnim=null;}
   if(loadingIcon!=null)loadingIcon.clearAnimation();
   if(controller!=null)try{set(controller,"L",false);}catch(Throwable ignored){}
   if(edit!=null)edit.removeTextChangedListener(watcher);
   callback=null;activity=null;themed=null;contract=null;excluded=null;controller=null;searchBar=null;popup=null;
   body=null;all=null;results=null;loading=null;loadingIcon=null;searchContent=null;empty=null;edit=null;comparator=null;
   catalog.clear();shown.clear();searched.clear();
  }

  private void recycleIconsLocked(){
   Set<Bitmap> recycled=Collections.newSetFromMap(new IdentityHashMap<>());
   for(Object item:catalog){
    if(item==null)continue;
    try{
     Bitmap bmp=(Bitmap)call(item,"b");
     if(bmp!=null&&!bmp.isRecycled()&&recycled.add(bmp))bmp.recycle();
     call(item,"h",(Object)null);
    }catch(Throwable ignored){}
   }
  }

  final TextWatcher watcher=new TextWatcher(){
   public void beforeTextChanged(CharSequence s,int a,int c,int f){}
   public void onTextChanged(CharSequence s,int a,int b,int c){filter(s.toString());}
   public void afterTextChanged(Editable e){}
  };

  void enterSearch(){
   if(closed)return;
   searchMode=true;
   try{call(searchBar,"O0",true);}catch(Throwable ignored){}
   all.setVisibility(View.GONE);
   searchContent.setVisibility(View.VISIBLE);
   if(empty!=null)empty.setVisibility(View.GONE);
   results.setVisibility(View.VISIBLE);
  }

  void exitSearch(){
   if(closed)return;
   searchMode=false;lastQuery="";
   try{call(searchBar,"O0",false);}catch(Throwable ignored){}
   hideIme();
   searched.clear();
   try{notifyAdapter(results);}catch(Throwable ignored){}
   if(empty!=null)empty.setVisibility(View.GONE);
   searchContent.setVisibility(View.GONE);
   results.setVisibility(View.GONE);
   all.setVisibility(View.VISIBLE);
  }

  void hideIme(){
   if(activity==null||edit==null)return;
   InputMethodManager imm=activity.getSystemService(InputMethodManager.class);
   if(imm!=null)imm.hideSoftInputFromWindow(edit.getWindowToken(),0);
  }

  void filter(String raw){
   if(closed)return;
   try{
    String q=raw==null?"":raw.toLowerCase(Locale.ROOT).replace(" ","").trim();
    if(q.isEmpty()){
     lastQuery="";
     if(!searched.isEmpty()){searched.clear();notifyAdapter(results);}
     if(searchMode){
      all.setVisibility(View.GONE);
      searchContent.setVisibility(View.VISIBLE);
      if(empty!=null)empty.setVisibility(View.GONE);
      results.setVisibility(View.VISIBLE);
     }else{
      if(empty!=null)empty.setVisibility(View.GONE);
      searchContent.setVisibility(View.GONE);
      all.setVisibility(View.VISIBLE);
     }
     return;
    }
    if(q.equals(lastQuery))return;
    lastQuery=q;
    searched.clear();
    for(Object entry:catalog){
     if(((Integer)call(entry,"e"))==4&&Boolean.TRUE.equals(call(controller,"Z0",q,(String)call(entry,"c"))))
      searched.add(entry);
    }
    if(comparator!=null&&searched.size()>1)searched.sort(comparator);
    all.setVisibility(View.GONE);
    searchContent.setVisibility(View.VISIBLE);
    if(searched.isEmpty()){
     ensureEmptyView();
     if(empty!=null)empty.setVisibility(View.VISIBLE);
     results.setVisibility(View.GONE);
    }else{
     if(empty!=null)empty.setVisibility(View.GONE);
     results.setVisibility(View.VISIBLE);
     notifyAdapter(results);
    }
   }catch(Throwable e){fallback(this,e);}
  }

  private void ensureEmptyView() throws Exception {
   if(empty==null){
    ViewStub stub=(ViewStub)body.findViewById(id(themed,"id","empty_view"));
    empty=stub.inflate();
    View anim=empty.findViewById(id(themed,"id","empty_animation"));
    boolean dark=(themed.getResources().getConfiguration().uiMode&32)!=0;
    int rawId=optionalId(themed,"raw",dark?"search_result_empty_dark":"search_result_empty_light");
    if(rawId==0)rawId=Class.forName("com.oplus.pscanvas.i",false,themed.getClassLoader()).getField(dark?"j1":"k1").getInt(null);
    try{call(anim,"setCacheComposition",false);}catch(Throwable ignored){}
    call(anim,"setAnimation",rawId);
    try{call(anim,"v");}catch(Throwable ignored){}
   }else{
    View anim=empty.findViewById(optionalId(themed,"id","empty_animation"));
    if(anim!=null)try{call(anim,"v");}catch(Throwable ignored){}
   }
  }

  void choose(List<?> list,int position){
   if(closed||selected||position<0||position>=list.size())return;
   try{
    Object entry=list.get(position);
    int type=(Integer)call(entry,"e");
    if(type!=3&&type!=4)return;
    String pkg=(String)call(entry,"d");
    int user=(Integer)call(entry,"f");
    if(user<0)throw new IllegalArgumentException("应用用户无效");
    Intent launch=(Intent)staticCall(activity.getClassLoader(),UTIL,"b0",activity,pkg,user);
    if(launch==null||launch.getComponent()==null||!pkg.equals(launch.getComponent().getPackageName()))
     throw new IllegalArgumentException("应用启动入口已变化");
    launch=new Intent(launch).addFlags(262144).putExtra("androidx.flexible.userId",user);
    selected=true;
    hideIme();
    Selection receiver=callback;
    PopupWindow window=popup;
    if(window!=null&&window.isShowing())try{window.dismiss();}catch(Throwable ignored){}
    receiver.select(launch,user);
    Log.i(TAG,"native_picker_selected package="+pkg+" user="+user);
   }catch(Throwable e){fallback(this,e);}
  }
 }

 private static synchronized void hooks(ClassLoader loader) throws Exception {
  if(hooked)return;
  Class<?> type=Class.forName(CONTROL,false,loader);
  XposedBridge.hookMethod(method(type,"R1",Context.class),new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    Context c=(Context)p.args[0];
    while(!(c instanceof Activity)&&c instanceof ContextWrapper)c=((ContextWrapper)c).getBaseContext();
    if(c instanceof WorkbenchActivity)p.setResult(null);
   }
  });
  XposedBridge.hookMethod(method(type,"j1",List.class,View.class,int.class),new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    Session session=OWNED.get(p.thisObject);
    if(session==null)return;
    // Retired owned objects remain intercepted until GC: never call native mutation.
    p.setResult(null);
    session.choose((List<?>)p.args[0],(Integer)p.args[2]);
   }
  });
  hooked=true;
 }

 static void show(WorkbenchActivity activity,CanvasContract contract,Set<String> excluded,Selection callback){
  if(activity==null||activity.isFinishing()||activity.isDestroyed())return;
  Context themed=themedContext(activity);
  Session s=new Session(activity,themed,contract,new HashSet<>(excluded),callback);
  try{
   ClassLoader loader=activity.getClassLoader();
   hooks(loader);
   Object control=Class.forName(CONTROL,false,loader).getConstructor(Context.class).newInstance(themed);
   s.controller=control;
   OWNED.put(control,s);
   set(control,"L",true);

   // Exact C17 C0306v.k0 sizing & margins.
   DisplayMetrics dm=themed.getResources().getDisplayMetrics();
   int screenW=dm.widthPixels,screenH=dm.heightPixels;
   int statusH=0,navH=0;
   WindowInsets rootInsets=activity.getWindow().getDecorView().getRootWindowInsets();
   if(rootInsets!=null){
    statusH=rootInsets.getInsets(WindowInsets.Type.statusBars()).top;
    navH=rootInsets.getInsets(WindowInsets.Type.navigationBars()).bottom;
   }
   boolean phone=true;
   try{phone=Boolean.TRUE.equals(staticCall(loader,"i2.s","x",themed));}catch(Throwable ignored){}
   int width,height;
   if(phone){
    if(screenW>screenH){
     width=Ui.dp(themed,396);
     height=screenH-Ui.dp(themed,32);
    }else{
     width=screenW-Ui.dp(themed,32);
     height=Math.min(screenH-navH-statusH-Ui.dp(themed,48),Ui.dp(themed,600));
    }
   }else{
    width=Math.min(screenW-Ui.dp(themed,64),Ui.dp(themed,560));
    height=Math.min(screenH-navH-statusH-Ui.dp(themed,128),Ui.dp(themed,800));
   }
   set(control,"J",width);

   s.body=LayoutInflater.from(themed).inflate(id(themed,"layout","app_list_layout"),null);
   Ui.round(s.body,Ui.dp(themed,24));
   s.body.setElevation(Ui.dp(themed,12));
   s.all=s.body.findViewById(id(themed,"id","all_app_view"));
   s.results=s.body.findViewById(id(themed,"id","search_result_view"));
   s.searchContent=s.body.findViewById(id(themed,"id","search_content"));
   s.loading=s.body.findViewById(id(themed,"id","all_app_loading"));
   int loadingIconId=optionalId(themed,"id","loading_view");
   s.loadingIcon=loadingIconId!=0?s.body.findViewById(loadingIconId):null;

   // Native C17 COUISearchBar material effect + state transitions.
   Object search=s.body.findViewById(id(themed,"id","searchView"));
   s.searchBar=search;
   try{call(search,"setIsDrawableMaterialEffect",true);}catch(Throwable ignored){}
   try{call(search,"setNoShadowInNormalState",true);}catch(Throwable ignored){}
   int searchBgId=optionalId(themed,"color","search_bar_background_color");
   if(searchBgId!=0)try{call(search,"setNoBlurSolidColor",themed.getColor(searchBgId));}catch(Throwable ignored){}
   call(search,"setSearchAnimateType",0);
   call(search,"setInputMethodAnimationEnabled",false);
   s.edit=(EditText)call(search,"getSearchEditText");
   s.edit.addTextChangedListener(s.watcher);
   s.edit.setFocusableInTouchMode(false);
   ((View)search).setClickable(false);
   ((View)search).setFocusable(false);
   try{
    Class<?> listenerCls=Class.forName("com.coui.appcompat.searchview.COUISearchBar$d",false,loader);
    Object stateListener=Proxy.newProxyInstance(loader,new Class[]{listenerCls},(proxy,m,args)->{
     if("a".equals(m.getName())&&args!=null&&args.length==2){
      int oldState=(Integer)args[0],newState=(Integer)args[1];
      if(oldState==0&&newState==1)s.enterSearch();
      else if(oldState==1&&newState==0)s.exitSearch();
     }
     return null;
    });
    call(search,"p",stateListener);
   }catch(Throwable e){Log.w(TAG,"native_picker_search_listener_unavailable",e);}
   ((View)search).setOnClickListener(v->{
    if(s.closed)return;
    try{
     call(search,"w",1);
     s.edit.requestFocus();
     InputMethodManager imm=activity.getSystemService(InputMethodManager.class);
     if(imm!=null)imm.showSoftInput(s.edit,0);
    }catch(Throwable e){Log.w(TAG,"native_picker_search_open_failed",e);}
   });
   ((View)call(search,"getFunctionalButton")).setOnClickListener(v->{
    if(s.closed)return;
    try{
     s.edit.removeTextChangedListener(s.watcher);
     s.edit.setText("");
     s.edit.clearFocus();
     s.exitSearch();
     call(search,"w",0);
     s.edit.addTextChangedListener(s.watcher);
    }catch(Throwable e){Log.w(TAG,"native_picker_search_cancel_failed",e);}
   });

   // Native V0 builds c2.a adapter, click callback, padding, GridLayoutManager & section spans.
   call(control,"V0",s.all,s.shown,false);
   call(control,"V0",s.results,s.searched,true);
   set(control,"Z",call(s.all,"getLayoutManager"));

   // Exact C17 C0306v.R0 dim scrim + card placement.
   FrameLayout root=new FrameLayout(themed);
   int dimColorId=optionalId(themed,"color","coui_color_mask");
   root.setBackgroundColor(dimColorId!=0?themed.getColor(dimColorId):0x4d000000);
   FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(width,height,Gravity.TOP|Gravity.LEFT);
   lp.leftMargin=(screenW-width)/2;
   if(!phone){
    lp.topMargin=(((screenH-navH-statusH)-height)/2)+statusH;
   }else if(screenW<=screenH){
    lp.topMargin=statusH+Ui.dp(themed,24);
   }else{
    lp.topMargin=(screenH-height)/2;
   }
   root.addView(s.body,lp);
   root.setOnClickListener(v->{if(!s.closed&&s.popup!=null&&s.popup.isShowing())s.popup.dismiss();});
   s.body.setOnClickListener(v->{});

   PopupWindow popup=(PopupWindow)Class.forName("com.coui.appcompat.poplist.w",false,loader)
     .getConstructor(View.class,int.class,int.class).newInstance(root,-1,-1);
   s.popup=popup;
   popup.setFocusable(true);
   popup.setOutsideTouchable(true);
   popup.setBackgroundDrawable(null);
   popup.setSplitTouchEnabled(false);
   popup.setIsLaidOutInScreen(true);
   popup.setWindowLayoutType(2038);
   popup.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
   int animStyle=optionalId(themed,"style","listWindowShowHide");
   if(animStyle!=0)popup.setAnimationStyle(animStyle);
   call(popup,"h",true);

   Runnable finish=activity.trackPickerPopup(popup,()->!s.selected);
   popup.setOnDismissListener(()->{s.close();finish.run();});
   popup.showAtLocation(activity.getWindow().getDecorView(),Gravity.CENTER,0,0);

   // Native C17 hardware frosted-glass blur (i2.d.h) once attached.
   int appBarId=optionalId(themed,"id","appbar_layout");
   View appBar=appBarId!=0?s.body.findViewById(appBarId):null;
   try{
    if(Boolean.TRUE.equals(staticCall(loader,"i2.d","f",themed))){
     s.body.post(()->{
      if(s.closed||s.body==null||!s.body.isAttachedToWindow())return;
      try{
       staticCall(loader,"i2.d","h",s.body,themed);
       if(appBar!=null)appBar.setBackground(null);
      }catch(Throwable e){Log.w(TAG,"native_picker_blur_failed",e);}
     });
    }
   }catch(Throwable ignored){}

   s.searchContent.setVisibility(View.GONE);
   s.results.setVisibility(View.GONE);
   s.loading.setVisibility(View.VISIBLE);
   int loadingAnimId=optionalId(themed,"anim","loading_anim");
   if(s.loadingIcon!=null&&loadingAnimId!=0){
    s.loadingAnim=AnimationUtils.loadAnimation(themed,loadingAnimId);
    s.loadingIcon.startAnimation(s.loadingAnim);
   }

   final Context appCtx=activity.getApplicationContext();
   s.loadFuture=COORDINATOR.submit(()->load(s,control,appCtx,themed,new HashSet<>(excluded)));
   Log.i(TAG,"native_picker_open renderer="+CONTROL+" user="+(android.os.Process.myUid()/100000)+" preloaded="+(sharedDirectory!=null));
  }catch(Throwable e){fallback(s,e);}
 }

 @SuppressWarnings("unchecked")
 private static void load(Session s,Object control,Context appCtx,Context themed,Set<String> excluded){
  long startMs=SystemClock.uptimeMillis();
  try{
   ClassLoader loader=appCtx.getClassLoader();
   Object directory=ensureDirectory(appCtx);
   if(directory==null)throw new IllegalStateException("AppListContainer unavailable");
   Map<?,?> apps=(Map<?,?>)call(directory,"o");
   if(apps==null||apps.isEmpty()){
    try{call(directory,"i");}catch(Throwable ignored){call(directory,"m");}
    apps=(Map<?,?>)call(directory,"o");
   }
   if(s.closed)return;
   Map<?,?> hidden=null;
   try{hidden=(Map<?,?>)call(control,"E0");}catch(Throwable ignored){}
   Object filterConfig=null;
   try{filterConfig=staticCall(loader,"i2.q","d",themed);}catch(Throwable ignored){}

   int owner=android.os.Process.myUid()/100000;
   Class<?> entryType=Class.forName("c2.a$b",false,loader);
   Constructor<?> entryCtor=entryType.getConstructor(String.class,String.class,Bitmap.class,int.class,int.class);
   Comparator<Object> order=(Comparator<Object>)Class.forName("l2.a",false,loader).getConstructor().newInstance();
   s.comparator=order;

   List<Object> entries=new ArrayList<>(apps.size());
   Map<String,String> labels=new HashMap<>(apps.size());
   for(Map.Entry<?,?> app:apps.entrySet()){
    if(s.closed)return;
    Pair<?,?> identity=parseAppKey(loader,app.getKey());
    String pkg=(String)identity.first;
    int profile=(Integer)identity.second;
    if(profile<0||pkg==null||pkg.isEmpty()||excluded.contains(pkg+"/"+profile)||ModulePackages.isModule(pkg)||"com.oplus.pscanvas".equals(pkg))continue;
    if(hidden!=null&&hidden.containsKey(pkg))continue;
    String instance=pkg+"/"+profile;
    String rawLabel=String.valueOf(app.getValue());
    String label=profile==owner?rawLabel:rawLabel+" · 分身";
    labels.put(instance,label);
    entries.add(entryCtor.newInstance(label,pkg,null,4,profile));
   }
   try{entries.sort(order);}catch(Throwable e){Log.w(TAG,"native_picker_sort_failed",e);}

   List<Object> recent=new ArrayList<>();
   Set<String> seen=new HashSet<>();
   List<?> recentRaw=null;
   try{recentRaw=(List<?>)call(control,"u1");}catch(Throwable ignored){}
   if(recentRaw!=null){
    for(Object key:recentRaw){
     if(s.closed)return;
     Pair<?,?> identity=parseAppKey(loader,key);
     String pkg=(String)identity.first;
     int profile=(Integer)identity.second;
     if(pkg==null||pkg.isEmpty())continue;
     if(filterConfig!=null)try{if(Boolean.TRUE.equals(call(filterConfig,"l",pkg)))continue;}catch(Throwable ignored){}
     String instance=pkg+"/"+profile;
     if(labels.containsKey(instance)&&seen.add(instance)){
      recent.add(entryCtor.newInstance(labels.get(instance),pkg,null,3,profile));
     }
    }
   }

   Constructor<?> titleCtor=entryType.getConstructor(String.class,int.class);
   entries.add(0,titleCtor.newInstance(stringRes(themed,loader,"ps_all_app_list_all_app","U"),2));
   int spans=4;
   try{spans=(Integer)call(control,"I0");}catch(Throwable ignored){}
   if(!recent.isEmpty()){
    int rem=recent.size()%spans;
    if(rem!=0){
     Constructor<?> padCtor=entryType.getConstructor(int.class);
     for(int i=0;i<spans-rem;i++)recent.add(padCtor.newInstance(1));
    }
    entries.addAll(0,recent);
    entries.add(0,titleCtor.newInstance(stringRes(themed,loader,"ps_all_app_list_recent_used_app","V"),2));
   }

   if(s.closed)return;
   final long listMs=SystemClock.uptimeMillis()-startMs;
   final List<Object> snapshot=new ArrayList<>(entries);
   MAIN.post(()->{
    if(s.closed)return;
    s.catalog.clear();s.catalog.addAll(snapshot);
    s.shown.clear();s.shown.addAll(snapshot);
    if(s.loadingAnim!=null){s.loadingAnim.cancel();s.loadingAnim=null;}
    if(s.loadingIcon!=null)s.loadingIcon.clearAnimation();
    s.loading.setVisibility(View.GONE);
    ((View)s.searchBar).setClickable(true);
    ((View)s.searchBar).setFocusable(true);
    s.edit.setFocusableInTouchMode(true);
    try{notifyAdapter(s.all);}catch(Throwable e){fallback(s,e);return;}
    Log.i(TAG,"native_picker_loaded entries="+snapshot.size()+" recent="+recent.size()+" list_ms="+listMs);
   });

   // Progressive parallel batch icon loading (matching C0306v.o1: 2 rows per batch, dedicated worker pool).
   final int batchSize=Math.max(4,spans*2);
   loadIconsInBatches(s,appCtx,loader,snapshot,batchSize);
  }catch(Throwable e){MAIN.post(()->fallback(s,e));}
 }

 private static void loadIconsInBatches(Session s,Context appCtx,ClassLoader loader,List<Object> entries,int batchSize){
  int total=entries.size();
  for(int start=0;start<total&&!s.closed;start+=batchSize){
   int count=Math.min(batchSize,total-start);
   List<Future<?>> tasks=new ArrayList<>(count);
   boolean anyLoaded=false;
   for(int i=start;i<start+count&&!s.closed;i++){
    final Object item=entries.get(i);
    try{
     int type=(Integer)call(item,"e");
     if((type!=3&&type!=4)||call(item,"b")!=null)continue;
     final String pkg=(String)call(item,"d");
     final int user=(Integer)call(item,"f");
     if(TextUtils.isEmpty(pkg))continue;
     final String key=formatAppKey(loader,pkg,user);
     anyLoaded=true;
     Future<?> f=ICON_POOL.submit(()->{
      if(s.closed)return;
      try{
       Bitmap bmp=(Bitmap)staticCall(loader,UTIL,"O",appCtx,key);
       if(bmp==null)return;
       synchronized(s.iconLock){
        if(!s.closed)call(item,"h",bmp);
        else if(!bmp.isRecycled())bmp.recycle();
       }
      }catch(Throwable ignored){}
     });
     tasks.add(f);
    }catch(Throwable ignored){}
   }
   long deadline=SystemClock.uptimeMillis()+4000L;
   for(Future<?> f:tasks){
    if(s.closed){f.cancel(false);continue;}
    long left=deadline-SystemClock.uptimeMillis();
    if(left<=0){f.cancel(false);continue;}
    try{f.get(left,TimeUnit.MILLISECONDS);}
    catch(InterruptedException e){Thread.currentThread().interrupt();f.cancel(false);return;}
    catch(Throwable ignored){f.cancel(false);}
   }
   if(anyLoaded&&!s.closed){
    final int batchStart=start,batchCount=count;
    MAIN.post(()->{
     if(s.closed)return;
     try{
      Object adapter=call(s.all,"getAdapter");
      if(adapter!=null)call(adapter,"notifyItemRangeChanged",batchStart,batchCount);
      if(s.searchMode&&!s.searched.isEmpty())notifyAdapter(s.results);
     }catch(Throwable ignored){}
    });
   }
  }
 }

 private static Pair<?,?> parseAppKey(ClassLoader loader,Object raw) throws Exception {
  try{return (Pair<?,?>)staticCall(loader,UTIL,"T1",raw);}
  catch(NoSuchMethodException ignored){return (Pair<?,?>)staticCall(loader,UTIL,"P1",raw);}
 }

 private static String formatAppKey(ClassLoader loader,String pkg,int user){
  try{return (String)staticCall(loader,UTIL,"x0",pkg,user);}
  catch(Throwable ignored){return user==0?pkg:pkg+":"+user;}
 }

 private static Context themedContext(WorkbenchActivity activity){
  int theme=optionalId(activity,"style","Theme.Canvas.Activity");
  if(theme==0)theme=activity.getApplicationInfo().theme;
  return theme!=0?new ContextThemeWrapper(activity,theme):activity;
 }

 private static void fallback(Session s,Throwable e){
  if(s.closed)return;
  WorkbenchActivity activity=s.activity;
  CanvasContract contract=s.contract;
  Set<String> excluded=s.excluded;
  Selection callback=s.callback;
  PopupWindow popup=s.popup;
  Log.w(TAG,"native_picker_fallback",e);
  if(popup!=null&&popup.isShowing())try{popup.dismiss();}catch(Throwable ignored){}
  else s.close();
  if(activity!=null&&!activity.isFinishing()&&!activity.isDestroyed()&&callback!=null){
   ReplaceAppSheet.show(activity,contract,excluded==null?Collections.emptySet():excluded,callback);
  }
 }

 private static int id(Context c,String kind,String name){
  int res=c.getResources().getIdentifier(name,kind,"com.oplus.pscanvas");
  if(res==0)throw new IllegalStateException("Missing native "+kind+"/"+name);
  return res;
 }
 private static int optionalId(Context c,String kind,String name){
  return c.getResources().getIdentifier(name,kind,"com.oplus.pscanvas");
 }
 private static String stringRes(Context c,ClassLoader loader,String name,String fallbackField) throws Exception {
  int res=optionalId(c,"string",name);
  if(res!=0)return c.getString(res);
  return c.getString(Class.forName("com.oplus.pscanvas.j",false,loader).getField(fallbackField).getInt(null));
 }
 private static Method method(Class<?> type,String name,Class<?>... args) throws Exception {
  Method m=type.getDeclaredMethod(name,args);m.setAccessible(true);return m;
 }
 private static void set(Object object,String name,Object value){
  try{Field f=object.getClass().getDeclaredField(name);f.setAccessible(true);f.set(object,value);}
  catch(Exception e){throw new IllegalStateException(name,e);}
 }
 private static Object staticCall(ClassLoader loader,String type,String name,Object... args) throws Exception {
  return invoke(Class.forName(type,false,loader),null,name,args);
 }
 private static Object call(Object receiver,String name,Object... args) throws Exception {
  return invoke(receiver.getClass(),receiver,name,args);
 }
 private static Object invoke(Class<?> type,Object receiver,String name,Object[] args) throws Exception {
  for(Class<?> c=type;c!=null;c=c.getSuperclass())for(Method m:c.getDeclaredMethods()){
   if(!m.getName().equals(name)||m.getParameterTypes().length!=args.length)continue;
   Class<?>[] types=m.getParameterTypes();boolean match=true;
   for(int i=0;i<args.length;i++)if(args[i]!=null&&!types[i].isInstance(args[i])&&!(types[i]==int.class&&args[i] instanceof Integer)&&!(types[i]==boolean.class&&args[i] instanceof Boolean)){match=false;break;}
   if(match){m.setAccessible(true);return m.invoke(receiver,args);}
  }
  throw new NoSuchMethodException(type.getName()+"."+name);
 }
 private static void notifyAdapter(View list) throws Exception {
  Object adapter=call(list,"getAdapter");
  if(adapter!=null)call(adapter,"notifyDataSetChanged");
 }
 private NativeAppPicker(){}
}
