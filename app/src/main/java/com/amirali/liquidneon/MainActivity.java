package com.amirali.liquidneon;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.webkit.*;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
  private static final int MEDIA_PERMISSION=4101, FILE_PICKER=4102;
  private static final String CHANNEL_ID="liquid_neon_playback";
  private static final int NOTIFICATION_ID=7101;
  private static MainActivity activeActivity;
  private WebView web;
  private ValueCallback<Uri[]> pendingFiles;
  private MediaSession mediaSession;
  private boolean mediaSessionStarted=false;
  private String currentTitle="Liquid Neon", currentArtist="Neon Pulse";
  private boolean currentPlaying=false;

  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    activeActivity=this;
    getWindow().setStatusBarColor(0xff040710);
    getWindow().setNavigationBarColor(0xff040710);
    createNotificationChannel();
    initializeMediaSession();
    web=new WebView(this); setContentView(web);
    WebSettings s=web.getSettings();
    s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true); s.setDatabaseEnabled(true);
    s.setAllowFileAccess(true); s.setAllowContentAccess(true); s.setMediaPlaybackRequiresUserGesture(false);
    web.addJavascriptInterface(new Object() {
      @JavascriptInterface public void rescanAudio(){ runOnUiThread(() -> requestAudioPermission()); }
    },"Android");
    web.addJavascriptInterface(new Object() {
      @JavascriptInterface public void updateNowBar(String payload){
        runOnUiThread(() -> applyMediaState(payload));
      }
    },"AndroidBridge");
    web.setWebViewClient(new WebViewClient(){
      @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req){
        Uri u=req.getUrl();
        if("content".equals(u.getScheme())) try {
          InputStream in=getContentResolver().openInputStream(u);
          String type=getContentResolver().getType(u);
          if(type==null) type=u.getPath()!=null && u.getPath().contains("albumart") ? "image/jpeg" : "audio/mpeg";
          return new WebResourceResponse(type,null,in);
        } catch(Exception ignored){}
        return super.shouldInterceptRequest(v,req);
      }
      @Override public void onPageFinished(WebView v,String url){
        v.evaluateJavascript("if(window.setSystemInsets)window.setSystemInsets(28,14);",null);
        requestAudioPermission();
      }
    });
    web.setWebChromeClient(new WebChromeClient(){
      @Override public boolean onShowFileChooser(WebView v,ValueCallback<Uri[]> cb,FileChooserParams p){
        if(pendingFiles!=null) pendingFiles.onReceiveValue(null);
        pendingFiles=cb;
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"audio/*","image/*"});
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        startActivityForResult(i,FILE_PICKER); return true;
      }
    });
    web.loadUrl("file:///android_asset/index.html");
  }

  private void initializeMediaSession(){
    mediaSession=new MediaSession(this,"LiquidNeonMediaSession");
    mediaSession.setCallback(new MediaSession.Callback(){
      @Override public void onPlay(){ dispatchMediaAction("play"); }
      @Override public void onPause(){ dispatchMediaAction("pause"); }
      @Override public void onSkipToNext(){ dispatchMediaAction("next"); }
      @Override public void onSkipToPrevious(){ dispatchMediaAction("prev"); }
      @Override public void onSeekTo(long pos){ dispatchMediaAction("seek:"+Math.max(0,pos/1000)); }
      @Override public void onStop(){ dispatchMediaAction("pause"); }
    });
    mediaSession.setSessionActivity(PendingIntent.getActivity(this,0,
      new Intent(this,MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP),
      PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE));
  }

  public static void dispatchMediaAction(String action){
    MainActivity a=activeActivity;
    if(a==null || a.web==null) return;
    a.runOnUiThread(() -> {
      if(a.web==null)return;
      String js="if(window.handleNativeMediaAction)window.handleNativeMediaAction("+JSONObject.quote(action)+")";
      a.web.evaluateJavascript(js,null);
    });
  }

  private void applyMediaState(String payload){
    try{
      JSONObject j=new JSONObject(payload);
      currentTitle=j.optString("title","Liquid Neon");
      currentArtist=j.optString("artist","Neon Pulse");
      currentPlaying=j.optBoolean("isPlaying",false);
      long duration=Math.max(0,j.optLong("duration",0))*1000L;
      long position=Math.max(0,j.optLong("position",0))*1000L;

      MediaMetadata.Builder metadata=new MediaMetadata.Builder()
        .putString(MediaMetadata.METADATA_KEY_TITLE,currentTitle)
        .putString(MediaMetadata.METADATA_KEY_ARTIST,currentArtist)
        .putString(MediaMetadata.METADATA_KEY_ALBUM,j.optString("album","Liquid Neon"))
        .putLong(MediaMetadata.METADATA_KEY_DURATION,duration);
      Bitmap artwork=loadArtwork(j.optString("coverUrl",""));
      if(artwork!=null) metadata.putBitmap(MediaMetadata.METADATA_KEY_ART,artwork);
      mediaSession.setMetadata(metadata.build());

      long actions=PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|
        PlaybackState.ACTION_PLAY_PAUSE|PlaybackState.ACTION_SKIP_TO_NEXT|
        PlaybackState.ACTION_SKIP_TO_PREVIOUS|PlaybackState.ACTION_SEEK_TO;
      int state=currentPlaying?PlaybackState.STATE_PLAYING:PlaybackState.STATE_PAUSED;
      mediaSession.setPlaybackState(new PlaybackState.Builder().setActions(actions)
        .setState(state,position,currentPlaying?1f:0f).build());

      if(currentPlaying) {
        mediaSessionStarted=true;
        mediaSession.setActive(true);
        updatePlaybackNotification();
      } else if(mediaSessionStarted) {
        updatePlaybackNotification();
      }
    }catch(Exception ignored){}
  }

  private Bitmap loadArtwork(String value){
    if(value==null || value.isEmpty())return null;
    try{
      if(value.startsWith("data:image")){
        int comma=value.indexOf(',');
        if(comma>0)return BitmapFactory.decodeByteArray(Base64.decode(value.substring(comma+1),Base64.DEFAULT),0,
          Base64.decode(value.substring(comma+1),Base64.DEFAULT).length);
      }
      if(value.startsWith("content://")){
        try(InputStream in=getContentResolver().openInputStream(Uri.parse(value))){
          return in==null?null:BitmapFactory.decodeStream(in);
        }
      }
    }catch(Exception ignored){}
    return null;
  }

  private void createNotificationChannel(){
    if(Build.VERSION.SDK_INT>=26){
      NotificationChannel channel=new NotificationChannel(CHANNEL_ID,"Liquid Neon playback",NotificationManager.IMPORTANCE_LOW);
      channel.setDescription("Music playback controls");
      channel.setShowBadge(false);
      getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }
  }

  private PendingIntent actionIntent(String action,int requestCode){
    Intent i=new Intent(this,MediaActionReceiver.class).setAction(action);
    return PendingIntent.getBroadcast(this,requestCode,i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
  }

  private void updatePlaybackNotification(){
    if(mediaSession==null || !mediaSessionStarted)return;
    Intent launch=new Intent(this,MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
    PendingIntent content=PendingIntent.getActivity(this,0,launch,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    Notification.Builder builder=Build.VERSION.SDK_INT>=26
      ?new Notification.Builder(this,CHANNEL_ID):new Notification.Builder(this);
    builder.setSmallIcon(android.R.drawable.ic_media_play)
      .setContentTitle(currentTitle).setContentText(currentArtist)
      .setContentIntent(content).setOnlyAlertOnce(true)
      .setVisibility(Notification.VISIBILITY_PUBLIC)
      .setOngoing(currentPlaying);
    builder.addAction(new Notification.Action.Builder(android.R.drawable.ic_media_previous,"Previous",actionIntent("prev",1)).build());
    builder.addAction(new Notification.Action.Builder(
      currentPlaying?android.R.drawable.ic_media_pause:android.R.drawable.ic_media_play,
      currentPlaying?"Pause":"Play",actionIntent(currentPlaying?"pause":"play",2)).build());
    builder.addAction(new Notification.Action.Builder(android.R.drawable.ic_media_next,"Next",actionIntent("next",3)).build());
    builder.setStyle(new Notification.MediaStyle().setMediaSession(mediaSession.getSessionToken())
      .setShowActionsInCompactView(0,1,2));
    getSystemService(NotificationManager.class).notify(NOTIFICATION_ID,builder.build());
  }

  private void requestAudioPermission(){
    String p=Build.VERSION.SDK_INT>=33?Manifest.permission.READ_MEDIA_AUDIO:Manifest.permission.READ_EXTERNAL_STORAGE;
    if(Build.VERSION.SDK_INT>=23 && checkSelfPermission(p)!=PackageManager.PERMISSION_GRANTED)
      requestPermissions(new String[]{p},MEDIA_PERMISSION);
    else scanAudio();
  }
  @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){
    super.onRequestPermissionsResult(r,p,g);
    if(r==MEDIA_PERMISSION && g.length>0 && g[0]==PackageManager.PERMISSION_GRANTED) scanAudio();
  }
  private void scanAudio(){
    if(web==null)return;
    JSONArray a=new JSONArray();
    Uri base=MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
    String[] cols={MediaStore.Audio.Media._ID,MediaStore.Audio.Media.TITLE,MediaStore.Audio.Media.ARTIST,
      MediaStore.Audio.Media.ALBUM,MediaStore.Audio.Media.DURATION,MediaStore.Audio.Media.ALBUM_ID};
    try(Cursor c=getContentResolver().query(base,cols,MediaStore.Audio.Media.IS_MUSIC+"!=0",null,MediaStore.Audio.Media.DATE_ADDED+" DESC")){
      if(c!=null)while(c.moveToNext()){
        long id=c.getLong(0), albumId=c.getLong(5);
        JSONObject t=new JSONObject();
        t.put("id","media-"+id);
        t.put("title",c.getString(1)==null?"آهنگ ناشناس":c.getString(1));
        t.put("artist",c.getString(2)==null?"خواننده ناشناس":c.getString(2));
        t.put("album",c.getString(3)==null?"":c.getString(3));
        t.put("duration",Math.max(1,c.getLong(4)/1000));
        t.put("fileUrl",Uri.withAppendedPath(base,String.valueOf(id)).toString());
        if(albumId>0)t.put("coverUrl",Uri.parse("content://media/external/audio/albumart/"+albumId).toString());
        a.put(t);
      }
    }catch(Exception ignored){}
    String payload=a.toString();
    runOnUiThread(()->web.evaluateJavascript("if(window.applyAutoScannedTracks)window.applyAutoScannedTracks(JSON.parse("+JSONObject.quote(payload)+"));",null));
  }
  @Override protected void onActivityResult(int r,int result,Intent data){
    super.onActivityResult(r,result,data);
    if(r==FILE_PICKER && pendingFiles!=null){
      Uri[] out=null;
      if(result==RESULT_OK && data!=null){
        if(data.getClipData()!=null){int n=data.getClipData().getItemCount();out=new Uri[n];for(int j=0;j<n;j++)out[j]=data.getClipData().getItemAt(j).getUri();}
        else if(data.getData()!=null)out=new Uri[]{data.getData()};
      }
      pendingFiles.onReceiveValue(out);pendingFiles=null;
    }
  }
  @Override public void onBackPressed(){if(web!=null&&web.canGoBack())web.goBack();else super.onBackPressed();}
  @Override protected void onDestroy(){
    if(activeActivity==this)activeActivity=null;
    if(mediaSession!=null){mediaSession.setActive(false);mediaSession.release();mediaSession=null;}
    if(web!=null){web.destroy();web=null;}
    super.onDestroy();
  }
}