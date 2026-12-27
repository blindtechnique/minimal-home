package tv.minimal.home;

import android.view.View;
import java.util.*;
import org.json.*;
import static tv.minimal.home.MainActivity.*;

final class LaunchController {
    private final MainActivity home;
    LaunchController(MainActivity home){this.home=home;}

    void cancelAuto(){home.ui.removeCallbacks(autoRun);}
    private String pendingApp="";
    final Runnable autoRun=this::fire;
    private void fire(){
        if(!home.visible||!home.hasWindowFocus()||home.studio!=null||home.overlay.getVisibility()==View.VISIBLE)return;
        AppEntry e=home.apps.get(pendingApp);
        if(e!=null)home.launch(e);
    }
    void scheduleAuto(String key){
        cancelAuto();
        String last=home.prefs.getString("recent","").split(",")[0];
        pendingApp=Rules.target(home.options.optString(key),last,home.apps.keySet());
        if(!pendingApp.isEmpty()){
            home.toast("Через 4 секунды откроется "+home.appName(home.apps.get(pendingApp))+". Любая кнопка отменяет запуск");
            home.ui.postDelayed(autoRun,4000);
        }
    }
    void checkBoot(){
        int now=android.provider.Settings.Global.getInt(home.getContentResolver(),"boot_count",-1);
        int last=home.prefs.getInt("bootSeen",-1);
        if(now>=0)home.prefs.edit().putInt("bootSeen",now).apply();
        if(!home.interactedBeforeLoad&&Rules.newBoot(now,last))scheduleAuto("boot");
    }
}
