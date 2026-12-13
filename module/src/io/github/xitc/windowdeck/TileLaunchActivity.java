package io.github.xitc.windowdeck;

import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.widget.Toast;

/** Dispatches the task identity captured before Quick Settings collapsed. */
public final class TileLaunchActivity extends Activity {
 @Override protected void onCreate(Bundle state){
  super.onCreate(state);
  if(state==null){
   int task=getIntent().getIntExtra("taskId",-1),user=getIntent().getIntExtra("userId",-1);
   int container=getIntent().getIntExtra("containerTaskId",-2),rotation=getIntent().getIntExtra("sourceRotation",-1);
   long captured=getIntent().getLongExtra("captured",0),age=SystemClock.elapsedRealtime()-captured;
   if(task>=0&&user>=0&&container>=-1&&task!=container&&captured>0&&age>=0&&age<=5000){
    LauncherIngressReceiver.startFromTile(getApplicationContext(),task,user,container,rotation,success->{
     if(!success)runOnUiThread(()->Toast.makeText(getApplicationContext(),"未能把当前应用加入工作台。",Toast.LENGTH_LONG).show());
    });
   }else Toast.makeText(this,"前台应用已变更，请再点一次磁贴。",Toast.LENGTH_SHORT).show();
  }
  finish();
 }
}
