package tv.minimal.home;

import android.accessibilityservice.AccessibilityService;
import android.content.*;
import android.view.KeyEvent;
import android.os.*;
import org.json.*;
import java.util.*;

public final class RemoteService extends AccessibilityService implements SharedPreferences.OnSharedPreferenceChangeListener {
    static volatile boolean connected;
    static volatile String lastButton="Нет данных";
    static volatile String lastResult="Нет данных";
    static Runnable cancelLaunch;
    private SharedPreferences prefs;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private boolean blockAll;
    private JSONObject bindings=new JSONObject();
    private final Map<Integer,Press> active=new HashMap<>();
    private final Map<Integer,Runnable> taps=new HashMap<>();
    static final class Press { boolean held; Runnable hold; }

    @Override protected void onServiceConnected(){
        prefs=getSharedPreferences("home",MODE_PRIVATE);
        prefs.registerOnSharedPreferenceChangeListener(this);
        onSharedPreferenceChanged(prefs,"studio");connected=true;
    }
    @Override public void onSharedPreferenceChanged(SharedPreferences p,String key){
        if(!"studio".equals(key))return;
        blockAll=false;
        try{
            JSONObject cfg=new JSONObject(p.getString("studio","{}"));
            bindings=cfg.optJSONObject("keys");
            blockAll=cfg.optBoolean("blockAll",false);
        }
        catch(Exception ignored){bindings=null;}
        reset();
    }
    @Override public void onAccessibilityEvent(android.view.accessibility.AccessibilityEvent e){}
    void reset(){ui.removeCallbacksAndMessages(null);active.clear();taps.clear();}
    @Override public void onInterrupt(){reset();}
    @Override public void onDestroy(){
        connected=false;lastButton="Нет данных";
        if(prefs!=null)prefs.unregisterOnSharedPreferenceChangeListener(this);
        reset();super.onDestroy();
    }
    @Override protected boolean onKeyEvent(KeyEvent e){
        int k=e.getKeyCode();
        if(!TclRemote.allowed(k))return false;
        if(e.getAction()==KeyEvent.ACTION_DOWN)lastButton=TclRemote.buttonName(k)+" · "+k+" (проверка устройства)";
        android.view.InputDevice dev=e.getDevice();
        if(dev==null||!TclRemote.match(k,e.getScanCode(),dev.getName()))return false;
        if(e.getAction()==KeyEvent.ACTION_DOWN)
            lastButton=TclRemote.buttonName(k)+" · "+k;
        if(e.getAction()==KeyEvent.ACTION_DOWN){
            if(cancelLaunch!=null)cancelLaunch.run();
            lastResult=blockAll?"Заблокировано":"Штатное действие";
        }
        if(blockAll)return true;
        if(bindings==null)return false;
        JSONArray a=bindings.optJSONArray(Integer.toString(k));
        if(a==null||a.optString(0).isEmpty())return false;
        if(e.getAction()==KeyEvent.ACTION_DOWN){
            if(e.getRepeatCount()!=0||active.containsKey(k))return true;
            Press p=new Press();active.put(k,p);
            p.hold=()->{p.held=true;perform("Удержание",a.optString(2));};
            if(!a.optString(2).isEmpty())ui.postDelayed(p.hold,600);
            return true;
        }
        if(e.getAction()!=KeyEvent.ACTION_UP)return false;
        Press p=active.remove(k);
        if(p==null)return false;
        ui.removeCallbacks(p.hold);
        if(e.isCanceled()||p.held)return true;
        Runnable pending=taps.remove(k);
        if(pending!=null){ui.removeCallbacks(pending);perform("Двойное",a.optString(1));}
        else if(a.optString(1).isEmpty())perform("Короткое",a.optString(0));
        else{
            Runnable single=()->{taps.remove(k);perform("Короткое",a.optString(0));};
            taps.put(k,single);ui.postDelayed(single,320);
        }
        return true;
    }
    void perform(String gesture,String id){
        if(id.isEmpty()||id.equals("block")){lastResult=gesture+" · заблокировано";return;}
        ui.post(()->{
            try{
                if(id.equals("home")){lastResult=gesture+" · "+(performGlobalAction(GLOBAL_ACTION_HOME)?"Домой":"Не удалось открыть Домой");return;}
                Intent launch=getPackageManager().getLeanbackLaunchIntentForPackage(id);
                if(launch==null)launch=getPackageManager().getLaunchIntentForPackage(id);
                if(launch==null)throw new ActivityNotFoundException();
                startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                lastResult=gesture+" · запрошен запуск "+id;
                prefs.edit().putString("recent",Rules.history(prefs.getString("recent",""),id)).apply();
            }catch(RuntimeException err){
                lastResult=gesture+" · ошибка запуска "+id;
                android.widget.Toast.makeText(this,"Приложение недоступно",android.widget.Toast.LENGTH_SHORT).show();
            }
        });
    }
}
