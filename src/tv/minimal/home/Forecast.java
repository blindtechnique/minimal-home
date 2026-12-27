package tv.minimal.home;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

final class Forecast {
    static long delay(long last, long now, long interval) {
        if (last <= 0 || now < last) return 0;
        return Math.max(0,interval-(now-last));
    }

    static String format(String data, long now) {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
                .withZone(ZoneId.of("Europe/Moscow"));
        StringBuilder times = new StringBuilder(), temps = new StringBuilder();
        int n = 0;
        for (String item : data.split(",")) {
            String[] parts = item.split(":");
            if (parts.length != 2) continue;
            try {
                long t = Long.parseLong(parts[0]);
                if (t <= now || t > now+4*3600000L) continue;
                int temp = Integer.parseInt(parts[1]);
                if (n > 0) { times.append("   "); temps.append("   "); }
                times.append(fmt.format(Instant.ofEpochMilli(t)));
                temps.append(String.format(Locale.ROOT,"%-5s",(temp>0?"+":"")+temp+"°"));
                if (++n == 4) break;
            } catch (NumberFormatException ignored) {}
        }
        return n == 0 ? "" : times+"\n"+temps;
    }
}
