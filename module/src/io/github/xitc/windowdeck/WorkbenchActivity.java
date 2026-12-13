package io.github.xitc.windowdeck;

import android.animation.*;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.window.OnBackAnimationCallback;
import android.window.BackEvent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.widget.*;
import android.window.OnBackInvokedDispatcher;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.Executor;

/** Coordinates workbench lifecycle. Domain state lives on the controllers; this class is their Host. */
public final class WorkbenchActivity extends Activity implements
 PrimaryFocusHelper.Host, CaptionRecoveryOverlay.Host, LayoutEvidenceRecorder.Host, TaskEventRouter.Host,
 TaskIdentityController.Host, EntrancePipeline.Host, ShortcutEntranceController.Host, HangPickController.Host, WorkbenchMenuController.Host, SideSortController.Host, CloseController.Host, CornerResizeController.Host, TaskSurfaceRenderer.Host, LayoutMotionController.Host, FullscreenController.Host, TaskReleaseController.Host, WorkbenchBackController.Host, WorkbenchStatePublisher.Host {
 private static final String TAG="WindowDeck";
 /** True while a workbench is on screen. CanvasImeBridge only pushes IME state for our container. */
 static volatile boolean foreground;
 private static final String ADD_TO_LIVE_WORKBENCH=(BuildIdentity.APPLICATION_ID+".ADD_TO_LIVE_WORKBENCH");
 private static final String REVEAL_ADDED_CARD=(BuildIdentity.APPLICATION_ID+".REVEAL_ADDED_CARD");
 final WorkbenchSession session=new WorkbenchSession();
 final CanvasBinding rom=new CanvasBinding();
 final LiveContentPump pump=new LiveContentPump();
 final Handler handler=new Handler(Looper.getMainLooper());
 final InteractionArbiter arbiter=new InteractionArbiter();
 final PrimaryFocusHelper focus=new PrimaryFocusHelper(this,session,rom,arbiter);
 final CaptionRecoveryOverlay overlay=new CaptionRecoveryOverlay(this,session,handler,rom,arbiter);
 final LayoutEvidenceRecorder evidence=new LayoutEvidenceRecorder(this,session,arbiter);
 final TaskEventRouter events=new TaskEventRouter(this,session,handler,rom,arbiter);
 final TaskIdentityController identity=new TaskIdentityController(this,session,handler,rom,pump,arbiter);
 final EntrancePipeline entrance=new EntrancePipeline(this,session,handler,rom,pump,arbiter);
 final ShortcutEntranceController shortcutEntrance=new ShortcutEntranceController(this,session,handler);
 final HangPickController hang=new HangPickController(this,session,handler,rom,pump,arbiter);
 final WorkbenchMenuController menu=new WorkbenchMenuController(this,session,handler,rom,arbiter);
 final SideSortController sideSort=new SideSortController(this,session,handler,arbiter);
 final CloseController close=new CloseController(this,session,handler,rom,arbiter);
 final CornerResizeController cornerResize=new CornerResizeController(this,session,handler,rom,arbiter);
 final TaskSurfaceRenderer surfaces=new TaskSurfaceRenderer(this,session,handler,rom,arbiter);
 final LayoutMotionController layout=new LayoutMotionController(this,session,handler,rom,pump,arbiter);
 final FullscreenController fullscreen=new FullscreenController(this,session,handler,rom,arbiter);
 final TaskReleaseController release=new TaskReleaseController(this,session,handler,rom,arbiter);
 final WorkbenchBackController back=new WorkbenchBackController(this,session,handler,arbiter);
 final WorkbenchStatePublisher publisher=new WorkbenchStatePublisher(this,session,handler);
 CanvasStage stage;
 TextView status;
 Button addCard;
 ControlDots more;
 boolean initialized,closing,layoutPosted,stopped,backgrounded,resumed;
 private boolean exitCompleted;
 private boolean tileLaunchTransitionPending;
 boolean addReceiverRegistered,launcherReceiverRegistered;
 android.database.ContentObserver perspectiveObserver;
 int perspectiveRequest;
 final Runnable refreshPerspective=this::refreshPerspective;
 private boolean perspectiveBusy(){
  return arbiter.anyActive(InteractionArbiter.PERSPECTIVE_BUSY);
 }
 private void refreshPerspective(){
  handler.removeCallbacks(refreshPerspective);
  if(closing||stopped||backgrounded||!initialized)return;
  // Let an owned pose settle before changing its target quad.
  if(perspectiveBusy()){handler.postDelayed(refreshPerspective,80);return;}
  Bundle settings=MainWindowSettings.readLayout(this);
  if(settings.containsKey(SideWindowSettings.RIGHT)){
   boolean right=settings.getBoolean(SideWindowSettings.RIGHT);
   if(right!=surfaces.sideRight){surfaces.sideRight=layout.sideRight=right;scheduleLayout();}
  }
  int request=++perspectiveRequest;
  SideWindowSettings.request(this,handler,enabled->{
   if(request!=perspectiveRequest||closing||stopped||backgrounded||!initialized)return;
   if(perspectiveBusy()){handler.postDelayed(refreshPerspective,80);return;}
   if(enabled==surfaces.atomicRotate)return;
   surfaces.atomicRotate=enabled;scheduleLayout();
   Log.i(TAG,"side_perspective_setting enabled="+enabled+" container="+getTaskId());
  });
 }
 LinearLayout contentRoot;
 android.graphics.Insets contentSystemInsets=android.graphics.Insets.NONE;
 boolean windowImeVisible;
 WorkbenchBackdrop backdrop;
 boolean keepSurfaceOnBackground=TransitionPolicy.KEEP_SURFACE_DEFAULT;
 boolean detachLeashBeforeTransition=TransitionPolicy.DETACH_LEASH_DEFAULT;
 {
  arbiter.register(InteractionArbiter.Kind.SIDE_SORT,sideSort::active,sideSort::abort);
  arbiter.register(InteractionArbiter.Kind.SIDE_SORT_MENU,sideSort::menuOpen,reason->sideSort.dismissMenu());
  arbiter.register(InteractionArbiter.Kind.CLOSE,close::active,close::abort);
  arbiter.register(InteractionArbiter.Kind.CORNER_RESIZE,cornerResize::active,reason->cornerResize.abort());
  arbiter.register(InteractionArbiter.Kind.LEGACY_DRAG,()->menu.dragging!=null,reason->menu.clearLegacyDrag());
  arbiter.register(InteractionArbiter.Kind.LAYOUT_ANIMATION,layout::switching,reason->layout.cancelAnimation());
  arbiter.register(InteractionArbiter.Kind.ADD_ANIMATION,()->layout.addAnimation!=null);
  arbiter.register(InteractionArbiter.Kind.LAYOUT_PREP,layout::preparingLayout,layout::cancelLayoutPreparation);
  arbiter.register(InteractionArbiter.Kind.SWITCH_PREP,layout.switchPreparation::pending,layout::cancelSwitchPreparation);
  arbiter.register(InteractionArbiter.Kind.SHORTCUT_ENTRANCE,shortcutEntrance::active,shortcutEntrance::cancel);
  entrance.registerArbiter();
  arbiter.register(InteractionArbiter.Kind.TASK_ROTATION,()->identity.taskRotationRun!=null,reason->{if(identity.taskRotationRun!=null)identity.finishTaskRotation(identity.taskRotationRun,reason);});
  arbiter.register(InteractionArbiter.Kind.REPLACEMENT,hang::replacing,hang::cancelReplacement);
  arbiter.register(InteractionArbiter.Kind.FULLSCREEN,()->fullscreen.fullscreenRun!=null);
  arbiter.register(InteractionArbiter.Kind.HANG,()->hang.hanging,reason->hang.dismissHang());
  arbiter.register(InteractionArbiter.Kind.RECOVERY,()->overlay.recovering);
  arbiter.register(InteractionArbiter.Kind.MODAL,()->menu.modalWindows>0);
  arbiter.register(InteractionArbiter.Kind.LAYOUT_SWITCH_VISUALS,()->session.layoutSwitchVisuals!=null);
 }
 final OnBackAnimationCallback hostBack=new OnBackAnimationCallback(){
  public void onBackStarted(BackEvent e){back.backStartedWithIme=back.embeddedImeVisible();Log.i(TAG,"back_gesture_started ime="+back.backStartedWithIme);}
  public void onBackProgressed(BackEvent e){}
  public void onBackCancelled(){back.backStartedWithIme=false;Log.i(TAG,"back_gesture_cancelled");}
  public void onBackInvoked(){back.handleHostBack();}
 };
 final BroadcastReceiver addReceiver=new BroadcastReceiver(){
  @Override public void onReceive(Context context,Intent intent){
   if(intent==null)return;
   if(ADD_TO_LIVE_WORKBENCH.equals(intent.getAction())){
    Log.i(TAG,"add_broadcast_received uid="+getSentFromUid()+" task="+intent.getIntExtra("windowdeck_add_task_id",-1)+" container="+intent.getIntExtra("windowdeck_container_task_id",-1));
    if(intent.getBooleanExtra(LauncherIngressReceiver.FROM_TILE,false)){
     if(!isOrderedBroadcast()||intent.getIntExtra("windowdeck_container_task_id",-1)!=getTaskId())return;
     int existing=entrance.restoreExistingTask(intent);
     if(existing==4||(existing==0&&entrance.addExistingTask(intent)))setResultCode(LauncherIngressReceiver.TILE_ACCEPTED);
     return;
    }
    handler.post(()->{if(!entrance.addExistingTask(intent))entrance.rejectDiagnostics(intent,"root_add_rejected");});
   }else if(REVEAL_ADDED_CARD.equals(intent.getAction()))handler.post(()->entrance.revealAddedCard(intent));
  }
 };
 final BroadcastReceiver launcherReceiver=new BroadcastReceiver(){
  @Override public void onReceive(Context context,Intent intent){
   // This separate receiver preserves the DUMP-protected root fallback. Never trust an
   // intent extra as caller identity; the launcher explicitly shares the system-supplied UID.
   setResultCode(2);
   String[] packages=getPackageManager().getPackagesForUid(getSentFromUid());
   boolean launcher=false;
   if(packages!=null)for(String pkg:packages)if("com.android.launcher".equals(pkg))launcher=true;
   if(intent!=null&&VideoWindowCompat.QUERY.equals(intent.getAction())){
    boolean video=false;if(packages!=null)for(String pkg:packages)if(VideoWindowPolicy.target(pkg))video=true;
    if(video&&getSentFromUid()/100000==android.os.Process.myUid()/100000&&!closing&&initialized){setResultExtras(publisher.liveState(session.slots.size()));setResultCode(1);}
    return;
   }
   if(!launcher||intent==null||getSentFromUid()/100000!=android.os.Process.myUid()/100000){Log.w(TAG,"direct_add_sender_denied uid="+getSentFromUid());return;}
   if(DockSwipe.ACTION.equals(intent.getAction())){
    if(intent.getLongExtra("token",0)==publisher.stateToken)onDockSwipe(intent);
    return;
   }
   if(LauncherExistingAppHook.SELECT.equals(intent.getAction())){setResultCode(hang.selectExistingFromLauncher(intent)?1:2);return;}
   if(LauncherExistingAppHook.LAUNCH.equals(intent.getAction())){setResultCode(hang.launchFromPicker(intent)?1:2);return;}
   if(LiveWorkbenchState.QUERY.equals(intent.getAction())){
    if(!closing&&initialized){setResultExtras(publisher.liveState(session.slots.size()));setResultCode(1);}
    return;
   }
   int existing=entrance.restoreExistingTask(intent);
   if(existing==4&&backdrop!=null&&intent.getBooleanExtra(WorkbenchBackdrop.ENTRANCE,false))backdrop.enter();
   if(existing!=0){if(existing==3)entrance.rejectDiagnostics(intent,"restore_rejected");setResultCode(existing);return;}
   if(entrance.addExistingTask(intent)){
    if(backdrop!=null&&intent.getBooleanExtra(WorkbenchBackdrop.ENTRANCE,false))backdrop.enter();
    entrance.revealAddedCard(intent);setResultCode(1);}
   // 3 tells the launcher the host answered and refused: it must raise the container
   // rather than fall through to the root path. 0 stays reserved for "no host at all".
   else{entrance.rejectDiagnostics(intent,"add_rejected");setResultCode(3);}
  }
 };

 @Override protected void onCreate(Bundle state){
  setTheme(android.R.style.Theme_Material_NoActionBar);super.onCreate(state);
  if(state==null)entrance.beginDiagnostics(getIntent());
  // Default ROTATION_ANIMATION_ROTATE fades this portrait window through white.
  // The landscape cover is already up; the display should cut underneath it.
  seamlessRotation();
  // Only this custom container owns a portrait canvas. Embedded activities retain their
  // orientation requests; do not change global auto-rotate or the native canvas activity.
  // Keep the host in its final orientation. The source task keeps its landscape buffer.
  if(!entrance.configureDeferPortrait(state,getIntent())){finish();return;}
  // A stale launcher request must not create an empty replacement container.
  if(state==null&&getIntent().hasExtra("windowdeck_add_task_id")){Log.w(TAG,"add_task_no_container");finish();return;}
  // ActivityManager checks DUMP before delivering this exported receiver.
  // Root am broadcast may report an unknown sender UID (-1) in onReceive.
  IntentFilter addFilter=new IntentFilter(ADD_TO_LIVE_WORKBENCH);addFilter.addAction(REVEAL_ADDED_CARD);
  registerReceiver(addReceiver,addFilter,android.Manifest.permission.DUMP,handler,Context.RECEIVER_EXPORTED);addReceiverRegistered=true;
  IntentFilter launcherFilter=new IntentFilter((BuildIdentity.APPLICATION_ID+".LAUNCHER_ADD_TO_WORKBENCH"));launcherFilter.addAction(LiveWorkbenchState.QUERY);launcherFilter.addAction(DockSwipe.ACTION);launcherFilter.addAction(LauncherExistingAppHook.SELECT);launcherFilter.addAction(LauncherExistingAppHook.LAUNCH);launcherFilter.addAction(VideoWindowCompat.QUERY);
  registerReceiver(launcherReceiver,launcherFilter,android.Manifest.permission.REORDER_TASKS,handler,Context.RECEIVER_EXPORTED);launcherReceiverRegistered=true;
  getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT,hostBack);
  getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
  LinearLayout root=contentRoot=new PickerBackdrop.Root(this);root.setOrientation(1);root.setBackgroundColor(0);setContentView(root);getWindow().setBackgroundDrawable(new ColorDrawable(Ui.CHROME));seamlessRotation();Ui.overlaySystemBars(this,false);
  root.setOnApplyWindowInsetsListener((v,insets)->{
   contentSystemInsets=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
   windowImeVisible=insets.isVisible(WindowInsets.Type.ime());
   if(windowImeVisible)hideTaskbar();
   if(initialized)syncDockEdge();
   android.graphics.Insets sys=session.layoutMode==PaneLayout.TASKBAR?android.graphics.Insets.NONE:contentSystemInsets;
   v.setPadding(sys.left,sys.top,sys.right,sys.bottom);
   return insets;
  });
  session.layoutMode=state==null
    ?ShortcutGroup.normalizeLayoutMode(getIntent().getIntExtra(ShortcutGroup.EXTRA_LAYOUT_MODE,PaneLayout.LEFT_RIGHT))
    :ShortcutGroup.normalizeLayoutMode(state.getInt("layoutMode",PaneLayout.LEFT_RIGHT));
  if(state!=null&&state.getInt("layoutMode")==PaneLayout.TASKBAR){
   session.previousLayout=ShortcutGroup.normalizeLayoutMode(state.getInt("previousLayout"));
   session.layoutMode=PaneLayout.TASKBAR;
  }
  surfaces.atomicRotate=SideWindowSettings.read(this,getIntent().getBooleanExtra(AtomicPresentation.EXTRA,AtomicPresentation.DEFAULT));
  surfaces.sideRight=layout.sideRight=MainWindowSettings.readLayout(this).getBoolean(SideWindowSettings.RIGHT,false);
  perspectiveObserver=new android.database.ContentObserver(handler){
   @Override public void onChange(boolean selfChange){handler.post(refreshPerspective);}
  };
  getContentResolver().registerContentObserver(SideWindowSettings.uri(),false,perspectiveObserver);
  session.mainWindowPercent=MainWindowSettings.read(this,session.mainWindowPercent);
  Log.i(TAG,"atomic_rotate="+surfaces.atomicRotate+" extra="+AtomicPresentation.EXTRA);
  keepSurfaceOnBackground=getIntent().getBooleanExtra(TransitionPolicy.EXTRA_KEEP_SURFACE,TransitionPolicy.KEEP_SURFACE_DEFAULT);
  detachLeashBeforeTransition=getIntent().getBooleanExtra(TransitionPolicy.EXTRA_DETACH_LEASH,TransitionPolicy.DETACH_LEASH_DEFAULT);
  Log.i(TAG,"transition_policy keep_surface="+keepSurfaceOnBackground+" detach_leash="+detachLeashBeforeTransition);
  stage=new CanvasStage(this);root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
  stage.getViewTreeObserver().addOnPreDrawListener(()->{cornerResize.layout();return true;});
  try{
   identity.rotationTransactions=new RotationTransactions.Host(this,handler,getTaskId(),publisher.stateToken,(task,generation)->{
    TaskIdentityController.RotationRun run=identity.taskRotationRun;
    if(run!=null&&run.task==task&&run.generation==generation)identity.finishTaskRotation(run,"submit_failed");
   });identity.rotationTransactions.connect();
  }catch(Exception e){Log.e(TAG,"rotation_submitter_host_unavailable",e);}
  entrance.installBootstrapPreDraw();
  addCard=Ui.addCard(this);addCard.setOnClickListener(v->{hang.hangReplace=false;hang.hangForAdd();});stage.addView(addCard);
  more=Ui.more(this);more.setOnClickListener(v->menu.primaryMenu());more.setOnLongClickListener(v->{menu.primarySizeSlider();return true;});overlay.registerControlBarLight();
  status=Ui.text(this,"正在准备窗口…",12,Ui.TEXT);status.setGravity(Gravity.CENTER);status.setBackground(Ui.bg(0x99000000,Ui.dp(this,8)));status.setPadding(Ui.dp(this,12),Ui.dp(this,6),Ui.dp(this,12),Ui.dp(this,6));status.setVisibility(View.GONE);
  FrameLayout.LayoutParams statusLp=new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);statusLp.bottomMargin=Ui.dp(this,16);stage.addView(status,statusLp);
  try{
   if(!"com.oplus.pscanvas".equals(getPackageName()))throw new IllegalStateException("需要从系统容器启动");
   rom.canvas=CanvasContract.require();rom.viewApi=rom.canvas.view;rom.managerApi=rom.canvas.manager;
   rom.manager=rom.canvas.getInstance.invoke(null);rom.resizeMethod=rom.canvas.viewMethod("resize");
   rom.interceptInput=rom.canvas.interceptInput;rom.rotateTaskLeash=rom.canvas.rotateTaskLeash;
   rom.cornerRadius=rom.canvas.cornerRadius;rom.taskLeash=rom.canvas.taskLeash;
   rom.reparentAlign=rom.canvas.reparentAlign;rom.superLocked=rom.canvas.superLocked;
   try{
    rom.viewTransaction=rom.canvas.viewTransaction;
    rom.leashMatrix=SurfaceControl.Transaction.class.getDeclaredMethod("setMatrix",SurfaceControl.class,float.class,float.class,float.class,float.class);rom.leashMatrix.setAccessible(true);
    rom.leashMatrix4=SurfaceControl.Transaction.class.getDeclaredMethod("setTransformationMatrix4x4",SurfaceControl.class,float[].class);rom.leashMatrix4.setAccessible(true);
    rom.leashRadius=SurfaceControl.Transaction.class.getDeclaredMethod("setCornerRadius",SurfaceControl.class,float.class);
    Log.i(TAG,"leash_perspective_api=matrix4x4");
   }catch(Throwable e){Log.w(TAG,"leash_perspective_unavailable",e);}
   backdrop=new WorkbenchBackdrop();backdrop.onReady=entrance::requestEntranceFrame;backdrop.attach(this,state==null&&getIntent().getBooleanExtra(WorkbenchBackdrop.ENTRANCE,false));
   String[] input=state!=null?state.getStringArray("components"):null;
   if(input==null)input=new String[]{getIntent().getStringExtra("windowdeck_app_a"),getIntent().getStringExtra("windowdeck_app_b"),getIntent().getStringExtra("windowdeck_app_c"),getIntent().getStringExtra("windowdeck_app_d"),getIntent().getStringExtra("windowdeck_app_e")};
   int launchSource=getIntent().getIntExtra("windowdeck_create_source_task",-1);
   session.creationSourceTask=state==null?launchSource:state.getInt("creationSourceTask",launchSource);
   int initialSource=state==null?session.creationSourceTask:-1;
   if(initialSource>=0){
    boolean rotationBridge=entrance.rotationBridge();
    int sourceRotation=getIntent().getIntExtra("windowdeck_source_rotation",getIntent().getIntExtra("windowdeck_defer_rotation",-1));
    boolean portraitBridge=getIntent().getLongExtra(HandoffProtocol.PORTRAIT_LIMIT,0)>0&&!rotationBridge;
    WorkbenchSlot fresh=identity.validateSourceTask(initialSource,getIntent().getIntExtra("windowdeck_create_source_user",-1),sourceRotation,portraitBridge);
    tileLaunchTransitionPending=getIntent().getBooleanExtra(LauncherIngressReceiver.FROM_TILE,false);
    session.slots.add(fresh);
    long handoffDeadline=entrance.beginInitialGestureSource(fresh,getIntent(),initialSource);
    if(tileLaunchTransitionPending)handler.postAtTime(()->{
     if(!tileLaunchTransitionPending||isFinishing()||isDestroyed())return;
     Log.w(TAG,"tile_container_transition_timeout source="+initialSource);
     Toast.makeText(this,"未能把当前应用加入工作台。",Toast.LENGTH_LONG).show();
     finishAndRemoveTask();
    },handoffDeadline);
    input=new String[0];
   }
   int[] savedSources=state==null?null:state.getIntArray("sourceTaskIds");
   int[] savedUsers=state==null?null:state.getIntArray("sourceUserIds");
   for(String component:input)if(component!=null&&!component.isEmpty()){
    if(session.slots.size()>=Caps.MAX_TASKS)break;
    // A slot string may carry a "|<user>" suffix: the 应用分身 clone of the same
    // package in another Android user. Identity and the embedded launch must be
    // resolved against that user, not the owner, or the twin opens the main install.
    String[] parts=WorkbenchLaunch.userPart(component);
    int slotUser=Integer.parseInt(parts[1]);
    WorkbenchSlot restored=identity.validate(ComponentName.unflattenFromString(parts[0]),null,slotUser>0?slotUser:-1);
    if(slotUser>0)restored.sourceUserId=slotUser;
    int index=session.slots.size();
    if(savedUsers!=null&&index<savedUsers.length&&savedUsers[index]>=0)restored.sourceUserId=savedUsers[index];
    if(savedSources!=null&&index<savedSources.length&&savedSources[index]>=0){
     restored.sourceTaskId=savedSources[index];
     if(restored.sourceUserId<0)restored.sourceUserId=android.os.Process.myUid()/100000;
    }
    session.slots.add(restored);
   }
   if(session.slots.isEmpty())throw new IllegalArgumentException("请至少选择一个应用");
   if(state==null&&session.slots.size()>=ShortcutGroup.MIN_APPS&&getIntent().getBooleanExtra(ShortcutGroup.EXTRA_SHORTCUT_ENTRANCE,false)){
    shortcutEntrance.arm(getIntent().getIntArrayExtra(ShortcutGroup.EXTRA_SOURCE_BOUNDS));
   }
   if(state!=null){String pinned=state.getString("pinned");for(WorkbenchSlot slot:session.slots)slot.pinned=WorkbenchLaunch.componentWithUser(slot.component,slot.sourceUserId).equals(pinned);}
   session.primary=state==null?0:Math.max(0,Math.min(session.slots.size()-1,state.getInt("primary",0)));
   session.seedActiveOrder(state==null?null:state.getLongArray("activeOrders"));
   publisher.publishState(session.slots.size());
   stage.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
    if(closing||r-l<100||b-t<100)return;
    if(initialized&&r-l==or-ol&&b-t==ob-ot)return;
    if(!initialized){initializeCanvasLayout();return;}
    scheduleLayout();
   });
   Log.i(TAG,"workbench_created version="+Version.NAME+" container="+getTaskId()+" count="+session.slots.size()+" cap="+Caps.MAX_TASKS);
   NativeAppPicker.warmUp(this);
   entrance.requestInitialCoverPose();
  }catch(Throwable e){entrance.finishDiagnostics("host_create_failed");fail(e);if(getIntent().hasExtra("windowdeck_create_source_task"))finish();}
 }
 @Override public void onEnterAnimationComplete(){
  super.onEnterAnimationComplete();
  if(!tileLaunchTransitionPending||isFinishing()||isDestroyed()||closing)return;
  tileLaunchTransitionPending=false;
  Log.i(TAG,"tile_container_transition_finished container="+getTaskId());
  initializeCanvasLayout();
 }
 private void initializeCanvasLayout(){
  // The opening Shell transition still owns the source as TO_BACK until it finishes.
  // Embedding that leash earlier lets the transition's closing transaction hide it.
  if(initialized||tileLaunchTransitionPending||stage.getWidth()<100||stage.getHeight()<100)return;
  initialized=true;
  updateNaturalBounds();
  if(!entrance.waitingForSourceRelease())
   for(WorkbenchSlot slot:new ArrayList<>(session.slots))surfaces.createWindow(slot);
  entrance.onInitializeCanvasLayout();
  handler.post(refreshPerspective);
  if(shortcutEntrance.startIfPending()){
   for(WorkbenchSlot s:session.slots)surfaces.resizeSurface(s);
   layout.refreshStatus();
   evidence.schedule("shortcut_entrance");
   return;
  }
  scheduleLayout();
 }
 @Override public void dump(String prefix,java.io.FileDescriptor fd,java.io.PrintWriter writer,String[] args){
  super.dump(prefix,fd,writer,args);
  writer.println(prefix+"WindowDeck IME: "+CanvasImeBridge.diagnostic());
  writer.println(prefix+"WindowDeck switch: generation="+layout.switchGeneration+" primary="+session.primary+" animation="+(layout.animation!=null)+" settling="+layout.settlingInput+" arrival="+entrance.screenArrival()+" recovering="+overlay.recovering+" stopped="+stopped+" backgrounded="+backgrounded+" closing="+closing);
  for(WorkbenchSlot s:session.slots){
   writer.println(prefix+"  slot="+s.id+" task="+s.taskId+" embedded="+s.embedded+" released="+s.released+" primary="+(session.slots.indexOf(s)==session.primary));
   if(s.card!=null)writer.println(prefix+"    card layout="+s.card.getLeft()+","+s.card.getTop()+","+s.card.getWidth()+","+s.card.getHeight()+" translation="+s.card.getTranslationX()+","+s.card.getTranslationY()+" scale="+s.card.getScaleX()+","+s.card.getScaleY()+" alpha="+s.card.getAlpha()+" layoutRequested="+s.card.isLayoutRequested());
   writer.println(prefix+"    motion="+(s.motionPose==null?"none":Arrays.toString(s.motionPose.box))+" fitted="+(s.fittedPose==null?"none":Arrays.toString(s.fittedPose.box))+" fittedTask="+s.fittedTask+" fittedLayer="+s.fittedLayer+" render="+s.renderBounds+" base="+s.baseRenderBounds);
   try{
    if(s.surface!=null)writer.println(prefix+"    surface size="+s.surface.getWidth()+"x"+s.surface.getHeight()+" attached="+s.surface.isAttachedToWindow()+" layoutRequested="+s.surface.isLayoutRequested()+" leash="+LiveTaskContent.layerId((SurfaceControl)rom.taskLeash.get(s.surface))+" plate="+LiveTaskContent.layerId(((SurfaceView)s.surface).getSurfaceControl()));
   }catch(Throwable e){writer.println(prefix+"    surface unavailable="+e.getClass().getSimpleName());}
  }
 }
 @Override protected void onPause(){
  // Home pauses the host before it stops. Block queued focus and Back work immediately.
  resumed=false;dockImeFrame.clear();hideTaskbar();syncDockEdge();back.cancelPendingBack();
  if(!session.slots.isEmpty())
   HandoffDiagnostics.timeline(HandoffDiagnostics.Event.HOST_PAUSE,"on_pause",session.slots.get(session.primary).taskId);
  cornerResize.paused=true;cornerResize.abort();cornerResize.detach();identity.immersiveForeground=false;handler.removeCallbacks(identity.immersivePoll);if(identity.systemRotationObserver!=null)identity.systemRotationObserver.close();menu.dismissPrimaryMenu();menu.cancelDrag();if(!closing&&!entrance.screenArrival()&&!entrance.deferPortrait()&&identity.taskRotationRun==null)layout.cancelAnimation();if(initialized&&!closing&&!entrance.screenArrival()&&!entrance.deferPortrait()&&identity.taskRotationRun==null)layout.layoutCards(false);super.onPause();}
 @Override protected void onResume(){super.onResume();resumed=true;cornerResize.paused=false;handler.post(refreshPerspective);menu.refreshMainWindowSize();if(identity.rotationTransactions!=null)identity.rotationTransactions.connect();CanvasImeBridge.start(this);identity.immersiveForeground=true;if(identity.systemRotationObserver==null)identity.systemRotationObserver=new SystemRotationObserver(this,handler,identity::queueTaskDirections);identity.systemRotationObserver.start();if(identity.orientationObserver==null){identity.orientationObserver=new TaskOrientationObserver(handler,identity::onTaskOrientationRequested);identity.orientationObserver.start();}foreground=true;stopped=false;backgrounded=false;handler.post(this::syncDockEdge);if(initialized&&!closing)publisher.publishState(session.slots.size());entrance.onResume();if(backdrop!=null)backdrop.onResume();handler.post(release::restorePendingTasks);handler.post(hang::consumePickerLaunch);handler.post(hang::consumeHangAdd);entrance.postResumeWork();handler.post(identity::queueTaskDirections);handler.post(identity.immersivePoll);handler.postDelayed(()->{if(!resumed||stopped||backgrounded||closing)return;for(WorkbenchSlot s:session.slots)surfaces.syncSurface(s);focus.focusPrimary("resume");entrance.maybeAnimateAddedCard();},350);}
 @Override protected void onStop(){releaseDockEdge();hideTaskbar();close.abort("host_stopped");shortcutEntrance.cancel("host_stopped");hang.clearInPlaceReplaceSource();entrance.cancelHandoffPresentation();fullscreen.cancelFullscreenHandoff("host_stopped");CanvasImeBridge.stop(this);foreground=false;stopped=true;hang.cancelReplacement("host_stopped");if(fullscreen.fullscreenRun!=null&&fullscreen.fullscreenRun.lifecycle.open())fullscreen.abortFullscreen(fullscreen.fullscreenRun,"host_stopped",true);if(identity.taskRotationRun!=null)identity.finishTaskRotation(identity.taskRotationRun,"host_stopped");entrance.onHostStopped();for(WorkbenchSlot s:session.slots){s.drawEvidence.invalidate();surfaces.clearProjection(s);}super.onStop();}
 @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);handler.post(refreshPerspective);menu.refreshMainWindowSize();backgrounded=false;stopped=false;if(intent.hasExtra("windowdeck_add_task_id"))handler.post(()->entrance.addExistingTask(intent));Log.i(TAG,"workbench_resume container="+getTaskId()+" primary="+session.primary+" layout="+session.layoutMode+" tasks="+layout.taskIds());handler.post(()->{for(WorkbenchSlot s:session.slots)surfaces.syncSurface(s);focus.focusPrimary("entry");});}
 public void scheduleLayout(){cornerResize.abort();if(layoutPosted)return;layoutPosted=true;stage.post(()->{layoutPosted=false;if(!closing){menu.cancelDrag();updateNaturalBounds();if(entrance.handleScheduledLayout()){}else if(shortcutEntrance.active()){for(WorkbenchSlot s:session.slots)surfaces.resizeSurface(s);return;}else{if(identity.taskRotationRun==null||!identity.taskRotationRun.changingLayout)layout.cancelAnimation();layout.layoutCards(false);}for(WorkbenchSlot s:session.slots)surfaces.resizeSurface(s);entrance.requestEntranceFrame();Log.i(TAG,"layout width="+stage.getWidth()+" height="+stage.getHeight()+" imeVisible="+imeVisible()+" count="+session.slots.size());evidence.schedule("layout");}});}
 @Override protected void onDestroy(){releaseDockEdge();hideTaskbar();close.abort("destroyed");shortcutEntrance.cancel("destroyed");cornerResize.paused=true;cornerResize.abort();cornerResize.detach();fullscreen.cancelFullscreenHandoff("destroyed");layout.cancelLayoutPreparation("destroyed");handler.removeCallbacks(refreshPerspective);if(perspectiveObserver!=null){getContentResolver().unregisterContentObserver(perspectiveObserver);perspectiveObserver=null;}if(fullscreen.fullscreenRun!=null&&fullscreen.fullscreenRun.lifecycle.open())fullscreen.abortFullscreen(fullscreen.fullscreenRun,"destroyed",false);if(identity.rotationTransactions!=null)identity.rotationTransactions.close();CanvasImeBridge.stop(this);handler.removeCallbacks(identity.immersivePoll);if(identity.systemRotationObserver!=null){identity.systemRotationObserver.close();identity.systemRotationObserver=null;}handler.removeCallbacks(identity.applyDirections);identity.directionPosted=false;if(identity.orientationObserver!=null){identity.orientationObserver.close();identity.orientationObserver=null;}hang.clearInPlaceReplaceSource();hang.clearHangSourceFrame();hang.dismissHang();menu.dismissPrimaryMenu();overlay.unregisterControlBarLight();overlay.detachCaption();entrance.onDestroy();pump.quit();if(addReceiverRegistered){unregisterReceiver(addReceiver);addReceiverRegistered=false;}if(launcherReceiverRegistered){unregisterReceiver(launcherReceiver);launcherReceiverRegistered=false;}if(backdrop!=null){backdrop.detach();backdrop=null;}getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(hostBack);if(!closing){if(!isChangingConfigurations())publisher.publishState(0);closing=true;release.releaseWindows();}super.onDestroy();}
 @Override protected void onSaveInstanceState(Bundle b){
  b.putInt("creationSourceTask",session.creationSourceTask);
  String[] components=new String[session.slots.size()];int[] sourceTaskIds=new int[session.slots.size()],sourceUserIds=new int[session.slots.size()];for(int i=0;i<session.slots.size();i++){WorkbenchSlot s=session.slots.get(i);components[i]=WorkbenchLaunch.componentWithUser(s.component,s.sourceUserId);sourceTaskIds[i]=s.sourceTaskId>=0?(s.taskId>=0?s.taskId:s.sourceTaskId):-1;sourceUserIds[i]=s.sourceUserId;}b.putStringArray("components",components);b.putIntArray("sourceTaskIds",sourceTaskIds);b.putIntArray("sourceUserIds",sourceUserIds);b.putLongArray("activeOrders",session.activeOrdersArray());b.putInt("primary",session.primary);b.putInt("layoutMode",session.layoutMode);b.putInt("previousLayout",session.previousLayout);for(WorkbenchSlot s:session.slots)if(s.pinned)b.putString("pinned",WorkbenchLaunch.componentWithUser(s.component,s.sourceUserId));super.onSaveInstanceState(b);}
 @Override public void onConfigurationChanged(Configuration c){super.onConfigurationChanged(c);Log.i(TAG,"configuration orientation="+c.orientation+" tasks="+layout.taskIds()+" defer="+entrance.deferPortrait()+" pose="+entrance.poseHeld());entrance.onConfigurationChanged();if(backdrop!=null)backdrop.onConfigurationChanged();if(stage!=null)scheduleLayout();}
 @Override public void finish(){if(retainInsteadOfFinish("finish"))return;super.finish();}
 @Override public void finishAndRemoveTask(){if(retainInsteadOfFinish("finish_remove"))return;super.finishAndRemoveTask();}
 @Override public void finishAfterTransition(){if(retainInsteadOfFinish("finish_transition"))return;super.finishAfterTransition();}
 @Override public void onBackPressed(){back.handleHostBack();}
 private boolean retainInsteadOfFinish(String reason){
  if(!keepGroup())return false;
  // A forwarded key is still navigating inside the main app. Do not leave or destroy the group.
  if(back.forwardingBack){Log.i(TAG,"finish_swallowed reason="+reason);return true;}
  back.backgroundWorkbench(reason);return true;
 }
 private boolean keepGroup(){return !closing&&initialized&&!session.slots.isEmpty();}
