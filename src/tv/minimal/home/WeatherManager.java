package tv.minimal.home;

import java.util.*;
import org.json.*;
import static tv.minimal.home.MainActivity.*;

final class WeatherManager {
    private final MainActivity home;
    WeatherManager(MainActivity home){this.home=home;}

    boolean weatherBusy;
    volatile String error="";
    private String hours,city,sourceName;
    java.time.ZoneId zone(){
        String zone=home.options.optString("zone","device");
        if(zone.equals("city"))zone=home.prefs.getString("cityZone","");
        try{return zone.equals("device")||zone.isEmpty()?java.time.ZoneId.systemDefault():java.time.ZoneId.of(zone);}catch(Exception e){return java.time.ZoneId.systemDefault();}
    }
    final Runnable weatherTick = new Runnable() {
        @Override public void run() {
            if (home.isDestroyed() || weatherBusy) return;
            home.renderWeather();
            long wait = Forecast.delay(home.prefs.getLong("weatherTime",0),System.currentTimeMillis(),home.weatherDelay());
            if (wait > 0 && !(home.options.optString("zone").equals("city")&&home.prefs.getString("cityZone","").isEmpty()&&error.isEmpty())) { home.ui.postDelayed(this,wait); return; }
            weatherBusy = true;
            final JSONObject current=home.options;
            home.weatherIo.execute(() -> {
                hours = "";
                sourceName="";
                city=current.optString("city",CITY);
                String tz=current.optString("zone","device");
                String resolved=home.prefs.getString("cityZone","");
                if(tz.equals("city")&&resolved.isEmpty()){
                    try{
                        String url=String.format(Locale.US,"https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&timezone=auto&current=temperature_2m",current.getDouble("lat"),current.getDouble("lon"));
                        resolved=java.time.ZoneId.of(new JSONObject(home.httpGet(url)).getString("timezone")).getId();
                    }catch(Exception ignored){}
                }
                final String zone=resolved;
                String line = fetchWeather(current);
                String hourly=hours;
                home.ui.post(() -> {
                    if (home.isDestroyed()) return;
                    weatherBusy = false;
                    if(current!=home.options){weatherTick.run();return;}
                    error=line==null?"Источник недоступен":tz.equals("city")&&zone.isEmpty()?"Часовой пояс недоступен, используется время ТВ":"";
                    if(!zone.isEmpty())home.prefs.edit().putString("cityZone",zone).apply();
                    if(line!=null){
                        android.content.SharedPreferences.Editor cache=home.prefs.edit()
                            .putString("weatherSource",sourceName).putString("weather",line)
                            .putLong("weatherTime",System.currentTimeMillis());
                        if(!hourly.isEmpty())cache.putString("hours",hourly);
                        cache.apply();
                    }
                    home.renderWeather();
                    home.ui.postDelayed(this,line == null ? 5 * 60000L : home.weatherDelay());
                });
            });
        }
    };

    void forecast(JSONArray series) {
        StringBuilder result = new StringBuilder();
        try {
            for (int i=0; i<Math.min(series.length(),8); i++) {
                JSONObject row = series.getJSONObject(i);
                long when = java.time.Instant.parse(row.getString("time")).toEpochMilli();
                long temp = Math.round(row.getJSONObject("data").getJSONObject("instant")
                        .getJSONObject("details").getDouble("air_temperature"));
                result.append(when).append(':').append(temp).append(',');
            }
        } catch (Exception ignored) {}
        hours = result.toString();
    }

