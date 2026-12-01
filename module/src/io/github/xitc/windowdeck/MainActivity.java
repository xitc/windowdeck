package io.github.xitc.windowdeck;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.*;
import java.util.*;
public final class MainActivity extends Activity {
 private static final int SLOTS=Caps.MAX_TASKS;
 private static final String[] DEFAULT_LABELS={"计算器","设置","未添加","未添加","未添加"};
 private String[] components;
 private final String[] labels=new String[SLOTS];
 private final SettingsRow[] picks=new SettingsRow[SLOTS];
 private DiagnosticsSettings diagnostics;
 private boolean wallpaperImporting;
 private LinearLayout body; private TextView status; private SettingsRow start;
 private boolean atomicRotate=AtomicPresentation.DEFAULT,originalPlus=HangPlace.DEFAULT;
 protected void onCreate(Bundle state){super.onCreate(state);
  components=WorkbenchLaunch.selectedComponents(this);
  for(int i=0;i<SLOTS;i++)labels[i]=getPreferences(0).getString("label"+i,DEFAULT_LABELS[i]);
  atomicRotate=SideWindowSettings.local(this);
  originalPlus=getPreferences(0).getBoolean(HangPlace.PREF,HangPlace.DEFAULT);
  LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
  root.setBackgroundColor(SettingsTheme.background(this));Ui.insets(root);setContentView(root);SettingsTheme.systemBars(this);
  ScrollView scroll=new ScrollView(this);scroll.setId(0x574401);root.addView(scroll,new LinearLayout.LayoutParams(-1,-1));
  body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);
  body.setPadding(0,0,0,dp(28));scroll.addView(body);
  header();
  workGroup();
  sideGroup();
  appGroup();
  compatGroup();
  diagnostics=new DiagnosticsSettings(this,group("诊断"),state);
  footer();
 }
 @Override protected void onSaveInstanceState(Bundle state){
  super.onSaveInstanceState(state);diagnostics.save(state);
 }
 @Override protected void onActivityResult(int request,int result,Intent data){
  super.onActivityResult(request,result,data);
  if(request==WorkbenchWallpaper.REQUEST&&result==RESULT_OK&&data!=null&&data.getData()!=null){
   if(wallpaperImporting)return;
   wallpaperImporting=true;status.setText("正在保存壁纸…");
   android.net.Uri image=data.getData();Context app=getApplicationContext();
   new Thread(()->{
    String message;
    try{WorkbenchWallpaper.importImage(app,image);message="工作台壁纸已保存，返回工作台生效。";}
    catch(Exception|OutOfMemoryError e){message="图片读取失败，原壁纸已保留。";}
    final String outcome=message;
    runOnUiThread(()->{wallpaperImporting=false;if(!isDestroyed())status.setText(outcome);});
   },"WindowDeckWallpaperImport").start();
  }
  if(request==DiagnosticsSettings.EXPORT_REQUEST)diagnostics.onResult(result,data);
 }
 private void header(){
  TextView heading=SettingsTheme.title(this,"多窗工作台");heading.setTextSize(28);
  LinearLayout.LayoutParams headParams=new LinearLayout.LayoutParams(-2,-2);
  headParams.leftMargin=dp(16);headParams.rightMargin=dp(16);headParams.topMargin=dp(16);
  body.addView(heading,headParams);
  TextView intro=SettingsTheme.summary(this,"最多五个实时应用窗口，支持运行中添加、替换和移出。");
  LinearLayout.LayoutParams introParams=new LinearLayout.LayoutParams(-1,-2);
  introParams.leftMargin=dp(16);introParams.rightMargin=dp(16);introParams.topMargin=dp(6);
  body.addView(intro,introParams);
  LinearLayout meta=new LinearLayout(this);meta.setOrientation(LinearLayout.HORIZONTAL);meta.setGravity(Gravity.CENTER_VERTICAL);
  TextView chip=new TextView(this);chip.setText("Beta");chip.setTextSize(11);chip.setTextColor(SettingsTheme.accent(this));
  chip.setTypeface(SettingsTheme.medium());chip.setBackground(SettingsTheme.pill(this,((SettingsTheme.accent(this)&0x00ffffff)|0x20000000),6));
  chip.setPadding(dp(8),dp(2),dp(8),dp(2));meta.addView(chip);
  TextView target=SettingsTheme.summary(this,"PJZ110 · ColorOS 17");
  LinearLayout.LayoutParams targetParams=new LinearLayout.LayoutParams(-2,-2);targetParams.leftMargin=dp(8);
  meta.addView(target,targetParams);
  LinearLayout.LayoutParams metaParams=new LinearLayout.LayoutParams(-1,-2);
  metaParams.leftMargin=dp(16);metaParams.rightMargin=dp(16);metaParams.topMargin=dp(10);
  body.addView(meta,metaParams);
 }
 private void workGroup(){
  LinearLayout card=group("工作台");
  SettingsRow wallpaper=SettingsRow.action(this,SettingsGlyph.SIZE,SettingsTheme.purple(this),"工作台背景壁纸","选择图片或恢复系统壁纸",null);
  wallpaper.view.setOnClickListener(v->{
   if(wallpaperImporting){status.setText("正在保存壁纸，请稍候。");return;}
   new AlertDialog.Builder(this).setTitle("工作台背景壁纸").setItems(new String[]{"选择图片","恢复系统壁纸"},(d,n)->{
    if(n==1){WorkbenchWallpaper.file(this).delete();status.setText("已恢复系统壁纸，返回工作台生效。");}
    else try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE),WorkbenchWallpaper.REQUEST);}
    catch(ActivityNotFoundException e){status.setText("找不到系统图片选择器。");}
   }).show();
  });
  card.addView(wallpaper.view);
  SettingsRow size=SettingsRow.action(this,SettingsGlyph.SIZE,SettingsTheme.blue(this),"主窗口大小","按比例缩放主窗，侧窗自动让位",MainWindowSettings.local(this)+"%");
  size.view.setOnClickListener(v->MainWindowSettings.show(this,size.value));
  card.addView(size.view);
  SettingsRow corner=SettingsRow.switchRow(this,SettingsGlyph.RESUME,SettingsTheme.purple(this),"右下角斜滑启动",
   "横竖屏应用均可从右下角向左上滑进入；关闭后使用桌面上滑入口",CornerEntrySettings.local(this),wanted->{
   if(!CornerEntrySettings.save(this,wanted)){status.setText("启动方式保存失败，请重试。");return false;}
   return true;
  });
  card.addView(corner.view);
  SettingsRow resume=SettingsRow.action(this,SettingsGlyph.RESUME,SettingsTheme.blue(this),"打开 / 恢复当前工作台","回到已保存的窗口组合",null);
  resume.view.setOnClickListener(v->launch(true));
  card.addView(resume.view);
  SettingsRow tile=SettingsRow.action(this,SettingsGlyph.RESUME,SettingsTheme.blue(this),"添加快捷磁贴","从控制中心把当前应用带入工作台",null);
  tile.view.setOnClickListener(v->addWorkbenchTile());
  card.addView(tile.view);
  start=SettingsRow.action(this,SettingsGlyph.NEW,SettingsTheme.green(this),"用所选应用新建工作台","会替换当前多窗口容器",null);
  start.view.setOnClickListener(v->launch(false));
  card.addView(start.view);
 }
 private void addWorkbenchTile(){
  StatusBarManager manager=getSystemService(StatusBarManager.class);
  if(manager==null){status.setText("请在控制中心编辑磁贴，添加“多窗工作台”。");return;}
  manager.requestAddTileService(new ComponentName(this,WorkbenchTile.class),getText(R.string.workbench_tile_label),
   android.graphics.drawable.Icon.createWithResource(this,R.drawable.ic_workbench_tile),getMainExecutor(),result->{
    if(result==StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED)status.setText("已添加“多窗工作台”磁贴。");
    else if(result==StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED)status.setText("控制中心已有“多窗工作台”磁贴。");
    else if(result!=StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED)status.setText("请在控制中心编辑磁贴，添加“多窗工作台”。");
   });
 }
 private void sideGroup(){
  LinearLayout card=group("侧窗");
  SettingsRow trapezoid=SettingsRow.switchRow(this,SettingsGlyph.SIDE,SettingsTheme.orange(this),"侧窗梯形",
   "靠主窗的一边朝整排中线收缩，主窗保持矩形",atomicRotate,wanted->{
   if(!SideWindowSettings.save(this,wanted)){status.setText("侧窗梯形设置保存失败，请重试。");return false;}
   atomicRotate=wanted;return true;
  });
  card.addView(trapezoid.view);
  SettingsRow plus=SettingsRow.switchRow(this,SettingsGlyph.PLUS_MODE,SettingsTheme.purple(this),"原版添加",
   "点侧栏「＋」后从桌面打开的应用进入侧窗，当前主窗保持",originalPlus,wanted->{
   originalPlus=wanted;getPreferences(0).edit().putBoolean(HangPlace.PREF,wanted).apply();return true;
  });
  card.addView(plus.view);
 }
 private void appGroup(){
  int[] slotColors={SettingsTheme.blue(this),SettingsTheme.green(this),SettingsTheme.orange(this),SettingsTheme.purple(this),SettingsTheme.red(this)};
  LinearLayout card=group("应用");
  for(int i=0;i<SLOTS;i++){
   final int slot=i;
   picks[i]=SettingsRow.action(this,SettingsGlyph.APP,slotColors[i%slotColors.length],slotTitle(i),null,labels[i]);
   picks[i].view.setOnClickListener(v->pick(slot));
   card.addView(picks[i].view);
  }
 }
 private void compatGroup(){
  LinearLayout card=group("兼容");
  SettingsRow video=SettingsRow.action(this,SettingsGlyph.VIDEO,SettingsTheme.red(this),"视频全屏兼容","按包名决定哪些应用跟随系统方向全屏",null);
  video.view.setOnClickListener(v->NativeVideoSettings.show(this));
  card.addView(video.view);
 }
 private void footer(){
  TextView hint=SettingsTheme.summary(this,"首次使用：在 LSPosed 勾选“多窗口”（com.oplus.pscanvas）与“系统桌面”（com.android.launcher），再重新启动这两个进程。启动及上滑加入已有任务需要 Root；新建会替换当前多窗口容器。");
  hint.setPadding(dp(32),dp(12),dp(32),0);body.addView(hint);
  status=SettingsTheme.summary(this,"适配 PJZ110 · ColorOS 17\n实验版：退出时解除窗口嵌入，不清除应用数据。");
  status.setPadding(dp(32),dp(12),dp(32),0);body.addView(status);
 }
 private LinearLayout group(String title){
  TextView header=SettingsTheme.category(this,title);
  header.setPadding(dp(32),dp(8),dp(32),dp(6));body.addView(header);
  LinearLayout card=new LinearLayout(this);card.setOrientation(LinearLayout.VERTICAL);
  card.setBackground(SettingsTheme.card(this));Ui.round(card,dp(SettingsTheme.CARD_RADIUS));
  LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
  lp.leftMargin=dp(SettingsTheme.CARD_MARGIN);lp.rightMargin=dp(SettingsTheme.CARD_MARGIN);lp.topMargin=dp(2);
  body.addView(card,lp);
  return card;
 }
 private int dp(int value){return Ui.dp(this,value);}
 private String slotTitle(int i){return i==0?"主应用":"侧窗 "+i;}
 /** Slots past the two required ones can be cleared again, so 2..4 all offer the choice. */
 private void pick(int slot){
  if(slot>=2&&!components[slot].isEmpty()){
   new AlertDialog.Builder(this).setTitle("第 "+(slot+1)+" 个应用").setItems(new String[]{"更换应用","不添加这个应用"},(d,n)->{if(n==0)selectApp(slot);else savePick(slot,"","未添加");}).show();
  }else selectApp(slot);
 }
 private void selectApp(int slot){
  Set<String> excluded=new HashSet<>();for(int i=0;i<SLOTS;i++)if(i!=slot&&!components[i].isEmpty()){ComponentName c=ComponentName.unflattenFromString(userPart(components[i])[0]);if(c!=null)excluded.add(c.getPackageName()+"/"+userPart(components[i])[1]);}
  AppPicker.show(this,excluded,(c,label,user)->savePick(slot,componentWithUser(c,user),label));
 }
 /** Slot components carry an optional "|<user>" suffix for clones; split it off here. */
 static String[] userPart(String flat){
  if(flat==null)return new String[]{"",String.valueOf(0)};
  int bar=flat.lastIndexOf('|');
  if(bar>=0){try{int u=Integer.parseInt(flat.substring(bar+1));if(u>=0)return new String[]{flat.substring(0,bar),String.valueOf(u)};}catch(Throwable ignored){}}
  return new String[]{flat,String.valueOf(0)};
 }
 static String componentWithUser(ComponentName component,int user){return component.flattenToString()+(user>0?"|"+user:"");}
 private void savePick(int slot,String component,String label){components[slot]=component;labels[slot]=label;picks[slot].setValue(label);getPreferences(0).edit().putString("component"+slot,component).putString("label"+slot,label).apply();}
 private void launch(boolean resume){
  String command=WorkbenchLaunch.command(components,atomicRotate,resume);
  if(command==null){status.setText(WorkbenchLaunch.SELECT_APPS);return;}
  start.setEnabled(false);status.setText("正在请求 Root 并启动…");
  WorkbenchLaunch.send(command,(success,message)->{start.setEnabled(true);status.setText(message);});
 }
}
