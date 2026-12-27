package tv.minimal.home;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.*;
import android.net.Uri;
import android.provider.Settings;
import java.io.*;
import java.util.Arrays;

final class Updater {
    private final MainActivity home;
    private AlertDialog dialog;
    private volatile int generation;

    Updater(MainActivity home){this.home=home;}

    void cancel(){
        generation++;
        if(dialog!=null) dialog.dismiss();
        dialog=null;
    }

    private AlertDialog.Builder panel(String text){
        return new AlertDialog.Builder(home).setTitle("Обновление Minimal Home")
            .setMessage(text).setNegativeButton("Закрыть",null);
    }

    void check(){run(null);}
    void cleanup(){
        File[] files=home.getCacheDir().listFiles();
        if(files==null)return;
        long age=System.currentTimeMillis()-86400000L;
        for(File f:files){
            if(f.getName().startsWith("update-")&&f.getName().endsWith(".apk")&&f.lastModified()<age)f.delete();
        }
        File apk=UpdateProvider.file(home);
        if(!apk.isFile())return;
        try{
            PackageManager pm=home.getPackageManager();
            PackageInfo cached=pm.getPackageArchiveInfo(apk.getAbsolutePath(),0);
            if(cached==null||apk.lastModified()<age||
                cached.getLongVersionCode()<=pm.getPackageInfo(home.getPackageName(),0).getLongVersionCode())apk.delete();
        }catch(Exception ignored){}
    }

    private void run(Release selected){
        cancel();
        int id=generation;
        dialog=panel(selected==null?"Проверяем GitHub…":"Загрузка и проверка версии "+selected.version+"…")
            .setNegativeButton("Отмена",(d,k)->cancel()).setOnCancelListener(d->cancel()).show();
        home.downloads.execute(()->{
            try{
                PackageManager pm=home.getPackageManager();
                PackageInfo local=pm.getPackageInfo(home.getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES);
                if(selected==null){
                    Release release=new Release(home.httpGet(Release.API));
                    String current=local.versionName.replace("-studio","");
                    home.prefs.edit().putString("lastRelease",release.version+" · "+
                        new java.text.SimpleDateFormat("dd.MM HH:mm",java.util.Locale.ROOT).format(new java.util.Date())).apply();
                    boolean newer=release.newer(current);
                    finish(id,()->{
                        if(!newer){
                            dialog=panel("Установлена версия "+current+". Более новых стабильных выпусков на GitHub нет.").show();
                            return;
                        }
                        dialog=panel("Установлена "+current+". Доступна "+release.version+" ("+((release.size+1023)/1024)+" КБ). Установку нужно подтвердить в Android.\n\n"+release.notes+
                            "\n\nПеред обновлением можно сохранить настройки через веб-панель → Копии → Скачать JSON.")
                            .setNeutralButton("Веб-доступ",(d,k)->home.studioDialog())
                            .setPositiveButton("Скачать",(d,k)->prepare(release)).show();
                    });
                    return;
                }
                if(home.getCacheDir().getUsableSpace()<selected.size*3L+4L*1024*1024){
                    finish(id,()->dialog=panel("Недостаточно места для загрузки. Освободите память и повторите проверку.").show());
                    return;
                }
                byte[] bytes=home.download(selected.url,-1);
                if(id!=generation)return;
                if(!selected.matches(bytes))throw new SecurityException();
                File target=UpdateProvider.file(home);
                File tmp=File.createTempFile("update-", ".apk",home.getCacheDir());
                try{
                    try(FileOutputStream out=new FileOutputStream(tmp)){out.write(bytes);}
                    PackageInfo apk=pm.getPackageArchiveInfo(tmp.getAbsolutePath(),PackageManager.GET_SIGNING_CERTIFICATES);
                    if(apk!=null && apk.applicationInfo!=null && apk.applicationInfo.minSdkVersion>android.os.Build.VERSION.SDK_INT){
                        finish(id,()->dialog=panel("Для этой версии нужен более новый Android. Обновление отменено.").show());
                        return;
                    }
                    if(apk==null || apk.applicationInfo==null || !local.packageName.equals(apk.packageName)
                        || apk.getLongVersionCode()<=local.getLongVersionCode()
                        || !(selected.version+"-studio").equals(apk.versionName)
                        || apk.signingInfo==null || local.signingInfo==null
                        || !Arrays.equals(local.signingInfo.getApkContentsSigners(),apk.signingInfo.getApkContentsSigners()))
                        throw new SecurityException();
                    if(id!=generation)return;
                    if(!tmp.renameTo(target))throw new IOException();
                }finally{tmp.delete();}
                finish(id,()->{
                    try{
                        home.startActivity(new Intent(Intent.ACTION_VIEW)
                            .setDataAndType(UpdateProvider.URI,UpdateProvider.MIME)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                    }catch(RuntimeException e){manual();}
                });
            }catch(SecurityException e){
                finish(id,()->dialog=panel("Файл, версия или подпись не совпадают. Установка отменена.").show());
            }catch(Exception e){
                finish(id,()->dialog=panel("Не удалось получить или проверить выпуск GitHub. Проверьте сеть и повторите загрузку.").setPositiveButton("Повторить",(d,k)->check()).show());
            }
        });
    }

    private void finish(int id,Runnable action){
        home.ui.post(()->{
            if(id!=generation || !home.visible || home.isDestroyed() || home.isFinishing())return;
            dialog.dismiss();
            dialog=null;
            action.run();
        });
    }

    private void prepare(Release release){
        if(home.getPackageManager().canRequestPackageInstalls()){run(release);return;}
        dialog=panel("Разрешите установку из Minimal Home в Android, затем снова выберите «Проверить обновления». После установки разрешение можно отозвать.")
            .setPositiveButton("Настройки",(d,k)->{
                try{
                    home.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:"+home.getPackageName())));
                }catch(RuntimeException e){manual();}
            }).show();
    }

    private void manual(){
        dialog=panel("Системный установщик недоступен. Скачайте MinimalHome.apk из github.com/"+Release.REPO+"/releases/latest и откройте его через файловый менеджер.").show();
    }
}
