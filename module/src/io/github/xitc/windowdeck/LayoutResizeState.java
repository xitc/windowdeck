package io.github.xitc.windowdeck;

/** Configuration acknowledgement only; it is NOT proof of a new-size buffer. */
final class LayoutResizeState {
 static final long WAIT_MS=1500;
 int generation,task=-1,width,height;
 long deadline;
 boolean pending,committing;
 int begin(int task,int width,int height,long now){
  this.task=task;this.width=width;this.height=height;deadline=now+WAIT_MS;
  pending=true;committing=false;return ++generation;
 }
 boolean current(int token,int task){return pending&&generation==token&&this.task==task;}
 boolean acknowledge(int token,int task,int width,int height){
  if(!current(token,task)||this.width!=width||this.height!=height)return false;
  pending=false;committing=false;return true;
 }
 boolean expired(int token,int task,long now){return current(token,task)&&now>=deadline;}
 void cancel(){pending=false;committing=false;generation++;task=-1;}
}
