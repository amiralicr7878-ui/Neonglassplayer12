package com.amirali.liquidneon;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class MediaActionReceiver extends BroadcastReceiver {
  @Override public void onReceive(Context context, Intent intent) {
    if(intent!=null && intent.getAction()!=null) {
      MainActivity.dispatchMediaAction(intent.getAction());
    }
  }
}