package io.github.xitc.windowdeck;

/** Conservative admission for the host-only resize experiment. */
final class ImeViewportPolicy {
 static boolean compatible(String packageName){
  // QQ 9.2.10 on C17 .202 repeatedly hides IME 20–25 ms after this resize.
  // Task-level dp acknowledgement is not an Activity/IME compatibility signal.
  return packageName!=null&&!"com.tencent.mobileqq".equals(packageName);
 }
 static final long SYNC_WAIT_MS=6500,COMMIT_WAIT_MS=1500;
 private ImeViewportPolicy(){}
}
