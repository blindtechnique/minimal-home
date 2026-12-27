package tv.minimal.home;

import java.security.SecureRandom;
import java.util.*;


// Per-session bounded tables. A valid bearer token never consumes the PIN budget.
final class StudioAuth {
    private static final class Attempts { int count; long until; }
    private final Map<String,Attempts> attempts=new LinkedHashMap<>();
    private final Set<String> tokens=new HashSet<>();
    private final SecureRandom rng=new SecureRandom();
    final String pin=String.format(Locale.ROOT,"%06d",rng.nextInt(1000000));
    private long window;
    private int total;

    synchronized boolean valid(String token){return tokens.contains(token);}
    synchronized String login(String ip,String code,long now){
        if(now-window>=60000){window=now;total=0;}
        Attempts a=attempts.get(ip);
        if(total>=30 || tokens.size()>=64 || (a!=null && now<a.until))return null;
        if(!pin.equals(code)){
            total++;
            if(a==null){
                if(attempts.size()>=128)attempts.remove(attempts.keySet().iterator().next());
                attempts.put(ip,a=new Attempts());
            }
            if(++a.count>=10)a.until=now+300000;
            else if(a.count==5)a.until=now+30000;
            return now<a.until?null:"";
        }
        attempts.remove(ip);
        byte[] key=new byte[24];rng.nextBytes(key);
        String token=Base64.getUrlEncoder().withoutPadding().encodeToString(key);
        tokens.add(token);
        return token;
    }
}
