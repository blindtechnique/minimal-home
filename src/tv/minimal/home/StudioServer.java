package tv.minimal.home;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

import java.util.*;
import java.util.concurrent.*;


/** Short-lived, LAN-only session. No static file paths, cookies or command execution. */
final class StudioServer implements Closeable {
    interface Handler { String run(String path,String body) throws Exception; }
    private final ServerSocket listener;
    private volatile Handler handler;
    private volatile byte[] page;
    private final Set<Socket> clients=Collections.synchronizedSet(new HashSet<>());
    private final ThreadPoolExecutor pool=new ThreadPoolExecutor(0,3,10,TimeUnit.SECONDS,new SynchronousQueue<>());
    private final StudioAuth auth=new StudioAuth();
    private final long until;
    final String host;
    final String pin=auth.pin;
    String displayPin(){return pin.substring(0,3)+" "+pin.substring(3);}
    StudioServer(InetAddress addr,int port,byte[] html,Handler api) throws IOException {
        this(addr,port,html,api,TimeUnit.MINUTES.toMillis(15));
    }
    StudioServer(InetAddress addr,int port,byte[] html,Handler api,long durationMs) throws IOException {
        until=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(durationMs);
        if(!addr.isSiteLocalAddress() && !addr.isLoopbackAddress()) throw new IOException("LAN only");
        listener=new ServerSocket();
        try{
            listener.setReuseAddress(true);
            listener.bind(new InetSocketAddress(addr,port),4);
            listener.setSoTimeout((int)Math.min(1000,Math.max(1,durationMs)));
        }catch(IOException failure){
            listener.close();
            throw failure;
        }
        host=addr.getHostAddress()+":"+listener.getLocalPort();
        page=html;
        handler=api;
    }
    boolean active(){return !listener.isClosed() && System.nanoTime()<until;}
    long secondsLeft(){return Math.max(0,(until-System.nanoTime())/1000000000L);}
    int requests(){return clients.size();}
    void start(){
        new Thread(()->{
            try {
                while(active()){
                    try {
                        Socket s=listener.accept();
                        clients.add(s);
                        try { pool.execute(()->serve(s)); }
                        catch(RejectedExecutionException e){clients.remove(s);s.close();}
                    } catch(SocketTimeoutException ignored){}
                }
            } catch(IOException ignored){} finally{close();}
        },"Studio LAN").start();
    }
    public void close(){
        // Release session data even if the network stack retains a closing worker.
        handler=null;
        page=null;
        try{listener.close();}catch(IOException ignored){}
        synchronized(clients){for(Socket s:clients)try{s.close();}catch(IOException ignored){}}
        pool.shutdownNow();
    }
    static String line(InputStream in)throws IOException{
        StringBuilder b=new StringBuilder();
        while(b.length()<4096){
            int c=in.read();
            if(c<0) throw new EOFException();
            if(c==10) return b.toString().trim();
            b.append((char)c);
        }
        throw new IOException("line");
    }
    static void send(Socket s,int code,String type,byte[] data)throws IOException{
        send(s,code,type,data,null);
    }
    static void send(Socket s,int code,String type,byte[] data,String allow)throws IOException{
        OutputStream out=s.getOutputStream();
        String h="HTTP/1.1 "+code+(code==200?" OK":" Error")+"\r\nConnection: close\r\nCache-Control: no-store\r\n"+
            (allow!=null?"Allow: "+allow+"\r\n":"")+
            "X-Frame-Options: DENY\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\n"+
            "Content-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data: blob:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'\r\n"+
            "Content-Type: "+type+"; charset=utf-8\r\nContent-Length: "+data.length+"\r\n\r\n";
        out.write(h.getBytes(StandardCharsets.US_ASCII));out.write(data);out.flush();
    }
    static void error(Socket s,int status)throws IOException{send(s,status,"application/json","{}".getBytes(StandardCharsets.UTF_8));}
    void serve(Socket s){
        try(Socket client=s){
            client.setSoTimeout(5500);
            InputStream in=new BufferedInputStream(client.getInputStream());
            String[] first=line(in).split(" ");
            if(first.length!=3){error(s,400);return;}
            Map<String,String> headers=new HashMap<>();
            for(int i=0;;i++){
                String h=line(in); if(h.isEmpty())break;
                int k=h.indexOf(':');
                if(i>=48||k<1||!h.substring(0,k).equals(h.substring(0,k).trim())||
                    headers.put(h.substring(0,k).toLowerCase(Locale.ROOT),h.substring(k+1).trim())!=null){
                    error(s,400);return;
                }
            }
            if(!host.equals(headers.get("host"))||!active()){error(s,403);return;}
            boolean root=first[1].equals("/");
            if(!root&&!Arrays.asList("/login","/state","/apply","/preview","/diagnostics").contains(first[1])){
                error(s,404);
                // Closing with unread POST data can reset the response on Windows.
                client.shutdownOutput();
                String size=headers.get("content-length");
                if(size!=null&&size.matches("[0-9]{1,4}")&&!headers.containsKey("transfer-encoding")
                        &&!headers.containsKey("expect")&&Integer.parseInt(size)<=4096){
                    int left=Integer.parseInt(size);
                    byte[] discard=new byte[left];
                    long until=System.nanoTime()+100_000_000L;
                    client.setSoTimeout(100);
                    while(left>0&&System.nanoTime()<until){
                        int read=in.read(discard,0,left);
                        if(read<0)break;
                        left-=read;
                    }
                }
                return;
            }
            String allowed=root?"GET":"POST";
            if(!first[0].equals(allowed)){
                send(s,405,"application/json",new byte[0],allowed);return;
            }
            if(root){
                byte[] html=page;
                if(html!=null)send(s,200,"text/html",html);
                return;
            }
            String length=headers.get("content-length");
            if(length==null){error(s,411);return;}
            if(!length.matches("[0-9]+")||headers.containsKey("transfer-encoding")){error(s,400);return;}
            if(length.length()>9){error(s,413);return;}
            int n=Integer.parseInt(length);
            if(n<0||n>(first[1].equals("/apply")?2500000:4096)){error(s,413);return;}
            if(n>4096&&!auth.valid(headers.get("x-studio"))){error(s,401);return;}
            byte[] data=new byte[n];new DataInputStream(in).readFully(data);
            if(!("http://"+host).equals(headers.get("origin"))||!"application/json".equals(headers.get("content-type"))){error(s,403);return;}
            String credential=headers.get("x-studio");
            boolean login=first[1].equals("/login");
            if(!login&&!auth.valid(credential)){error(s,401);return;}
            if(!active()){error(s,403);return;}
            if(login){
                String token=auth.login(s.getInetAddress().getHostAddress(),credential,System.nanoTime()/1000000L);
                if(token==null){error(s,429);return;}
                if(token.isEmpty()){error(s,401);return;}
                send(s,200,"application/json",("\""+token+"\"").getBytes(StandardCharsets.US_ASCII));
                return;
            }
            Handler api=handler;
            if(api==null)return;
            String response;
            try{
                response=api.run(first[1],new String(data,StandardCharsets.UTF_8));
            }catch(ConcurrentModificationException conflict){error(s,409);return;}
            catch(Exception e){error(s,400);return;}
            send(s,200,"application/json",response.getBytes(StandardCharsets.UTF_8));
        }catch(IOException|NumberFormatException ignored){}finally{clients.remove(s);}
    }
}
