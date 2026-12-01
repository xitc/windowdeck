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
 private static final Pattern FOREGROUND=Pattern.compile("(?m)^WindowDeck foreground (\\d+) (\\d+) (-?\\d+)$");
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
  new Thread(()->{
   try{
    Process probe=new ProcessBuilder("su","-c",LauncherIngressReceiver.rootHelper(this,TaskIngress.class)+" --foreground")
     .redirectErrorStream(true).start();
    if(!probe.waitFor(5,TimeUnit.SECONDS)){probe.destroy();throw new IOException("foreground query timed out");}
    if(probe.exitValue()!=0)throw new IOException("foreground query exit="+probe.exitValue());
    Matcher match=FOREGROUND.matcher(LauncherIngressReceiver.readCommandOutput(probe));
    if(!match.find()){
     main.post(()->showError("请在要加入工作台的全屏应用中点击磁贴。"));return;
    }
    int task=Integer.parseInt(match.group(1)),user=Integer.parseInt(match.group(2)),container=Integer.parseInt(match.group(3));
    long captured=SystemClock.elapsedRealtime();
    main.post(()->openWorkbench(task,user,container,captured));
   }catch(Exception e){
    Log.w("WindowDeck","tile_foreground_failed",e);
    main.post(()->showError("无法读取前台应用，请检查多窗工作台的 Root 授权。"));
   }
  },"WindowDeckTileForeground").start();
 }

 private void openWorkbench(int task,int user,int container,long captured){
  capturePending=false;
  if(isLocked())return;
  if(container>=0){
   android.content.SharedPreferences state=getSharedPreferences("workbench_state",MODE_PRIVATE);
   if(state.getInt("container",-1)!=container||state.getInt("count",0)<1){
    showError("当前工作台会话不可用，请重试。");return;
   }
  }
  Intent intent=new Intent(this,TileLaunchActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
   .putExtra("taskId",task).putExtra("userId",user).putExtra("containerTaskId",container).putExtra("captured",captured);
  startActivityAndCollapse(PendingIntent.getActivity(this,0,intent,
   PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_ONE_SHOT|PendingIntent.FLAG_CANCEL_CURRENT));
 }

 private void showError(String message){
  capturePending=false;
  Toast.makeText(this,message,Toast.LENGTH_SHORT).show();
 }
}
