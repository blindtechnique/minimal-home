package tv.minimal.home;

import android.os.*;
import java.io.File;
import java.util.Locale;
import org.json.JSONObject;

final class Diagnostics {
    static JSONObject read(MainActivity home,StudioServer session)throws Exception{
        long start=SystemClock.elapsedRealtime(),cpu=android.os.Process.getElapsedCpuTime();
        JSONObject d=home.onUi(()->{
            if(home.studio!=session)throw new IllegalStateException();
            return home.snapshot().getJSONObject("diag")
                .put("Часы",home.floating.shown()?"Видны":home.options.optBoolean("floatOn")?"На главном экране скрыты":"Отключены")
                .put("Кеш плиток",home.art.bytes()/1024+" КиБ")
                .put("Действие пульта",RemoteService.lastResult)
                .put("Часовой пояс прогноза",home.weather.zone().getId());
        });
        long walls=0,photos=0;
        File[] files=home.walls.wallDir().listFiles();
        if(files!=null)for(File f:files)if(f.getName().endsWith(".jpg"))walls+=f.length();
        files=home.getFilesDir().listFiles();
        if(files!=null)for(File f:files)if(f.getName().startsWith("studio-"))photos+=f.length();
        d.put("Кеш Bing",walls/1024+" КБ").put("Пользовательские фото и баннеры",photos/1024+" КБ")
         .put("Настройки",home.prefs.getString("studio","{}").getBytes("UTF-8").length+" байт")
         .put("Источник погоды",home.prefs.getString("weatherSource","Нет данных"))
         .put("Последняя ошибка погоды",home.weather.error.isEmpty()?"Нет":home.weather.error)
         .put("Память процесса",Debug.getPss()/1024+" МБ PSS")
         .put("Последний выпуск GitHub",home.prefs.getString("lastRelease","Проверка не выполнялась"))
         .put("Соединений HTTP с учётом этого запроса",session.requests())
         .put("До закрытия доступа",session.secondsLeft()+" с");
        Thread.sleep(800);
        double load=100.0*(android.os.Process.getElapsedCpuTime()-cpu)/Math.max(1,SystemClock.elapsedRealtime()-start);
        return d.put("CPU процесса · одно ядро",String.format(Locale.ROOT,"%.1f %%",load));
    }
}
