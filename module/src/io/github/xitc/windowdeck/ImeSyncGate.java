package io.github.xitc.windowdeck;

/** One WMS reply may transfer a resize into the current task's host draw. */
final class ImeSyncGate {
 private int task=-1,generation;
 private boolean waiting;
 void begin(int task,int generation){this.task=task;this.generation=generation;waiting=true;}
 boolean accept(int task,int generation){
  if(!waiting||this.task!=task||this.generation!=generation)return false;
  waiting=false;return true;
 }
 void cancel(){waiting=false;task=-1;}
}
