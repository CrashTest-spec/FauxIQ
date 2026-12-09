package au.local.foxtellive;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** The paired browser companion, bound to a private Wi-Fi or Ethernet address. */
final class LanRemote implements AutoCloseable {
    static final int PORT=8788;
    private static final String COOKIE="fauxiq-remote";
    private static final int MAX_QUERY=3072;
    private static final int MAX_ACTION=1024;

    interface Companion {
        Reply handle(String method,String path,Map<String,String> query,String body);
    }

    static final class Reply {
        private final int status;
        private final String contentType;
        private final byte[] body;

        Reply(int status,String contentType,byte[] body){
            this.status=status;
            this.contentType=contentType;
            this.body=body;
        }

        static Reply json(int status,String body){
            return new Reply(status,"application/json; charset=utf-8",body.getBytes(StandardCharsets.UTF_8));
        }
    }
    private static final long PAIR_NANOS=TimeUnit.MINUTES.toNanos(5);
    private static final long REQUEST_NANOS=TimeUnit.SECONDS.toNanos(4);
    private static final SecureRandom RANDOM=new SecureRandom();
    private final ServerSocket listener;
    private final Thread acceptor;
    private final ThreadPoolExecutor requests=new ThreadPoolExecutor(4,4,20,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(12));
    private final Set<Socket> connections=ConcurrentHashMap.newKeySet();
    private final byte[] page;
    private final Companion companion;
    private final BooleanSupplier foreground;
    private final String authority;
    private final LinkedHashSet<String> sessions=new LinkedHashSet<>();
    private String pairingCode="";
    private long pairUntil;
    private int attempts;
    private long lastCommand;

    LanRemote(InetAddress address,int port,byte[] page,Companion companion,BooleanSupplier foreground)throws IOException{
        this.page=page;
        this.companion=companion;
        this.foreground=foreground;
        ServerSocket socket=new ServerSocket();
        try{
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(address,port),8);
        }catch(IOException error){
            try{socket.close();}catch(IOException closeError){error.addSuppressed(closeError);}
            throw error;
        }
        listener=socket;
        authority=address.getHostAddress()+":"+listener.getLocalPort();
        acceptor=new Thread(this::accept,"fauxiq-remote");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    static InetAddress localAddress(Context context){
        ConnectivityManager manager=context.getSystemService(ConnectivityManager.class);
        if(manager==null)return null;
        Network current=manager.getActiveNetwork();
        InetAddress preferred=address(manager,current);
        if(preferred!=null)return preferred;
        for(Network network:manager.getAllNetworks()){
            InetAddress local=address(manager,network);
            if(local!=null)return local;
        }
        return null;
    }

