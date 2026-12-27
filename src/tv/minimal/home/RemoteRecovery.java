package tv.minimal.home;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import org.json.JSONObject;

/** One foreground check per package update, without a background service. */
final class RemoteRecovery implements Runnable {
    private final MainActivity home;
    private static final String CHECKED="remoteCheckedUpdate";
    private long update;
    private boolean retry, deferred;

    void available(){
        if(!deferred)return;
        deferred=false;
        home.ui.postDelayed(this,250);
    }
    private AlertDialog prompt;

    RemoteRecovery(MainActivity home){this.home=home;}

    private boolean assigned(){
        if(home.options.optBoolean("blockAll"))return true;
        JSONObject keys=home.options.optJSONObject("keys");
        if(keys!=null)for(String code:TclRemote.BUTTONS)
            if(keys.optJSONArray(code)!=null&&!keys.optJSONArray(code).optString(0).isEmpty())return true;
        return false;
    }

    void resume(){
        home.ui.removeCallbacks(this);
        if(!assigned())return;
        try{
            android.content.pm.PackageInfo info=home.getPackageManager().getPackageInfo(home.getPackageName(),0);
            if(!Rules.checkRemoteAfterUpdate(info.firstInstallTime,info.lastUpdateTime,
                    home.prefs.getLong(CHECKED,0),true))return;
            update=info.lastUpdateTime;
            retry=false;
            home.ui.postDelayed(this,2500);
        }catch(android.content.pm.PackageManager.NameNotFoundException ignored){}
    }

    void pause(){
        deferred=false;
        home.ui.removeCallbacks(this);
        if(prompt!=null){prompt.dismiss();prompt=null;}
    }

    private void done(){home.prefs.edit().putLong(CHECKED,update).apply();}

    @Override public void run(){
        if(!home.visible||home.isFinishing()||home.isDestroyed())return;
        if(!assigned()||RemoteService.connected){done();return;}
        if(!home.hasWindowFocus()||home.studio!=null||home.overlay.getVisibility()==android.view.View.VISIBLE){
            deferred=true;
            return;
        }
        if(!retry){retry=true;home.ui.postDelayed(this,2500);return;}
        prompt=new AlertDialog.Builder(home).setTitle("Проверьте кнопки пульта")
            .setMessage("После обновления служба кнопок не подключена. Назначения сохранены. Включите «Minimal Home · Кнопки пульта» в специальных возможностях. Если Android блокирует включение, откройте «О приложении» и разрешите доступ к ограниченным настройкам, если такой пункт есть.")
            .setPositiveButton("Спец. возможности",(d,k)->open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
            .setNeutralButton("О приложении",(d,k)->open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:"+home.getPackageName()))))
            .setNegativeButton("Пропустить",(d,k)->done())
            .setOnCancelListener(d->done()).show();
    }

    private void open(Intent intent){
        try{home.startActivity(intent);}
        catch(RuntimeException e){home.toast("Откройте настройки приложения в меню Android TV");}
    }
}