private void seamlessRotation(){
 WindowManager.LayoutParams attrs=getWindow().getAttributes();
 attrs.rotationAnimation=WindowManager.LayoutParams.ROTATION_ANIMATION_SEAMLESS;
 getWindow().setAttributes(attrs);
}
 public void fail(Throwable e){while(e.getCause()!=null&&e.getCause()!=e)e=e.getCause();Log.e(TAG,"workbench_error",e);if(status!=null){status.setVisibility(View.VISIBLE);status.setText("无法启动："+e.getClass().getSimpleName()+" · "+e.getMessage());}}
 public ValueAnimator addAnimation(){return layout.addAnimation;}
 public boolean backgrounded(){return backgrounded;}
 public boolean closing(){return closing;}
 public Handler contentWorker(){return pump.worker();}
 public Context context(){return this;}
 public CardMotion.Pose currentPose(WorkbenchSlot s){return surfaces.currentPose(s);}
 public CardLayout.Result cardGeometryFor(List<WorkbenchSlot> slots,int primaryIndex){return surfaces.cardGeometryFor(slots,primaryIndex);}
 public float[] roleQuad(int w,int h,float left,float top,boolean preview){return surfaces.roleQuad(w,h,left,top,preview);}
 public float[] roleQuad(int w,int h,float left,float top,boolean preview,boolean target){return surfaces.roleQuad(w,h,left,top,preview,target);}
 public void scheduleLeashFit(WorkbenchSlot s,int w,int h){surfaces.scheduleLeashFit(s,w,h);}
 public void togglePin(WorkbenchSlot s){menu.togglePin(s);}
 public boolean entranceCoverActive(){return entrance.entranceCoverActive();}
 public void prepareCoveredRecovery(Runnable mutation){overlay.prepareCoveredRecovery(mutation);}
 public void prepareRecovery(WorkbenchSlot excluded,Runnable mutation){overlay.prepareRecovery(excluded,mutation);}
 public void preparePostCloseRecovery(WorkbenchSlot excluded,Runnable mutation){overlay.preparePostCloseRecovery(excluded,mutation);}
 public void removeSlotNow(WorkbenchSlot s){release.removeSlotNow(s);}
 public void completeWorkbenchExit(boolean suppressTransition){
  if(exitCompleted)return;
  exitCompleted=true;
  if(!closing){
   CanvasImeBridge.stop(this);closing=true;publisher.publishState(0);
  }
  release.releaseWindows();
  Log.i(TAG,"workbench_exit suppress_transition="+suppressTransition);
  if(suppressTransition)suppressCloseTransition();
  finishAndRemoveTask();
  if(suppressTransition)overridePendingCloseZero();
 }
 public boolean isClosingSlot(WorkbenchSlot s){return close.isClosingSlot(s);}
 public boolean closeSideSlot(WorkbenchSlot s,boolean taskGone){return close.closeSide(s,taskGone);}
 public boolean closeMainSlot(WorkbenchSlot s,boolean taskGone){return close.closeMain(s,taskGone);}
 public boolean exitLastWindow(WorkbenchSlot s,boolean taskGone){return close.exitLastWindow(s,taskGone);}
 public WorkbenchSlot promotedPrimarySlot(){return close.promotedPrimary();}
 public void moveSwipeDrag(WorkbenchSlot s,float dx,float dy){close.moveSwipe(s,dx,dy);}
 public void releaseSwipeDrag(WorkbenchSlot s,float vx,float vy){close.releaseSwipe(s,vx,vy);}
 public void cancelSwipeDrag(WorkbenchSlot s){close.cancelSwipe(s);}
 public boolean beginSideSort(WorkbenchSlot s){return !cornerResize.active()&&sideSort.begin(s);}
 public void moveSideSort(float dx,float dy){sideSort.move(dx,dy);}
 public void releaseSideSort(){sideSort.release();}
 public void bindCardGestures(WorkbenchSlot slot){events.bindCardGestures(slot);}
 public void bindTaskCallbacks(WorkbenchSlot slot) throws ReflectiveOperationException{events.bindTaskCallbacks(slot);}
 public void onWindowStarted(WorkbenchSlot slot){events.onWindowStarted(slot);}
 public void onWindowCreateFailed(WorkbenchSlot slot){events.onWindowCreateFailed(slot);}
 public void onSurfaceDestroyed(WorkbenchSlot slot){finishTaskRotationForSlot(slot,"surface_destroyed");}
 public void abortFullscreenForDetach(WorkbenchSlot slot){if(fullscreen.fullscreenRun!=null&&fullscreen.fullscreenRun.lifecycle.open()&&fullscreen.fullscreenRun.main==slot)fullscreen.abortFullscreen(fullscreen.fullscreenRun,"task_detached",true);}
 public void finishTaskRotationForSlot(WorkbenchSlot slot,String reason){if(identity.taskRotationRun!=null&&identity.taskRotationRun.slot==slot)identity.finishTaskRotation(identity.taskRotationRun,reason);}
 public boolean isReplacementFresh(WorkbenchSlot slot){return hang.isReplacementFresh(slot);}
 public boolean bindReplacementTask(WorkbenchSlot slot,int taskId){return hang.bindReplacementTask(slot,taskId);}
 public void onReplacementInitialized(WorkbenchSlot slot,boolean success){hang.onReplacementInitialized(slot,success);}
 public void cancelReplacementForSlot(WorkbenchSlot slot,String reason){hang.cancelReplacementForSlot(slot,reason);}
 public boolean handleReplacementVanished(WorkbenchSlot slot,int task){return hang.handleReplacementVanished(slot,task);}
 public void refitEmbeddedTask(WorkbenchSlot slot){surfaces.refitEmbeddedTask(slot);}
 public void resizeSurface(WorkbenchSlot slot){surfaces.resizeSurface(slot);}
 public void awaitLayoutResize(WorkbenchSlot slot,int token){surfaces.awaitLayoutResize(slot,token);}
 public void refreshLayoutPolicy(WorkbenchSlot slot,int task,int generation,long deadline){surfaces.refreshLayoutPolicy(slot,task,generation,deadline);}
 public boolean initialized(){return initialized;}
 public void inputRole(WorkbenchSlot s,boolean isPrimary){surfaces.inputRole(s,isPrimary);}
 public boolean layoutPosted(){return layoutPosted;}
 public PackageManager packageManager(){return getPackageManager();}
 public String packageName(){return getPackageName();}
 public WorkbenchSlot pendingEntrance(){return entrance.pendingEntrance();}
 public boolean poseHeld(){return entrance.poseHeld();}
 public boolean recovering(){return overlay.recovering;}
 public Resources resources(){return getResources();}
 public void scheduleLayoutEvidence(String reason){evidence.schedule(reason);}
 public CanvasStage stage(){return stage;}
 public CardSpace cardSpace(){return stage.cardSpace();}
 public boolean stopped(){return stopped;}
 public boolean resumed(){return resumed;}
 public void submitMotionFit(SurfaceControl.Transaction fit){surfaces.submitMotionFit(fit);}
 public void supersedeHangEntrance(){hang.supersedeHangEntrance();}
 public void pokeReplacement(){hang.pokeReplacement();}
 public boolean switching(){return layout.switching();}
 public void syncSurface(WorkbenchSlot s){surfaces.syncSurface(s);}
 public Rect taskBuffer(WorkbenchSlot slot){return surfaces.taskBuffer(slot);}
 public void updateRenderBounds(WorkbenchSlot s){surfaces.updateRenderBounds(s);}
 public boolean writeLeashFit(WorkbenchSlot s,SurfaceControl.Transaction t){return surfaces.writeLeashFit(s,t);}
 public void animateAddedCard(WorkbenchSlot slot){hang.animateAddedCard(slot);}
 public ValueAnimator animation(){return layout.animation;}
 public WorkbenchBackdrop backdrop(){return backdrop;}
 public void cancelAnimation(){layout.cancelAnimation();}
 public void cancelAnimation(boolean preservePose){layout.cancelAnimation(preservePose);}
 public void cancelForLayout(boolean preservePose){entrance.cancelForLayout(preservePose);}
 public CardLayout.Result cardGeometry(){return surfaces.cardGeometry();}
 public int cardRadius(boolean isPrimary){return surfaces.cardRadius(isPrimary);}
 public void closeEntranceCover(String why){entrance.closeEntranceCover(why);}
 public void createWindow(WorkbenchSlot slot){surfaces.createWindow(slot);}
 public boolean deferPortrait(){return entrance.deferPortrait();}
 public Display display(){return getDisplay();}
 public boolean backReady(){return focus.backReady();}
 public boolean focusPrimary(String reason){return focus.focusPrimary(reason);}
 public boolean hangQuiet(){return hang.hangQuiet;}
 private TaskbarView taskbar;
 private PopupWindow taskbarPanel;
 private boolean taskbarFullscreen;
 private final DockImeFrame dockImeFrame=new DockImeFrame();
 private int priorSystemUi,priorCutout;
 private void syncTaskbarFullscreen(boolean enabled){
  if(taskbarFullscreen==enabled)return;
  Window window=getWindow();
  View decor=window.getDecorView();
  WindowManager.LayoutParams attrs=window.getAttributes();
  if(enabled){
   priorSystemUi=decor.getSystemUiVisibility();
   priorCutout=attrs.layoutInDisplayCutoutMode;
   attrs.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
   decor.setSystemUiVisibility(priorSystemUi|View.SYSTEM_UI_FLAG_FULLSCREEN|
     View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
  }else{
   attrs.layoutInDisplayCutoutMode=priorCutout;
   decor.setSystemUiVisibility(priorSystemUi);
  }
  window.setAttributes(attrs);
  window.setDecorFitsSystemWindows(!enabled);
  if(!enabled)dockImeFrame.clear();
  taskbarFullscreen=enabled;
  CanvasImeBridge.refresh(this);
  contentRoot.requestApplyInsets();
 }
 private DockEdge dockEdge;
 private boolean dockClockwise;
 public boolean dockRotated(){
  return session.layoutMode==PaneLayout.TASKBAR&&session.primary>=0&&session.primary<session.slots.size()
    &&rotatePresentation(session.slots.get(session.primary));
 }
 private void releaseDockEdge(){
  if(dockEdge!=null){dockEdge.hide();dockEdge=null;}
 }
 private void syncDockEdge(){
  boolean rotated=dockRotated();
  if(rotated!=dockClockwise){
   dockClockwise=rotated;
   CanvasImeBridge.refresh(this);
   if(dockPreview)hideTaskbar();
   if(initialized&&!closing&&!stopped)publisher.publishState(session.slots.size());
  }
  if(!rotated||!resumed||!initialized||closing||stopped||backgrounded||stage==null
    ||!stage.isAttachedToWindow()||imeVisible()||session.hangActive){
   // A reattached PopupWindow has a new input token. Publish a fresh exclusion.
   releaseDockEdge();
   return;
  }
  if(dockEdge==null)dockEdge=new DockEdge(stage,(down,phase,progress)->{
   if(dockRotated())applyDockSwipe(down,phase,progress);
  });
  dockEdge.show(stage);
 }
 private boolean dockRequested,dockPreview;
 private long dockDown,closedThrough=-1;
 private void dismissDockGesture(long down){
  // The popup may receive OUTSIDE before Launcher posts this same swipe.
  closedThrough=Math.max(closedThrough,down);
  hideTaskbar();
  stage.post(()->{
   if(!closing&&!stopped&&!backgrounded&&!dockRequested&&session.layoutMode==PaneLayout.TASKBAR)
    focusPrimary("dock_dismiss");
  });
 }
 private final Runnable expirePreview=()->{if(dockPreview)hideTaskbar();};
 private void onDockSwipe(Intent intent){
  long down=intent.getLongExtra("down",0);
  if(dockRotated()||SystemClock.uptimeMillis()-intent.getLongExtra("sent",0)>900)return;
  applyDockSwipe(down,intent.getStringExtra("phase"),intent.getFloatExtra("progress",1));
 }
 private void applyDockSwipe(long down,String phase,float progress){
  if(down<=closedThrough||down<dockDown)return;
  if(!"preview".equals(phase))closedThrough=Math.max(closedThrough,down);
  dockDown=down;
  if("cancel".equals(phase)){
   if(dockPreview)hideTaskbar();
   return;
  }
  if(!foreground||stopped||backgrounded||closing||!initialized||layout.switching()||imeVisible()
     ||session.layoutMode!=PaneLayout.TASKBAR||menu.primaryPopup!=null)return;
  if("show".equals(phase)){
   if(dockRequested)dismissDockGesture(down);
   else showTaskbar();
  }
  else if(!dockRequested&&"preview".equals(phase)){
   if(!dockPreview){
    dockPreview=true;
    layoutCaption();
   }
   if(dockPreview&&taskbar!=null)taskbar.pull(progress);
   handler.removeCallbacks(expirePreview);
   handler.postDelayed(expirePreview,5000);
  }
 }
 public void showTaskbar(){
  if(session.layoutMode!=PaneLayout.TASKBAR||imeVisible()||closing||stopped)return;
  dockRequested=true;dockPreview=false;
  handler.removeCallbacks(expirePreview);
  layoutCaption();
  if(taskbar!=null)taskbar.settle();
  Log.i(TAG,"dock_shown container="+getTaskId());
 }
 public void hideTaskbar(){
  menu.dismissDockMenu();
  handler.removeCallbacks(expirePreview);
  dockRequested=dockPreview=false;
  if(taskbar!=null)taskbar.resetMotion();
  if(taskbarPanel!=null&&taskbarPanel.isShowing())taskbarPanel.dismiss();
 }
 public void layoutCaption(){
  overlay.layoutCaption();
  boolean enabled=session.layoutMode==PaneLayout.TASKBAR;
  syncTaskbarFullscreen(enabled);
  syncDockEdge();
  if(!enabled||session.slots.isEmpty()||closing||stopped||!stage.isAttachedToWindow()||stage.getWidth()<=0){
   hideTaskbar();
   return;
  }
  if(!dockRequested&&!dockPreview)return;
  boolean rotated=dockClockwise;
  if(taskbar!=null&&(taskbar.rotated!=rotated||taskbar.night!=MenuChrome.night(this))){
   menu.dismissDockMenu();
   taskbarPanel.setOnDismissListener(null);
   taskbarPanel.dismiss();
   taskbar=null;
  }
  if(taskbar==null){
   taskbar=new TaskbarView(this,rotated,this::selectTask,this::dismissDockGesture,y->{
    if(taskbarPanel.isShowing())taskbarPanel.update(rotated?y:0,rotated?0:y,-1,-1);
   },()->{
    if(layout.taskbarReady()&&session.slots.size()<Caps.MAX_TASKS){hideTaskbar();addCard.performClick();}
   },v->{if(layout.taskbarReady())menu.primaryMenu(v);});
   int thickness=Ui.dp(this,DockMotion.HEIGHT);
   taskbarPanel=new PopupWindow(taskbar,rotated?thickness:-2,rotated?-2:thickness,false);
   taskbarPanel.setClippingEnabled(false);
   taskbarPanel.setElevation(Ui.dp(this,6));
   taskbarPanel.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
   taskbarPanel.setTouchModal(false);
   taskbarPanel.setOutsideTouchable(true);
   taskbarPanel.setTouchInterceptor((v,event)->{
    if(event.getActionMasked()==MotionEvent.ACTION_OUTSIDE){
     closedThrough=Math.max(closedThrough,event.getEventTime());
     hideTaskbar();
    }
    return false;
   });
   taskbarPanel.setOnDismissListener(()->{dockRequested=dockPreview=false;});
  }
  taskbarPanel.setTouchable(!dockPreview);
  taskbar.bind(session,rotated?stage.getHeight():stage.getWidth());
  if(taskbarPanel.isShowing())taskbarPanel.update();
  else{
   int offset=dockPreview?-Ui.dp(this,DockMotion.HEIGHT):Ui.dp(this,DockMotion.BOTTOM);
   if(rotated)taskbarPanel.showAtLocation(stage,Gravity.LEFT|Gravity.CENTER_VERTICAL,offset,0);
   else taskbarPanel.showAtLocation(stage,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL,0,offset);
  }
 }
 private void selectTask(WorkbenchSlot slot,boolean manage,View icon){
  int index=session.slots.indexOf(slot);
  if(index<0||!layout.taskbarReady())return;
  if(manage){menu.dockClose(slot,icon);return;}
  if(index!=session.primary&&icon.isLaidOut()){
   int[] point=new int[2],origin=new int[2];
   icon.getLocationOnScreen(point);stage.getLocationOnScreen(origin);
   // The pressed icon's local origin is its top-right corner after the plate rotates.
   int edge=Math.max(1,Math.round(icon.getWidth()*icon.getScaleX()));
   if(taskbar.rotated)point[0]-=edge;
   Rect anchor=new Rect(0,0,edge,edge);
   anchor.offset(point[0]-origin[0],point[1]-origin[1]);
   // Preserve the old popup orientation until it has slid off that edge.
   dockRequested=false;
   taskbarPanel.setTouchable(false);taskbarPanel.update();
   taskbar.stash(this::hideTaskbar);
   layout.promote(index,anchor);
   return;
  }
  if(index!=session.primary)promote(index);
  hideTaskbar();
 }
 public void toggleTaskbar(){layout.toggleTaskbar();publisher.publishState(session.slots.size());}
 public void syncSwapCaption(float alpha){overlay.syncSwapCaption(alpha);}
 public void unlockPromotedInput(WorkbenchSlot s){surfaces.unlockPromotedInput(s);}
 public void layoutCards(boolean animate){layout.layoutCards(animate);}
 public void layoutCards(boolean animate,SwitchMotion<WorkbenchSlot> source){layout.layoutCards(animate,source);}
 public WorkbenchSlot pendingPickerLaunch(){return hang.pendingPickerLaunch;}
 public boolean poseScreenArrival(WorkbenchSlot fresh,boolean fromEdge,boolean hungMain,boolean originalPlus){return entrance.poseScreenArrival(fresh,fromEdge,hungMain,originalPlus);}
 public boolean poseReplacementArrival(WorkbenchSlot old,WorkbenchSlot fresh,CardMotion.Pose oldPose,Bitmap oldFrame,boolean fromFullscreen){return entrance.poseReplacementArrival(old,fresh,oldPose,oldFrame,fromFullscreen);}
 public boolean poseScreenArrival(WorkbenchSlot fresh,boolean fromEdge,boolean hungMain,boolean originalPlus,long waitMs){return entrance.poseScreenArrival(fresh,fromEdge,hungMain,originalPlus,waitMs);}
 public void prepareReplacement(int index,WorkbenchSlot old,WorkbenchSlot fresh,boolean mainEntrance){hang.prepareReplacement(index,old,fresh,mainEntrance);}
 public int[] presentationSize(WorkbenchSlot s){return surfaces.presentationSize(s);}
 public void publishState(int count){publisher.publishState(count);}
 public void publishState(int count,int generation,int attempt){publisher.publishState(count,generation,attempt);}
 public boolean readOriginalPlus(){return hang.readOriginalPlus();}
 public void refreshStatus(){layout.refreshStatus();}
 public void releaseEntrance(){entrance.releaseEntrance();}
 public void releaseSlot(WorkbenchSlot s){release.releaseSlot(s);}
 public void releaseSlot(WorkbenchSlot s,boolean toFront){release.releaseSlot(s,toFront);}
 public void releaseSlot(WorkbenchSlot s,boolean toFront,boolean retainPlate){release.releaseSlot(s,toFront,retainPlate);}
 public void restoreFullscreenBounds(WorkbenchSlot s){surfaces.restoreFullscreenBounds(s);}
 public void requestCoverPose(WorkbenchSlot slot){entrance.requestCoverPose(slot);}
 public boolean rotatePresentation(WorkbenchSlot s){return surfaces.rotatePresentation(s);}
 public void setAddAnimation(ValueAnimator value){layout.addAnimation=value;}
 public int[] surfacePlate(WorkbenchSlot s){return surfaces.surfacePlate(s);}
 public CardMotion.Pose surfacePose(WorkbenchSlot s,int w,int h){return surfaces.surfacePose(s,w,h);}
 public int taskId(){return getTaskId();}
 public void updateNaturalBounds(){surfaces.updateNaturalBounds();CanvasImeBridge.refresh(this);}
 public int stableStageWidth(){return contentRoot==null?0:Math.max(0,contentRoot.getWidth()-contentRoot.getPaddingLeft()-contentRoot.getPaddingRight());}
 public int stableStageHeight(){return contentRoot==null?0:Math.max(0,contentRoot.getHeight()-contentRoot.getPaddingTop()-contentRoot.getPaddingBottom());}
 public WorkbenchSlot validateSourceTask(int id,int user) throws Exception{return identity.validateSourceTask(id,user);}
 public WorkbenchSlot validateSourceTask(int id,int user,int sourceRotation,boolean portraitBridge) throws Exception{return identity.validateSourceTask(id,user,sourceRotation,portraitBridge);}
 public WorkbenchSlot validateSourceTask(ActivityManager.RunningTaskInfo task,int user) throws Exception{return identity.validateSourceTask(task,user);}
 public boolean syncExistingSourceDirection(WorkbenchSlot slot,ActivityManager.RunningTaskInfo source,int sourceRotation,boolean portraitBridge){return identity.syncExistingSourceDirection(slot,source,sourceRotation,portraitBridge);}
 public void failSwitchPreparation(int token,String reason){layout.failSwitchPreparation(token,reason);}
 public boolean finishing(){return isFinishing();}
 public boolean gestureHandoff(){return entrance.gestureHandoff();}
 public Bitmap hangFace(WorkbenchSlot s){return hang.hangFace(s);}
 public Bitmap hangSourceFrame(){return hang.hangSourceFrame;}
 public int hangSourceTask(){return hang.hangSourceTask;}
 public int hangTask(){return hang.hangTask;}
 public void maybeAnimateAddedCard(){entrance.maybeAnimateAddedCard();}
 public SwitchPreparation switchPreparation(){return layout.switchPreparation;}
 public int switchPrepareToken(){return layout.switchPrepareToken;}
 public WindowManager windowManager(){return getWindowManager();}
 public int[][] allocation(){return surfaces.allocation();}
 public void apply(WorkbenchSlot s,int[] r){surfaces.apply(s,r);}
 public void clearHangReturnGeometry(){hang.clearHangReturnGeometry();}
 public void clearHangSourceFrame(){hang.clearHangSourceFrame();}
 public int effectiveMode(){return surfaces.effectiveMode();}
 public String entranceSurfaceKey(){return entrance.entranceSurfaceKey();}
 public String entranceWaitReason(){return entrance.entranceWaitReason();}
 public boolean hangReplace(){return hang.hangReplace;}
 public CardMotion.Pose hangReturnPose(WorkbenchSlot s){return hang.hangReturnPose(s);}
 public IdentityHashMap<WorkbenchSlot,Rect> hangReturnRects(){return hang.hangReturnRects;}
 public void layoutAddCard(int[] box){surfaces.layoutAddCard(box);}
 public ViewTreeObserver.OnPreDrawListener motionFitListener(){return surfaces.motionFitListener;}
 public void poseCard(WorkbenchSlot s,CardMotion.Pose pose,CardMotion.Pose target){surfaces.poseCard(s,pose,target);}
 public void raiseMain(){surfaces.raiseMain();}
 public void releaseEntranceCoverWhenDrawn(){entrance.releaseEntranceCoverWhenDrawn();}
 public void removeMotionFitListener(){surfaces.removeMotionFitListener();}
 public void resetCardTransform(WorkbenchSlot s){surfaces.resetCardTransform(s);}
 public CardMotion.Pose rolePose(WorkbenchSlot s,float[] box,boolean preview){return surfaces.rolePose(s,box,preview);}
 public void setAnimation(ValueAnimator value){layout.animation=value;}
 public void setMotionFitListener(ViewTreeObserver.OnPreDrawListener value){surfaces.motionFitListener=value;}
 public void setSideRight(boolean right){surfaces.sideRight=layout.sideRight=right;}
 public void setSettlingInput(boolean value){layout.settlingInput=value;}
 public boolean settlingInput(){return layout.settlingInput;}
 public boolean addExistingTask(Intent request,long pickerSelectionSession){return entrance.addExistingTask(request,pickerSelectionSession);}
 public boolean attachTaskEntrance(WorkbenchSlot fresh,boolean replace,boolean hangValue,Intent request) throws Exception{return entrance.attachTaskEntrance(fresh,replace,hangValue,request);}
 public boolean backgroundWorkbench(String reason){return back.backgroundWorkbench(reason);}
 public void cancelSwitchPreparation(String reason){layout.cancelSwitchPreparation(reason);}
 public void clearRecoveryCovers(){overlay.clearRecoveryCovers();}
 public ContentResolver contentResolver(){return getContentResolver();}
 public void fitSurface(WorkbenchSlot s,int width,int height){surfaces.fitSurface(s,width,height);}
 public void queueExistingSwitch(WorkbenchSlot selected,long sessionValue){layout.queueExistingSwitch(selected,sessionValue);}
 public void reorderTask(int id,boolean front) throws Exception{release.reorderTask(id,front);}
 public void restoreContainerFocus(){release.restoreContainerFocus();}
 public void restorePendingTasks(){release.restorePendingTasks();}
 public void setRecovering(boolean value){overlay.recovering=value;}
 public void showNativePicker(java.util.Set<String> excluded,NativeAppPicker.Selection callback){NativeAppPicker.show(this,rom.canvas,excluded,callback);}
 public long stateToken(){return publisher.stateToken;}
 public WorkbenchSlot validate(ComponentName c,WorkbenchSlot replacing) throws Exception{return identity.validate(c,replacing);}
 public WorkbenchSlot validate(ComponentName c,WorkbenchSlot replacing,int user) throws Exception{return identity.validate(c,replacing,user);}
 public void withEntranceCover(String reason,Runnable action){entrance.withEntranceCover(reason,action);}
 public void withEntranceCover(String reason,Bundle pickerOrigin,Runnable action){entrance.withEntranceCover(reason,pickerOrigin,action);}
 public Activity activity(){return this;}
 public void chooseApp(WorkbenchSlot replacing){arbiter.abort(InteractionArbiter.Kind.SIDE_SORT_MENU,"choose_app");hang.chooseApp(replacing);}
 public void closeWorkbench(){
  arbiter.abort(InteractionArbiter.Kind.HANG,"close_workbench");menu.dismissPrimaryMenu();overlay.detachCaption();arbiter.abort(InteractionArbiter.Kind.ENTRANCE_COVER,"close_workbench");
  if(closing)return;
  CanvasImeBridge.stop(this);closing=true;publisher.publishState(0);
  completeWorkbenchExit(false);
 }
 public void suppressCloseTransition(){
  if(Build.VERSION.SDK_INT>=34)overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE,0,0);
 }
 @SuppressWarnings("deprecation")
 public void overridePendingCloseZero(){
  overridePendingTransition(0,0);
 }
 public void exitToFullscreen(){fullscreen.exitToFullscreen();}
 public void hangForReplace(){hang.hangForReplace();}
 public int layoutMode(){return session.layoutMode;}
 public int mainWindowPercent(){return session.mainWindowPercent;}
 public ControlDots more(){return more;}
 public void promote(int index){arbiter.abort(InteractionArbiter.Kind.SIDE_SORT_MENU,"promote");if(index>=0&&index<session.slots.size())layout.promote(index);}
 public void setMainWindowPercent(int value){session.mainWindowPercent=value;}
 public TaskIdentityController.RotationRun taskRotationRun(){return identity.taskRotationRun;}
 public boolean sideOnRight(){return surfaces.sideRight;}
 public void toggleSidePosition(){
  arbiter.abort(InteractionArbiter.Kind.SIDE_SORT_MENU,"toggle_side_position");
  if(closing||stopped||backgrounded||!initialized||perspectiveBusy()||session.layoutMode!=PaneLayout.LEFT_RIGHT){
   Toast.makeText(this,"请等待当前操作结束后再切换侧窗位置。",Toast.LENGTH_SHORT).show();return;
  }
  boolean targetRight=!surfaces.sideRight;
  if(!SideWindowSettings.writeRight(this,targetRight)){
   Toast.makeText(this,"侧窗位置保存失败，请重试。",Toast.LENGTH_SHORT).show();return;
  }
  if(!layout.toggleSidePosition(targetRight))refreshPerspective();
 }
 public void pinGroupShortcut(){
  if(closing||stopped||backgrounded||!initialized||session.slots.size()<ShortcutGroup.MIN_APPS){
   Toast.makeText(this,"至少需要两个应用才能添加组合快捷方式。",Toast.LENGTH_SHORT).show();return;
  }
  int count=Math.min(session.slots.size(),ShortcutGroup.MAX_APPS);
  ArrayList<String> components=new ArrayList<>(count);
  ArrayList<String> labels=new ArrayList<>(count);
  int primary=Math.max(0,Math.min(session.slots.size()-1,session.primary));
  WorkbenchSlot main=session.slots.get(primary);
  components.add(WorkbenchLaunch.componentWithUser(main.component,main.sourceUserId));
  labels.add(main.label==null?"":main.label);
  for(int i=0;i<session.slots.size()&&components.size()<ShortcutGroup.MAX_APPS;i++){
   if(i==primary)continue;
   WorkbenchSlot slot=session.slots.get(i);
   components.add(WorkbenchLaunch.componentWithUser(slot.component,slot.sourceUserId));
   labels.add(slot.label==null?"":slot.label);
  }
  Intent intent=new Intent(BuildIdentity.APPLICATION_ID+ShortcutGroup.ACTION_PIN_SUFFIX);
  intent.setClassName(BuildIdentity.APPLICATION_ID,ShortcutPinActivity.class.getName());
  intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
  intent.putExtra(ShortcutGroup.EXTRA_COMPONENTS,components.toArray(new String[0]));
  intent.putExtra(ShortcutGroup.EXTRA_LABELS,labels.toArray(new String[0]));
  intent.putExtra(ShortcutGroup.EXTRA_LAYOUT_MODE,session.layoutMode);
  intent.putExtra(ShortcutGroup.EXTRA_SIDE_RIGHT,surfaces.sideRight);
  try{
   startActivity(intent);
   Log.i(TAG,"shortcut_pin_dialog_launched count="+components.size()+" mode="+session.layoutMode);
  }catch(Throwable e){
   Log.w(TAG,"shortcut_pin_dialog_launch_failed",e);
   Toast.makeText(this,"无法打开添加快捷方式界面。",Toast.LENGTH_SHORT).show();
  }
 }
 public void toggleLayout(){arbiter.abort(InteractionArbiter.Kind.SIDE_SORT_MENU,"toggle_layout");layout.toggleLayout();}
 public Window window(){return getWindow();}
 public void abandonEntrance(WorkbenchSlot slot){entrance.abandonEntrance(slot);}
 public void abortFullscreen(FullscreenController.FullscreenRun run,String reason,boolean finishHost){fullscreen.abortFullscreen(run,reason,finishHost);}
 public Button addCard(){return addCard;}
 public void applyRotationIdentity(WorkbenchSlot slot,int taskId,ActivityManager.RunningTaskInfo snapshot,boolean reread){identity.applyRotationIdentity(slot,taskId,snapshot,reread);}
 public void applyTaskDirections(){identity.applyTaskDirections();}
 public boolean beginDrag(WorkbenchSlot s){return close.beginSwipe(s);}
 public void commitRotation(WorkbenchSlot slot,int taskId,RotationIdentity identityValue){identity.commitRotation(slot,taskId,identityValue);}
 public void ensureRotationMotion(TaskIdentityController.RotationRun run){identity.ensureRotationMotion(run);}
 public void finishTaskRotation(TaskIdentityController.RotationRun run,String result){identity.finishTaskRotation(run,result);}
 public void handleTaskRootBack(WorkbenchSlot s,int task){back.handleTaskRootBack(s,task);}
 public Runnable immersivePoll(){return identity.immersivePoll;}
 public Intent intent(){return getIntent();}
 public void onEmbeddedTaskVanished(WorkbenchSlot s,int task){release.onEmbeddedTaskVanished(s,task);}
 public int pendingHangFront(){return hang.pendingHangFront;}
 public WorkbenchSlot poseSlot(){return entrance.poseSlot();}
 public void queueTaskDirections(){identity.queueTaskDirections();}
 public void raiseHangContainer(){hang.raiseHangContainer();}
 public RotationIdentity readIdentity(ActivityManager.RunningTaskInfo task){return identity.readIdentity(task);}
 void prepareDockIme(){dockImeFrame.sync(this);}
 public void refreshIme(){prepareDockIme();CanvasImeBridge.refresh(this);}
 public void removeSlot(WorkbenchSlot s){release.removeSlot(s);}
 public void removeSlot(WorkbenchSlot s,boolean taskGone){release.removeSlot(s,taskGone);}
 public void recordRotationSubmission(TaskIdentityController.RotationRun run){identity.recordRotationSubmission(run);}
 public int rotationSubmitGeneration(){return identity.rotationSubmitGeneration();}
 public WorkbenchSlot rotationSubmitSlot(){return identity.rotationSubmitSlot();}
 public int rotationSubmitTask(){return identity.rotationSubmitTask();}
 public RotationTransactions.Host rotationTransactions(){return identity.rotationTransactions;}
 public void setPendingHangFront(int value){hang.pendingHangFront=value;}
 public TextView status(){return status;}
 public void updateDirectionEnvironment(WorkbenchSlot slot){identity.updateDirectionEnvironment(slot);}
 public boolean waitingForSourceRelease(){return entrance.waitingForSourceRelease();}
 public boolean writeHeldPose(WorkbenchSlot s,SurfaceControl.Transaction t){return entrance.writeHeldPose(s,t);}
 public float[] cardBox(WorkbenchSlot s){return surfaces.cardBox(s);}
 public void detachCaption(){overlay.detachCaption();}
 public void fitRecoveryCover(WorkbenchSlot s,int w,int h){surfaces.fitRecoveryCover(s,w,h);}
 public int requestedOrientation(){return getRequestedOrientation();}
 public void releasePendingEntrance(WorkbenchSlot s){entrance.releasePendingEntrance(s);}
 public void applyCardRadius(WorkbenchSlot s,boolean isPrimary){surfaces.applyCardRadius(s,isPrimary);}
 public void clipSide(View card,int w,int h,boolean side){surfaces.clipSide(card,w,h,side);}
 public void motionOutline(WorkbenchSlot s){surfaces.motionOutline(s);}
 public void dismissPrimaryMenu(){menu.dismissPrimaryMenu();}
 public void releaseWindows(){release.releaseWindows();}
 public void setClosing(boolean value){closing=value;}
 public void stopIme(){dockImeFrame.clear();CanvasImeBridge.stop(this);}
 public void clearProjection(WorkbenchSlot s){surfaces.clearProjection(s);}
 public boolean detachLeashBeforeTransition(){return detachLeashBeforeTransition;}
 public Runnable recoveryFinish(){return overlay.recoveryFinish;}
 public void setRecoveryFinish(Runnable value){overlay.recoveryFinish=value;}
 public String taskIds(){return layout.taskIds();}
 public void dismissHang(){hang.dismissHang();}
 public boolean imeVisible(){return CanvasImeBridge.visible(this,windowImeVisible);}
 public boolean keepSurfaceOnBackground(){return keepSurfaceOnBackground;}
 public PopupWindow primaryPopup(){return menu.primaryPopup;}
 public void setBackgrounded(boolean value){backgrounded=value;if(value)releaseDockEdge();}
 public Object systemService(String name){return getSystemService(name);}
 public boolean rotatePrimaryIme(){return surfaces.rotatePrimaryIme();}
 Runnable trackPickerPopup(PopupWindow popup){return menu.trackPickerPopup(popup);}
 Runnable trackPickerPopup(PopupWindow popup,java.util.function.BooleanSupplier restoreFocus){return menu.trackPickerPopup(popup,restoreFocus);}
}
