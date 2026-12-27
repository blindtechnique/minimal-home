package tv.minimal.home;

import java.net.*;
import java.net.http.*;


public class ServerTest {
    static final HttpClient client=HttpClient.newHttpClient();
    static String url;
    static HttpResponse<String> send(String path,String token,String origin)throws Exception{
        return client.send(HttpRequest.newBuilder(URI.create(url+path))
            .header("Content-Type","application/json").header("Origin",origin).header("X-Studio",token)
            .POST(HttpRequest.BodyPublishers.ofString("{}")).build(),HttpResponse.BodyHandlers.ofString());
    }
    public static void main(String[] args)throws Exception{
        StudioAuth a=new StudioAuth();
        for(int i=1;i<=5;i++)assert (a.login("one","wrong",0)==null)==(i==5);
        assert a.login("one",a.pin,29999)==null;
        String t=a.login("two",a.pin,1);
        assert a.valid(t);
        for(int i=6;i<=10;i++)assert (a.login("one","wrong",30000)==null)==(i==10);
        assert a.login("one",a.pin,329999)==null;
        assert a.valid(a.login("one",a.pin,330000));
        for(int i=0;i<30;i++)a.login("ip"+i,"wrong",400000);
        assert a.login("two",a.pin,401000)==null && a.valid(t);
        try(StudioServer server=new StudioServer(InetAddress.getByName("127.0.0.1"),0,new byte[0],(path,body)->"{}")){
            server.start();url="http://"+server.host;
            for(String type:new String[]{"","text/plain","application/json"}){
                HttpRequest.Builder req=HttpRequest.newBuilder(URI.create(url+"/login")).header("X-Studio",server.pin);
                if(!type.isEmpty())req.header("Content-Type",type);
                if(!type.equals("application/json"))req.header("Origin",url);
                assert client.send(req.POST(HttpRequest.BodyPublishers.ofString("{}")).build(),
                    HttpResponse.BodyHandlers.ofString()).statusCode()==403;
            }
            assert send("/state",server.pin,url).statusCode()==401;
            assert send("/login",server.pin,"http://example.org").statusCode()==403;
            String token=send("/login",server.pin,url).body().replace("\"","");
            assert token.length()==32;
            for(int i=1;i<=10;i++)assert send("/login","bad",url).statusCode()==(i<5?401:429);
            assert send("/apply",token,url).statusCode()==200;
            for(int i=0;i<20;i++){
                HttpResponse<String> missing=send("/unknown",token,url);
                assert missing.statusCode()==404 && missing.body().equals("{}");
            }
            try(Socket slow=new Socket("127.0.0.1",Integer.parseInt(server.host.split(":")[1]))){
                slow.setSoTimeout(9000);
                assert slow.getInputStream().read()==-1;
            }
            assert server.active();
            server.close();assert !server.active();
        }
        System.out.println("PIN, throttling, session, Origin, HTTP timeout and close OK");
    }
}
