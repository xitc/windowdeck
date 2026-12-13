package io.github.xitc.windowdeck;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.util.Log;
import android.widget.Toast;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class WorkbenchTile extends TileService {
 private static final Pattern FOREGROUND=Pattern.compile("(?m)^WindowDeck foreground (\\d+) (\\d+) (-?\\d+)(?: (-?\\d+))?$");
 static final String QUERY_FOREGROUND=BuildIdentity.APPLICATION_ID+".TILE_FOREGROUND";
 private boolean capturePending;
 @Override public void onStartListening(){
  Tile tile=getQsTile();
  if(tile==null)return;
  tile.setState(Tile.STATE_INACTIVE);
  tile.updateTile();
 }

 @Override public void onClick(){
  if(isLocked())unlockAndRun(this::captureForeground);
  else captureForeground();
 }

 private void captureForeground(){
  if(capturePending)return;
  capturePending=true;
  Handler main=new Handler(Looper.getMainLooper());
  android.app.BroadcastOptions options=android.app.BroadcastOptions.makeBasic();
  options.setShareIdentityEnabled(true);
  options.setDeferralPolicy(android.app.BroadcastOptions.DEFERRAL_POLICY_NONE);
  Intent query=new Intent(QUERY_FOREGROUND).setPackage("com.android.launcher").addFlags(Intent.FLAG_RECEIVER_FOREGROUND|Intent.FLAG_RECEIVER_REGISTERED_ONLY);
  sendOrderedBroadcast(query,null,options.toBundle(),new android.content.BroadcastReceiver(){
   @Override public void onReceive(android.content.Context context,Intent intent){
    if(getResultCode()!=1){captureWithRoot(main);return;}
    openForeground(getResultData());
   }
  },main,0,null,null);
 }

 private void openForeground(String reply){
  Matcher match=FOREGROUND.matcher(reply==null?"":reply);
  if(!match.find()){showError("请在要加入工作台的全屏应用中点击磁贴。");return;}
  openWorkbench(Integer.parseInt(match.group(1)),Integer.parseInt(match.group(2)),
   Integer.parseInt(match.group(3)),match.group(4)==null?-1:Integer.parseInt(match.group(4)),SystemClock.elapsedRealtime());
 }

 private void captureWithRoot(Handler main){
  new Thread(()->{
   try{
    Process probe=new ProcessBuilder("su","-c",LauncherIngressReceiver.rootHelper(this,TaskIngress.class)+" --foreground")
     .redirectErrorStream(true).start();
    if(!probe.waitFor(5,TimeUnit.SECONDS)){probe.destroy();throw new IOException("foreground query timed out");}
    if(probe.exitValue()!=0)throw new IOException("foreground query exit="+probe.exitValue());
    String reply=LauncherIngressReceiver.readCommandOutput(probe);
    main.post(()->openForeground(reply));
   }catch(Exception e){
    Log.w("WindowDeck","tile_foreground_failed",e);
    main.post(()->showError("无法读取前台应用，请检查多窗工作台的 Root 授权。"));
   }
  },"WindowDeckTileForeground").start();
 }

 private void openWorkbench(int task,int user,int container,int rotation,long captured){
  capturePending=false;
  if(isLocked())return;
  if(container>=0){
   android.content.SharedPreferences state=getSharedPreferences("workbench_state",MODE_PRIVATE);
   if(state.getInt("container",-1)!=container||state.getInt("count",0)<1){
    showError("当前工作台会话不可用，请重试。");return;
   }
  }
  Intent intent=new Intent(this,TileLaunchActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
   .putExtra("taskId",task).putExtra("userId",user).putExtra("containerTaskId",container).putExtra("sourceRotation",rotation).putExtra("captured",captured);
  startActivityAndCollapse(PendingIntent.getActivity(this,0,intent,
   PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_ONE_SHOT|PendingIntent.FLAG_CANCEL_CURRENT));
 }

 private void showError(String message){
  capturePending=false;
  Toast.makeText(this,message,Toast.LENGTH_SHORT).show();
 }
}