    String fetchWeather(JSONObject current) {
        double lat=current.optDouble("lat",LAT),lon=current.optDouble("lon",LON);
        String source=current.optString("source","auto");
        if(!source.equals("open"))
        try { // met.no — доступен без ключа и отвечает из России
            JSONArray series = new JSONObject(home.httpGet(String.format(Locale.US,
                    "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=%.4f&lon=%.4f", lat, lon)))
                    .getJSONObject("properties").getJSONArray("timeseries");
            JSONObject now = series.getJSONObject(0).getJSONObject("data");
            double t = now.getJSONObject("instant").getJSONObject("details").getDouble("air_temperature");
            String sym = now.getJSONObject("next_1_hours").getJSONObject("summary").getString("symbol_code");
            forecast(series);sourceName="MET Norway";
            return formatWeather(t, metno(sym));
        } catch (Exception ignored) {
        }
        if(!source.equals("met"))try {
            JSONObject result = new JSONObject(home.httpGet(String.format(Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                    + "&current=temperature_2m,weather_code,is_day&hourly=temperature_2m&forecast_days=2&timeformat=unixtime&timezone=auto",lat,lon)));
            JSONObject c=result.getJSONObject("current");
            JSONObject h=result.optJSONObject("hourly");
            if(h!=null){
                JSONArray times=h.getJSONArray("time"),temps=h.getJSONArray("temperature_2m");
                StringBuilder buf=new StringBuilder();
                for(int i=0;i<times.length();i++)buf.append(times.getLong(i)*1000L).append(':').append(Math.round(temps.getDouble(i))).append(',');
                hours=buf.toString();
            }
            sourceName="Open-Meteo";
            return formatWeather(c.getDouble("temperature_2m"), wmo(c.getInt("weather_code"), c.optInt("is_day", 1) == 1));
        }catch(Exception ignored){}
        if(!source.equals("auto")||lat!=LAT||lon!=LON)return null;
        try { // запасной источник
            JSONObject c = new JSONObject(home.httpGet("https://wttr.in/Moscow,Russia?format=j1"))
                    .getJSONArray("current_condition").getJSONObject(0);
            sourceName="wttr.in";
            return formatWeather(c.getDouble("temp_C"), wwo(c.getInt("weatherCode")));
        } catch (Exception ignored) {
        }
        return null;
    }

    String formatWeather(double t, String[] cond) {
        long r = Math.round(t);
        String temp = (r > 0 ? "+" : "") + r + "°";
        return cond[0] + "  " + temp + "   " + city + (cond[1].isEmpty() ? "" : " · " + cond[1]);
    }

    /** Символы met.no (clearsky_day, lightrain, …) → {значок, описание}. */
    static String[] metno(String s) {
        boolean night = s.endsWith("_night") || s.endsWith("_polartwilight");
        if (s.contains("thunder")) return new String[]{"⛈", "Гроза"};
        if (s.contains("sleet")) return new String[]{"🌨", "Мокрый снег"};
        if (s.contains("snow")) return new String[]{"🌨", "Снег"};
        if (s.contains("rainshowers")) return new String[]{"🌦", "Ливень"};
        if (s.contains("rain")) return new String[]{"🌧", s.startsWith("light") ? "Небольшой дождь" : "Дождь"};
        if (s.startsWith("fog")) return new String[]{"🌫", "Туман"};
        if (s.startsWith("clearsky")) return new String[]{night ? "🌙" : "☀️", "Ясно"};
        if (s.startsWith("fair")) return new String[]{night ? "🌙" : "🌤", "Малооблачно"};
        if (s.startsWith("partlycloudy")) return new String[]{"⛅", "Переменная облачность"};
        if (s.startsWith("cloudy")) return new String[]{"☁️", "Пасмурно"};
        return new String[]{"🌡", ""};
    }

    /** Коды WMO (Open-Meteo) → {значок, описание}. */
    static String[] wmo(int code, boolean day) {
        if (code == 0) return new String[]{day ? "☀️" : "🌙", "Ясно"};
        if (code == 1) return new String[]{day ? "🌤" : "🌙", "Малооблачно"};
        if (code == 2) return new String[]{"⛅", "Переменная облачность"};
        if (code == 3) return new String[]{"☁️", "Пасмурно"};
        if (code == 45 || code == 48) return new String[]{"🌫", "Туман"};
        if (code >= 51 && code <= 57) return new String[]{"🌦", "Морось"};
        if (code >= 61 && code <= 67) return new String[]{"🌧", "Дождь"};
        if (code >= 71 && code <= 77) return new String[]{"🌨", "Снег"};
        if (code >= 80 && code <= 82) return new String[]{"🌧", "Ливень"};
        if (code == 85 || code == 86) return new String[]{"🌨", "Снегопад"};
        if (code >= 95) return new String[]{"⛈", "Гроза"};
        return new String[]{"🌡", ""};
    }

    /** Коды WWO (wttr.in) → {значок, описание}. */
    static String[] wwo(int c) {
        if (c == 113) return new String[]{"☀️", "Ясно"};
        if (c == 116) return new String[]{"⛅", "Переменная облачность"};
        if (c == 119 || c == 122) return new String[]{"☁️", "Пасмурно"};
        if (c == 143 || c == 248 || c == 260) return new String[]{"🌫", "Туман"};
        if (c == 200 || (c >= 386 && c <= 395)) return new String[]{"⛈", "Гроза"};
        if (c == 179 || c == 227 || c == 230 || (c >= 320 && c <= 338) || (c >= 362 && c <= 377))
            return new String[]{"🌨", "Снег"};
        return new String[]{"🌧", "Дождь"};
    }

}
