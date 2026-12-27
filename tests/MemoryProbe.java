package tv.minimal.home;

import android.app.*;
import android.content.*;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.os.*;
import android.view.ViewGroup;
import android.widget.ImageView;
import java.io.*;
import java.util.*;
import org.json.JSONObject;

// Compiled only in the two disposable CI builds.
public class MemoryProbe extends Instrumentation {
    public static class Cover extends Activity {}
    private MainActivity home;
    private boolean candidate;
    @Override public void onCreate(Bundle args){candidate="candidate".equals(args.getString("variant"));start();}

    private String fixture(int width,int height,int index)throws Exception{
        String name=String.format(Locale.ROOT,"studio-%064x.jpg",index);
        Bitmap bmp=Bitmap.createBitmap(width,height,Bitmap.Config.RGB_565);
        bmp.eraseColor(0xff183c55+index*400);
        try(FileOutputStream file=getTargetContext().openFileOutput(name,Context.MODE_PRIVATE)){
            if(!bmp.compress(Bitmap.CompressFormat.JPEG,90,file))throw new IOException();
        }finally{bmp.recycle();}
        return name;
    }

    private int prepare()throws Exception{
        Context ctx=getTargetContext();
        Set<String> dock=new LinkedHashSet<>();
        for(ResolveInfo ri:ctx.getPackageManager().queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)){
            String pkg=ri.activityInfo.packageName;
            if(!pkg.equals(ctx.getPackageName()))dock.add(pkg);
            if(dock.size()==6)break;
        }
        if(dock.isEmpty())throw new AssertionError("no test apps");
        JSONObject cfg=StudioOptions.defaults();
        cfg.put("photo",fixture(1920,1080,1));
        cfg.getJSONObject("icons").put(dock.iterator().next(),fixture(320,180,2));
        if(!ctx.getSharedPreferences("home",0).edit().putString("studio",cfg.toString())
                .putString("dock",String.join(",",dock)).putLong("weatherTime",System.currentTimeMillis()).commit())
            throw new IOException();
        return dock.size();
    }

    private void ready(int count)throws Exception{
        for(int i=0;i<100;i++){
            if(home.onUi(()->{
                if(!home.hasWindowFocus()||!home.visible||!home.appsReady||home.dock.getChildCount()!=count+2||
                   home.wallA.getDrawable()==null&&home.wallB.getDrawable()==null)return false;
                for(int n=0;n<count;n++){
                    ViewGroup tile=(ViewGroup)home.dock.getChildAt(n);
                    if(((ImageView)tile.getChildAt(0)).getDrawable()==null)return false;
                }
                return true;
            }))return;
            Thread.sleep(100);
        }
        throw new AssertionError("Missing wallpaper or dock images");
    }

    private long pss()throws Exception{
        waitForIdleSync();
        System.gc();System.runFinalization();System.gc();Thread.sleep(500);
        return Debug.getPss();
    }

    @Override public void onStart(){
        Bundle out=new Bundle();
        try{
            int count=prepare();
            home=(MainActivity)startActivitySync(new Intent(getTargetContext(),MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            ready(count);
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_RIGHT);
            waitForIdleSync();
            runOnMainSync(home::openOverlay);
            waitForIdleSync();Thread.sleep(1200);
            if(!home.onUi(()->home.grid.getChildCount()>0))throw new AssertionError("empty grid");
            runOnMainSync(home::closeOverlay);
            waitForIdleSync();
            int focus=Math.min(count-1,2);
            runOnMainSync(()->home.dock.getChildAt(focus).requestFocus());
            long front=pss();
            if(!home.onUi(()->home.dock.getChildAt(focus).hasFocus()))throw new AssertionError("initial focus missing");
            Activity cover=startActivitySync(new Intent(getTargetContext(),Cover.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Thread.sleep(12500);
            if(home.visible)throw new AssertionError("home visible");
            long shortBg=pss();
            int retained=home.onUi(()->home.dock.getChildCount()+home.grid.getChildCount());
            if(candidate && retained!=0)
                throw new AssertionError("hidden views: "+retained);
            Thread.sleep(38000);
            long longBg=pss();
            runOnMainSync(cover::finish);
            ready(count);waitForIdleSync();
            int restored=home.onUi(()->home.dock.indexOfChild(home.dock.getFocusedChild()));
            out.putString("focus",focus+" -> "+restored);
            if(candidate && restored!=focus)throw new AssertionError("dock focus lost: "+restored);
            runOnMainSync(home::openOverlay);waitForIdleSync();Thread.sleep(500);
            if(!home.onUi(()->home.grid.getChildCount()>0))throw new AssertionError("grid restore");
            if(candidate){
                // Simulate a configured remote after the baseline -> candidate update.
                home.onUi(()->{
                    home.options.put("blockAll",true);
                    home.remoteRecovery.resume();
                    return true;
                });
                Thread.sleep(3000);
                if(!home.onUi(()->home.hasWindowFocus()))throw new AssertionError("prompt over grid");
                runOnMainSync(home::closeOverlay);
                java.lang.reflect.Field field=RemoteRecovery.class.getDeclaredField("prompt");
                field.setAccessible(true);
                boolean shown=false;
                for(int n=0;n<60&&!shown;n++){
                    Thread.sleep(100);
                    shown=home.onUi(()->{
                        AlertDialog dialog=(AlertDialog)field.get(home.remoteRecovery);
                        return dialog!=null && dialog.isShowing();
                    });
                }
                if(!shown)throw new AssertionError("missing deferred remote prompt");
                out.putString("remote","PASS");
            }
            out.putString("ram","PASS tiles="+count+" frontKiB="+front+" bg13KiB="+shortBg+
                " bg52KiB="+longBg+" retainedViews="+retained);
            finish(Activity.RESULT_OK,out);
        }catch(Throwable failure){
            out.putString("ram",android.util.Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED,out);
        }
    }
}
