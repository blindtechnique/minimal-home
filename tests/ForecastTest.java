package tv.minimal.home;
import java.time.Instant;
public class ForecastTest {
    public static void main(String[] args) {
        long now = Instant.parse("2026-10-31T17:05:00Z").toEpochMilli();
        long hour=3600000L;
        String s="bad,12:abc,";
        for(int i=0;i<7;i++) s+=(now-300000+i*hour)+":"+(3-i)+",";
        String lines=Forecast.format(s,now,java.time.ZoneId.of("Europe/Moscow"));
        assert Forecast.format(s,now,java.time.ZoneOffset.UTC).startsWith("18:00");
        assert lines.startsWith("21:00   22:00   23:00   00:00\n") : lines;
        assert lines.contains("+2°") && lines.contains("-1°") && !lines.contains("+0°");
        assert Forecast.format(s,now+8*hour,java.time.ZoneOffset.UTC).isEmpty();
        assert Forecast.format("broken",now,java.time.ZoneOffset.UTC).isEmpty();
        assert Forecast.delay(0,now,hour)==0;
        assert Forecast.delay(now-hour,now,hour)==0;
        assert Forecast.delay(now+hour,now,hour)==0;
        assert Forecast.delay(now-hour/4,now,hour/2)==hour/4;
        System.out.println("Forecast tests passed");
    }
}