    private static InetAddress address(ConnectivityManager manager,Network network){
        if(network==null)return null;
        NetworkCapabilities caps=manager.getNetworkCapabilities(network);
        LinkProperties links=manager.getLinkProperties(network);
        if(caps==null||links==null||(!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                &&!caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)))return null;
        for(LinkAddress link:links.getLinkAddresses()){
            InetAddress ip=link.getAddress();
            if(ip instanceof Inet4Address&&ip.isSiteLocalAddress())return ip;
        }
        return null;
    }

    boolean boundTo(InetAddress address){
        return acceptor.isAlive()&&!listener.isClosed()&&listener.getInetAddress().equals(address);
    }
    String url(){return "http://"+authority;}

    synchronized String pairCode(){
        pairingCode=String.format(Locale.ROOT,"%06d",RANDOM.nextInt(1_000_000));
        pairUntil=System.nanoTime()+PAIR_NANOS;
        attempts=0;
        return pairingCode;
    }

    synchronized void forgetRemotes(){sessions.clear();pairingCode="";}

    private synchronized String pair(String value){
        if(pairingCode.isEmpty()||pairUntil-System.nanoTime()<=0||attempts>=5)return "";
        if(!pairingCode.equals(value)){attempts++;return "";}
        pairingCode="";
        byte[] nonce=new byte[24];
        RANDOM.nextBytes(nonce);
        StringBuilder key=new StringBuilder();
        for(byte b:nonce)key.append(String.format(Locale.ROOT,"%02x",b&255));
        if(sessions.size()>=8)sessions.remove(sessions.iterator().next());
        sessions.add(key.toString());
        return key.toString();
    }

    private synchronized boolean authorized(String header){
        if(header==null)return false;
        for(String cookie:header.split(";")){
            String value=cookie.trim();
            if(value.startsWith(COOKIE+"=")&&sessions.contains(value.substring(COOKIE.length()+1)))return true;
        }
        return false;
    }

    private synchronized boolean acceptCommand(){
        long now=System.nanoTime();
        if(lastCommand!=0&&now-lastCommand<TimeUnit.MILLISECONDS.toNanos(65))return false;
        lastCommand=now;
        return true;
    }

    private void accept(){
        while(!listener.isClosed()){
            try{
                Socket socket=listener.accept();
                connections.add(socket);
                try{requests.execute(()->serve(socket));}
                catch(RejectedExecutionException error){
                    connections.remove(socket);
                    socket.close();
                }
            }catch(IOException error){return;}
        }
    }

    private void serve(Socket socket){
        try(Socket connection=socket){
            connection.setSoTimeout(2500);
            InputStream input=new BufferedInputStream(connection.getInputStream());
            OutputStream output=connection.getOutputStream();
            long deadline=System.nanoTime()+REQUEST_NANOS;
            String[] request=line(input,MAX_QUERY+128,deadline).split(" ",-1);
            if(request.length!=3||(!request[2].equals("HTTP/1.1")&&!request[2].equals("HTTP/1.0")))return;
            Map<String,String> headers=new HashMap<>();
            for(int count=0;;count++){
                String header=line(input,1024,deadline);
                if(header.isEmpty())break;
                int colon=header.indexOf(':');
                if(count>=24||colon<1)return;
                String name=header.substring(0,colon).trim().toLowerCase(Locale.ROOT);
                if(headers.putIfAbsent(name,header.substring(colon+1).trim())!=null)return;
            }
            String method=request[0],target=request[1];
            int separator=target.indexOf('?');
            String path=separator<0?target:target.substring(0,separator);
            boolean api=path.startsWith("/api/");
            if(!authority.equals(headers.get("host"))||headers.containsKey("transfer-encoding")){
                problem(output,403,"Use the address shown on your TV.",api);
                return;
            }
            boolean get=method.equals("GET"),post=method.equals("POST");
            if(get&&target.equals("/")){
                reply(output,"200 OK","text/html; charset=utf-8",page,"");
                return;
            }
            if(get&&target.equals("/status")){
                reply(output,"200 OK",!authorized(headers.get("cookie"))?"Pairing needed":
                    foreground.getAsBoolean()?"Connected":"Open FauxIQ on the TV");
                return;
            }
            boolean pairing=post&&target.equals("/pair");
            boolean read=get&&(path.equals("/api/guide")||path.equals("/api/box-office")
                ||path.equals("/api/player")||target.matches("/logos/[a-z0-9_]{1,128}\\.png"));
            boolean action=post&&target.equals("/api/action");
            if(!pairing&&!read&&!action){
                problem(output,404,"This companion address was not found.",api);
                return;
            }
            String value="";
            if(pairing||action){
                int length=contentLength(headers.get("content-length"));
                if(length<1){
                    problem(output,400,pairing?"Enter the six-digit pairing code.":"Invalid companion action.",api);
                    return;
                }
                if(length>MAX_ACTION){
                    problem(output,413,"The companion action is too large.",api);
                    return;
                }
                value=readBody(input,length,deadline);
                if(!url().equals(headers.get("origin"))){
                    problem(output,403,"Open the companion using its TV address.",api);
                    return;
                }
            }
            if(!pairing&&!authorized(headers.get("cookie"))){
                problem(output,401,"Enter a pairing code from the TV.",api);
                return;
            }
            if(action&&!headers.getOrDefault("content-type","").split(";",2)[0].trim().equalsIgnoreCase("application/json")){
                problem(output,415,"The companion action must use JSON.",true);
                return;
            }
            if(pairing){
                if(!value.matches("[0-9]{6}")){
                    problem(output,400,"Enter the six-digit pairing code.",false);
                    return;
                }
                String key=pair(value);
                if(key.isEmpty())problem(output,401,"Incorrect or expired pairing code.",false);
                else reply(output,"200 OK","text/plain; charset=utf-8","Paired".getBytes(StandardCharsets.UTF_8),
                    "Set-Cookie: "+COOKIE+"="+key+"; Path=/; HttpOnly; SameSite=Strict\r\n");
                return;
            }
            Map<String,String> query;
            try{
                query=separator<0?Collections.emptyMap():query(target.substring(separator+1));
            }catch(IllegalArgumentException error){
                problem(output,400,"Invalid companion query.",api);
                return;
            }
            if(listener.isClosed())return;
            if(action&&!acceptCommand()){
                problem(output,429,"Try the action again in a moment.",true);
                return;
            }
            Reply result;
            try{
                result=companion.handle(method,path,query,value);
            }catch(RuntimeException error){
                problem(output,500,"The companion request failed.",api);
                return;
            }
            if(result==null)problem(output,404,"This companion address was not found.",api);
            else reply(output,statusLine(result.status),result.contentType,result.body,"");
        }catch(IOException ignored){
            // An incomplete request or disconnected browser has no response to receive.
        }finally{
            connections.remove(socket);
        }
    }

    private static int contentLength(String header){
        if(header==null||!header.matches("[0-9]{1,9}"))return -1;
        return Integer.parseInt(header);
    }

    private static String readBody(InputStream input,int length,long deadline)throws IOException{
        byte[] body=new byte[length];
        for(int offset=0;offset<length;){
            int count=input.read(body,offset,length-offset);
            if(count<0||deadline-System.nanoTime()<=0)throw new EOFException();
            offset+=count;
        }
        return new String(body,StandardCharsets.UTF_8);
    }

    private static Map<String,String> query(String raw)throws IOException{
        if(raw.isEmpty())return Collections.emptyMap();
        if(raw.length()>MAX_QUERY)throw new IllegalArgumentException();
        Map<String,String> fields=new HashMap<>();
        for(String part:raw.split("&",-1)){
            int equals=part.indexOf('=');
            if(equals<1||fields.size()>=8)throw new IllegalArgumentException();
            String name=URLDecoder.decode(part.substring(0,equals),"UTF-8");
            String value=URLDecoder.decode(part.substring(equals+1),"UTF-8");
            if(!name.matches("[a-zA-Z][a-zA-Z0-9_-]{0,31}")||fields.putIfAbsent(name,value)!=null)
                throw new IllegalArgumentException();
        }
        return Collections.unmodifiableMap(fields);
    }

    private static void problem(OutputStream output,int status,String message,boolean api)throws IOException{
        if(!api){
            reply(output,statusLine(status),message);
            return;
        }
        Reply error=Reply.json(status,"{\"error\":\""+message+"\"}");
        reply(output,statusLine(error.status),error.contentType,error.body,"");
    }

    private static String statusLine(int status){
        return switch(status){
            case 200 -> "200 OK";
            case 201 -> "201 Created";
            case 202 -> "202 Accepted";
            case 204 -> "204 No Content";
            case 400 -> "400 Bad Request";
            case 401 -> "401 Unauthorized";
            case 403 -> "403 Forbidden";
            case 404 -> "404 Not Found";
            case 409 -> "409 Conflict";
            case 413 -> "413 Content Too Large";
            case 415 -> "415 Unsupported Media Type";
            case 422 -> "422 Unprocessable Content";
            case 429 -> "429 Too Many Requests";
            case 502 -> "502 Bad Gateway";
            case 503 -> "503 Service Unavailable";
            case 504 -> "504 Gateway Timeout";
            default -> "500 Internal Server Error";
        };
    }

    private static String line(InputStream input,int limit,long deadline)throws IOException{
        StringBuilder value=new StringBuilder();
        while(value.length()<=limit&&deadline-System.nanoTime()>0){
            int next=input.read();
            if(next<0)throw new EOFException();
            if(next=='\n')return value.toString();
            if(next!='\r'){
                if(next<32||next>126)throw new IOException("Invalid header");
                value.append((char)next);
            }
        }
        throw new IOException("Remote header exceeded limit");
    }

    private static void reply(OutputStream output,String status,String text)throws IOException{
        reply(output,status,"text/plain; charset=utf-8",text.getBytes(StandardCharsets.UTF_8),"");
    }

    private static void reply(OutputStream output,String status,String type,byte[] body,String cookie)throws IOException{
        String headers="HTTP/1.1 "+status+"\r\nContent-Type: "+type+"\r\nContent-Length: "+body.length
            +"\r\nConnection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff"
            +"\r\nX-Frame-Options: DENY\r\nReferrer-Policy: same-origin"
            +"\r\nContent-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; "
            +"img-src 'self' https:; connect-src 'self'; form-action 'none'; frame-ancestors 'none'; base-uri 'none'\r\n"+cookie+"\r\n";
        output.write(headers.getBytes(StandardCharsets.US_ASCII));
        output.write(body);
        output.flush();
    }

    @Override public void close(){
        try{listener.close();}catch(IOException ignored){}
        forgetRemotes();
        requests.shutdownNow();
        for(Socket socket:connections)try{socket.close();}catch(IOException ignored){}
        connections.clear();
    }
}
