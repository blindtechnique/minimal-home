package tv.minimal.home;

import android.app.*;
import android.content.Intent;
import android.os.*;
import java.io.*;
import java.lang.ref.WeakReference;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

// Only compiled into the disposable emulator build.
public final class StudioProbe extends Instrumentation {
    private MainActivity home;
    @Override public void onCreate(Bundle args){start();}

    private String post(StudioServer server,String route,String auth,String body)throws Exception{
        byte[] bytes=body.getBytes("UTF-8");
        try(Socket s=new Socket()){
            s.connect(new InetSocketAddress(server.host.split(":")[0],8787),3000);
            s.setSoTimeout(15000);
            String headers="POST "+route+" HTTP/1.1\r\nHost: "+server.host+
                "\r\nOrigin: http://"+server.host+"\r\nContent-Type: application/json\r\nX-Studio: "+
                auth+"\r\nContent-Length: "+bytes.length+"\r\n\r\n";
            s.getOutputStream().write(headers.getBytes("UTF-8"));
            s.getOutputStream().write(bytes);
            BufferedReader r=new BufferedReader(new InputStreamReader(s.getInputStream(),"UTF-8"));
            String status=r.readLine();
            if(status.contains(" 409 "))return "conflict";
            if(!status.contains(" 200 "))throw new IOException(status+" "+route);
            while(!r.readLine().isEmpty()){}
            return r.readLine();
        }
    }

    private String login(StudioServer server)throws Exception{
        return (String)new JSONTokener(post(server,"/login",server.pin,"{}")).nextValue();
    }

    private void race(StudioServer server,String token,JSONObject state)throws Exception{
        String other=login(server);
        String payload=new JSONObject().put("revision",state.getInt("revision"))
            .put("config",state.getJSONObject("config")).toString();
        FutureTask<String> first=new FutureTask<>(()->post(server,"/apply",token,payload));
        new Thread(first).start();
        String second=post(server,"/apply",other,payload);
        if(first.get().equals("conflict")==second.equals("conflict"))throw new AssertionError("revision");
    }

    private WeakReference<StudioServer> cycle(int i)throws Exception{
        waitForIdleSync();
        runOnMainSync(home::studioDialog);
        StudioServer server=home.studio;
        if(server==null)throw new AssertionError("studio start cycle "+i+", appsReady="+home.appsReady+", visible="+home.visible);
        String token=login(server);
        JSONObject state=new JSONObject(post(server,"/state",token,"{}"));
        Iterator<String> apps=state.getJSONObject("apps").keys();
        for(int n=0;n<3 && apps.hasNext();n++){
            String body=new JSONObject().put("id",apps.next()).put("revision",state.getInt("revision")).toString();
            post(server,"/preview",token,body);
        }
        if(i==0)race(server,token,state);
        waitForIdleSync();
        if(home.previews.cachedBytes()==0)throw new AssertionError("empty preview cache");
        runOnMainSync(home::stopStudio);
        if(home.studio!=null||server.active()||home.previews.cachedBytes()!=0)
            throw new AssertionError("session retained");
        return new WeakReference<>(server);
    }

    @Override public void onStart(){
        Bundle result=new Bundle();
        try{
            home=(MainActivity)startActivitySync(new Intent(getTargetContext(),MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            for(int i=0;i<100&&!home.onUi(()->home.appsReady);i++)Thread.sleep(100);
            List<WeakReference<StudioServer>> refs=new ArrayList<>();
            long before=Debug.getPss();
            for(int i=0;i<10;i++){
                refs.add(cycle(i));
                Thread.sleep(150);
            }
            WeakReference<Object> control=new WeakReference<>(new Object());
            int live=10;
            for(int i=0;i<12&&live>0;i++){
                waitForIdleSync();
                // Android can defer explicit GC until a finalization request.
                System.gc();System.runFinalization();System.gc();Thread.sleep(300);
                live=0;
                for(WeakReference<?> r:refs)if(r.get()!=null)live++;
            }
            if(control.get()!=null)throw new AssertionError("GC did not clear reference control");
            if(live!=0)throw new AssertionError("reachable sessions: "+live);
            result.putString("studio","PASS cycles=10 retained=0 PSS_KiB="+before+"->"+Debug.getPss());
            finish(Activity.RESULT_OK,result);
        }catch(Throwable failure){
            result.putString("studio",android.util.Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED,result);
        }
    }
}
