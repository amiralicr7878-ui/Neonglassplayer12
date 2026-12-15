package com.amirali.liquidneon;
import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.webkit.*;
import java.io.InputStream;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
  private static final int MEDIA_PERMISSION=4101, FILE_PICKER=4102;
  private WebView web;
  private ValueCallback<Uri[]> pendingFiles;

  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    getWindow().setStatusBarColor(0xff040710);
    getWindow().setNavigationBarColor(0xff040710);
    web=new WebView(this); setContentView(web);
    WebSettings s=web.getSettings();
    s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true); s.setDatabaseEnabled(true);
    s.setAllowFileAccess(true); s.setAllowContentAccess(true); s.setMediaPlaybackRequiresUserGesture(false);
    web.addJavascriptInterface(new Object() {
      @JavascriptInterface public void rescanAudio(){ runOnUiThread(() -> requestAudioPermission()); }
    },"Android");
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
  @Override protected void onDestroy(){if(web!=null){web.destroy();web=null;}super.onDestroy();}
}