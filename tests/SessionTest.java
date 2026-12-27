package tv.minimal.home;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.json.*;

public final class SessionTest {
    static final InetAddress LOOP=InetAddress.getLoopbackAddress();
    static final byte[] PAGE=new byte[0];

    static Socket socket(StudioServer server)throws IOException{
        Socket s=new Socket();
        s.connect(new InetSocketAddress(LOOP,Integer.parseInt(server.host.substring(server.host.lastIndexOf(':')+1))),1000);
        s.setSoTimeout(4000);
        return s;
    }

    static void write(Socket s,StudioServer server,String method,String path,String key,String headers,String data)throws IOException{
        String raw=method+" "+path+" HTTP/1.1\r\nHost: "+server.host+"\r\nOrigin: http://"+server.host+
            "\r\nContent-Type: application/json\r\nX-Studio: "+key+"\r\n"+headers+"\r\n"+data;
        s.getOutputStream().write(raw.getBytes(StandardCharsets.UTF_8));
    }

    static String exchange(StudioServer server,String method,String path,String key,String headers,String data)throws Exception{
        try(Socket s=socket(server)){
            write(s,server,method,path,key,headers,data);
            return new String(s.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
        }
    }

    static int status(String response){
        return Integer.parseInt(response.split(" ",3)[1]);
    }

    static String login(StudioServer s)throws Exception{
        String response=exchange(s,"POST","/login",s.pin,"Content-Length: 2\r\n","{}");
        assert status(response)==200;
        return response.split("\r\n\r\n")[1].replace("\"","");
    }

    static int apply(StudioServer s,String token,String json)throws Exception{
        return status(exchange(s,"POST","/apply",token,"Content-Length: "+json.getBytes(StandardCharsets.UTF_8).length+"\r\n",json));
    }

    public static void main(String[] args)throws Exception{
        AtomicInteger calls=new AtomicInteger();
        String old;
        try(StudioServer s=new StudioServer(LOOP,0,PAGE,(p,b)->{calls.incrementAndGet();return "{}";})){
            s.start();old=login(s);
            for(String method:new String[]{"GET","PUT","DELETE","PATCH","HEAD","OPTIONS"})
                for(String path:new String[]{"/login","/state","/apply","/preview","/diagnostics"})
                    assert status(exchange(s,method,path,path.equals("/login")?s.pin:old,"Content-Length: 0\r\n",""))==405;
            assert exchange(s,"POST","/",old,"Content-Length: 0\r\n","").contains("Allow: GET\r\n");
            assert exchange(s,"GET","/apply",old,"","").contains("Allow: POST\r\n");
            assert status(exchange(s,"GET","/missing",old,"",""))==404;
            String[] invalid={"","Content-Length: 2500001\r\n","Content-Length: -1\r\n",
                "Content-Length: 0\r\ncontent-length: 0\r\n","Content-Length: 0\r\nOrigin: http://"+s.host+"\r\n",
                "Content-Length: 0\r\nTransfer-Encoding: chunked\r\n","Content-Length: 999999999999\r\n"};
            int[] codes={411,413,400,400,400,400,413};
            for(int i=0;i<codes.length;i++)assert status(exchange(s,"POST","/apply",old,invalid[i],""))==codes[i];
            try(Socket partial=socket(s)){
                write(partial,s,"POST","/apply",old,"Content-Length: 400\r\n","{\"revision\":");
                partial.shutdownOutput();
                assert partial.getInputStream().read()==-1;
            }
            assert calls.get()==0;
            assert apply(s,old,"{}")==200 && calls.get()==1;
        }
        try(StudioServer s=new StudioServer(LOOP,0,PAGE,(p,b)->"{}",200)){
            s.start();assert apply(s,old,"{}")==401;
            Thread.sleep(350);assert !s.active();
            try{assert apply(s,old,"{}")==403;}catch(IOException closed){}
        }
        CountDownLatch occupied=new CountDownLatch(3),release=new CountDownLatch(1);
        ExecutorService workers=Executors.newFixedThreadPool(3);
        try(StudioServer s=new StudioServer(LOOP,0,PAGE,(p,b)->{
            occupied.countDown();
            if(!release.await(6,TimeUnit.SECONDS))throw new IOException();
            return "{}";
        })){
            s.start();String token=login(s);
            java.util.List<Future<Integer>> pending=new java.util.ArrayList<>();
            for(int i=0;i<3;i++)pending.add(workers.submit(()->apply(s,token,"{}")));
            assert occupied.await(3,TimeUnit.SECONDS);
            try(Socket fourth=socket(s)){
                try{assert fourth.getInputStream().read()==-1;}catch(SocketException reset){}
            }finally{release.countDown();}
            for(Future<Integer> f:pending)assert f.get()==200;
            assert apply(s,token,"{}")==200;
        }finally{release.countDown();workers.shutdownNow();}
        int port=0;
        for(int i=0;i<10;i++){
            try(StudioServer server=new StudioServer(LOOP,port,PAGE,(p,b)->"{}")){
                server.start();
                port=Integer.parseInt(server.host.substring(server.host.lastIndexOf(':')+1));
                assert apply(server,login(server),"{}")==200;
            }
        }
        lostReply();
        race();
        System.out.println("HTTP boundaries, interrupted body, expiry, pool recovery and revision race OK");
    }

    static void lostReply()throws Exception{
        CountDownLatch committed=new CountDownLatch(1),disconnected=new CountDownLatch(1);
        Loopback.current=StudioOptions.defaults();Loopback.revision=0;
        try(StudioServer s=new StudioServer(LOOP,0,PAGE,(p,b)->{
            String result=Loopback.request(p,b);
            committed.countDown();
            if(!disconnected.await(3,TimeUnit.SECONDS))throw new IOException();
            return result;
        })){
            s.start();String token=login(s);
            String payload=new JSONObject().put("revision",0).put("config",Loopback.current).toString();
            try(Socket client=socket(s)){
                write(client,s,"POST","/apply",token,"Content-Length: "+payload.getBytes(StandardCharsets.UTF_8).length+"\r\n",payload);
                assert committed.await(3,TimeUnit.SECONDS);
            }finally{disconnected.countDown();}
            assert apply(s,token,payload)==409;
            assert Loopback.revision==1;
        }
    }

    static void race()throws Exception{
        Loopback.current=StudioOptions.defaults();Loopback.revision=0;
        CyclicBarrier barrier=new CyclicBarrier(2);
        try(StudioServer s=new StudioServer(LOOP,0,PAGE,(p,b)->{
            barrier.await(4,TimeUnit.SECONDS);
            return Loopback.request(p,b);
        })){
            s.start();
            String first=login(s),second=login(s);
            String body=new JSONObject().put("revision",0).put("config",Loopback.current).toString();
            FutureTask<Integer> other=new FutureTask<>(()->apply(s,first,body));
            new Thread(other).start();
            int a=apply(s,second,body),b=other.get();
            assert ((a==409&&b==200)||(b==409&&a==200))&&Loopback.revision==1;
        }
    }
}
