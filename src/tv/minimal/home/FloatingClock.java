package tv.minimal.home;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.TextView;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.*;

final class FloatingClock {
    private final Context app;
    private final WindowManager wm;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private TextView view;
    boolean shown(){return view!=null && view.isAttachedToWindow();}
    private WindowManager.LayoutParams lp;
    private JSONObject cfg;
    private final Runnable tick=this::update;
    FloatingClock(Context ctx){
        app=ctx.getApplicationContext();
        wm=(WindowManager)app.getSystemService(Context.WINDOW_SERVICE);
    }
    void hide(){
        ui.removeCallbacks(tick);
        if(view!=null)try{wm.removeViewImmediate(view);}catch(RuntimeException ignored){}
        view=null;lp=null;cfg=null;
    }
    void show(JSONObject settings){
        hide();
        if(!settings.optBoolean("floatOn")||!Settings.canDrawOverlays(app)||
           !((PowerManager)app.getSystemService(Context.POWER_SERVICE)).isInteractive())return;
        cfg=settings;
        try{
            int flags=WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
            lp=new WindowManager.LayoutParams(-2,-2,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,flags,PixelFormat.TRANSLUCENT);
            lp.setTitle("MinimalHomeClock");
            lp.alpha=cfg.optInt("floatAlpha",72)/100f;
            String corner=cfg.optString("floatCorner","tr");
            lp.gravity=(corner.endsWith("r")?Gravity.RIGHT:Gravity.LEFT)|(corner.startsWith("t")?Gravity.TOP:Gravity.BOTTOM);
            int size=cfg.optInt("floatSize",32);
            view=new TextView(app);
            view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,size);
            view.setTextColor(Color.parseColor(cfg.optString("floatColor","#ffffff")));
            view.setSingleLine(true);view.setIncludeFontPadding(false);
            view.setTypeface(Typeface.create("sans-serif",Typeface.NORMAL));
            view.setFontFeatureSettings("tnum");
            int shadow=cfg.optInt("floatShadow",87);
            if(shadow>0)view.setShadowLayer(size*.13f,0,1.5f,Color.argb(255*shadow/100,0,0,0));
            view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            view.setPadding(size/3,size/7,size/3,size/7);
            GradientDrawable bg=new GradientDrawable();
            bg.setCornerRadius(size*.38f);
            bg.setColor(Color.argb(cfg.optInt("floatBg",22)*255/100,6,12,16));
            view.setBackground(bg);
            update();
        }catch(RuntimeException e){hide();}
    }
    private void update(){
        if(view==null)return;
        try{
            if(!Settings.canDrawOverlays(app)){hide();return;}
            long now=System.currentTimeMillis();
            boolean seconds=cfg.optBoolean("floatSeconds");
            long period=60000L*cfg.optInt("floatStep",1);
            int[] d=ClockMotion.offset(now/period,cfg.optInt("floatRadius",8));
            lp.x=Math.max(0,cfg.optInt("floatX",48)+d[0]);
            lp.y=Math.max(0,cfg.optInt("floatY",32)+d[1]);
            view.setText(new SimpleDateFormat(seconds?"HH:mm:ss":"HH:mm",Locale.ROOT).format(new Date(now)));
            if(view.isAttachedToWindow())wm.updateViewLayout(view,lp);else wm.addView(view,lp);
            long interval=seconds?1000:60000;
            ui.postDelayed(tick,interval-now%interval+45);
        }catch(RuntimeException e){hide();}
    }
}
