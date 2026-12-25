package codes.xct.voice;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// Professional music player (v11): streams decoded music into team voice
// exactly like the bot's proven music path: PCM 16kHz mono -> core libopus
// VOIP wideband 96kbps CBR 20ms frames -> persistent voice UDP (mic_open
// registration/keepalive in core). Music is continuous streaming, so no
// noise gate / AGC pumping: fixed normalize + soft limiter only.
// Music replaces the mic while playing (mic capture stops, resumes after).
public class MusicPlayer {
    private static final String TAG = "MusicPlayer";
    public static class Track {
        public long id; public String title, artist, folder, uri; public long durationMs;
        Track(long id, String t, String a, String f, String u, long d) {
            this.id=id; title=t; artist=a; folder=f; uri=u; durationMs=d;
        }
    }

    public static volatile boolean playing=false, paused=false;
    public static volatile String nowTitle="", lastError="";
    public static volatile long posMs=0, durMs=0, framesSent=0;
    private static List<Track> queue=new ArrayList<>();
    private static int index=-1;
    private static volatile int gen=0;
    private static Thread thread;
    private static Context appCtx;

    public static String counters(){ return "music playing="+playing+" paused="+paused
        +" pos="+(posMs/1000)+"s/"+(durMs/1000)+"s frames="+framesSent
        +(nowTitle.isEmpty()?"":" now="+nowTitle)
        +(lastError.isEmpty()?"":" err="+lastError); }

    // ---------- library ----------
    public static List<Track> loadLibrary(Context ctx){
        List<Track> out=new ArrayList<>();
        Uri col=MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        String[] proj={MediaStore.Audio.Media._ID,MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.RELATIVE_PATH,MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.IS_MUSIC};
        try(Cursor c=ctx.getContentResolver().query(col,proj,
                MediaStore.Audio.Media.DURATION+">5000",null,
                MediaStore.Audio.Media.RELATIVE_PATH+","+MediaStore.Audio.Media.TITLE)){
            if(c==null) return out;
            while(c.moveToNext()){
                long id=c.getLong(0);
                String folder=c.getString(4);
                if(folder==null||folder.isEmpty()) folder=c.getString(3);
                if(folder==null) folder="Music";
                folder=folder.replaceAll("/$","");
                out.add(new Track(id, nz(c.getString(1),"Unknown"), nz(c.getString(2),""),
                    folder, ContentUris.withAppendedId(col,id).toString(), c.getLong(5)));
            }
        }catch(Exception e){ lastError="library: "+e.getMessage(); Log.e(TAG,"library",e); }
        return out;
    }
    private static String nz(String s,String d){ return s==null||s.isEmpty()||"<unknown>".equals(s)?d:s; }

    public static Map<String,List<Track>> byFolder(List<Track> tracks){
        Map<String,List<Track>> m=new LinkedHashMap<>();
        for(Track t:tracks){ List<Track> l=m.get(t.folder);
            if(l==null){l=new ArrayList<>();m.put(t.folder,l);} l.add(t); }
        return m;
    }

    // ---------- playback control ----------
    public static synchronized void playQueue(Context ctx,List<Track> q,int start){
        appCtx=ctx.getApplicationContext();
        queue=new ArrayList<>(q); index=start; startCurrent();
    }
    public static synchronized void playUrl(Context ctx,String url,String title){
        appCtx=ctx.getApplicationContext();
        List<Track> q=new ArrayList<>();
        q.add(new Track(-1,title==null||title.isEmpty()?url:title,"","Link",url,0));
        queue=q; index=0; startCurrent();
    }
    public static synchronized void togglePause(){
        if(!playing) return; paused=!paused;
    }
    public static synchronized void next(){ if(index+1<queue.size()){index++;startCurrent();} else stop(); }
    public static synchronized void prev(){ if(index>0){index--;startCurrent();} }
    public static synchronized void stop(){
        gen++; playing=false; paused=false; nowTitle=""; posMs=0;
        AppState.musicPlaying=false;
        if(appCtx!=null) AudioBridge.apply(appCtx);
    }

    private static void startCurrent(){
        if(index<0||index>=queue.size()){ stop(); return; }
        final Track t=queue.get(index);
        final int myGen=++gen;
        playing=true; paused=false; nowTitle=t.title; durMs=t.durationMs; posMs=0; lastError="";
        AppState.musicPlaying=true;
        if(appCtx!=null) AudioBridge.apply(appCtx); // music replaces mic
        thread=new Thread(()->stream(t,myGen),"xct-music");
        thread.start();
    }

    // Decode any audio (local file or http stream) -> 16k mono PCM16 ->
    // paced 20ms UDP frames to core bridge 19002 (same uplink as mic).
    private static void stream(Track t,int myGen){
        MediaExtractor ex=new MediaExtractor();
        MediaCodec dec=null; DatagramSocket sock=null;
        try{
            if(t.uri.startsWith("content://")) ex.setDataSource(appCtx,Uri.parse(t.uri),null);
            else ex.setDataSource(t.uri);
            int trackIdx=-1; MediaFormat fmt=null;
            for(int i=0;i<ex.getTrackCount();i++){
                MediaFormat f=ex.getTrackFormat(i);
                if(f.getString(MediaFormat.KEY_MIME)!=null
                        && f.getString(MediaFormat.KEY_MIME).startsWith("audio/")){
                    trackIdx=i; fmt=f; break;
                }
            }
            if(trackIdx<0) throw new IllegalStateException("no audio track");
            ex.selectTrack(trackIdx);
            int srcRate=fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int srcCh=fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT):1;
            if(fmt.containsKey(MediaFormat.KEY_DURATION))
                durMs=fmt.getLong(MediaFormat.KEY_DURATION)/1000;
            dec=MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            dec.configure(fmt,null,null,0); dec.start();
            sock=new DatagramSocket();
            InetAddress core=InetAddress.getByName(Vault.host());
            // Resampler state: linear interpolation srcRate -> 16000.
            double ratio=(double)srcRate/16000.0, phase=0;
            ArrayList<Short> pending=new ArrayList<>();
            byte[] frame=new byte[640]; int frameFill=0;
            long nextSend=System.nanoTime();
            boolean inputDone=false, outputDone=false;
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            double normGain=0.85; // fixed headroom; limiter below, no pumping
            while(myGen==gen && !outputDone){
                while(paused && myGen==gen){ Thread.sleep(120); nextSend=System.nanoTime(); }
                if(myGen!=gen) break;
                if(!inputDone){
                    int in=dec.dequeueInputBuffer(10000);
                    if(in>=0){
                        ByteBuffer ib=dec.getInputBuffer(in); ib.clear();
                        int n=ex.readSampleData(ib,0);
                        if(n<0){ dec.queueInputBuffer(in,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone=true; }
                        else { dec.queueInputBuffer(in,0,n,ex.getSampleTime(),0); ex.advance(); }
                    }
                }
                int out=dec.dequeueOutputBuffer(info,10000);
                if(out>=0){
                    if((info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0) outputDone=true;
                    ByteBuffer ob=dec.getOutputBuffer(out);
                    ob.order(ByteOrder.LITTLE_ENDIAN);
                    ob.position(info.offset); ob.limit(info.offset+info.size);
                    int samples=info.size/2/srcCh;
                    for(int i=0;i<samples;i++){
                        int sum=0;
                        for(int ch=0;ch<srcCh;ch++) sum+=ob.getShort((i*srcCh+ch)*2+info.offset);
                        pending.add((short)(sum/srcCh));
                    }
                    posMs=info.presentationTimeUs/1000;
                    dec.releaseOutputBuffer(out,false);
                    // Resample pending -> 16k, emit 320-sample frames paced 20ms.
                    while(true){
                        int need=(int)Math.ceil(phase+ratio*(320-frameFill/2))+2;
                        if(pending.size()<need && !outputDone) break;
                        if(pending.size()<2) break;
                        while(frameFill<640){
                            int i0=(int)phase;
                            if(i0+1>=pending.size()) break;
                            double frac=phase-i0;
                            double v=pending.get(i0)*(1-frac)+pending.get(i0+1)*frac;
                            phase+=ratio;
                            v*=normGain;
                            double av=Math.abs(v);
                            if(av>24000) v=Math.signum(v)*(24000+7000*Math.tanh((av-24000)/7000));
                            int s=(int)Math.max(-32767,Math.min(32767,Math.round(v)));
                            frame[frameFill++]=(byte)(s&0xff);
                            frame[frameFill++]=(byte)((s>>8)&0xff);
                        }
                        if(frameFill<640) break;
                        int drop=(int)phase;
                        if(drop>0){ pending.subList(0,Math.min(drop,pending.size())).clear(); phase-=drop; }
                        long wait=nextSend-System.nanoTime();
                        if(wait>0) Thread.sleep(wait/1000000,(int)(wait%1000000));
                        while(paused && myGen==gen){ Thread.sleep(120); nextSend=System.nanoTime(); }
                        if(myGen!=gen) break;
                        sock.send(new DatagramPacket(frame,640,core,19002));
                        framesSent++; frameFill=0;
                        nextSend+=20_000_000L;
                        if(nextSend<System.nanoTime()-200_000_000L) nextSend=System.nanoTime();
                    }
                }
            }
            if(myGen==gen){ // natural end -> next in queue
                synchronized(MusicPlayer.class){ if(myGen==gen) next(); }
            }
        }catch(Exception e){
            if(myGen==gen){ lastError=String.valueOf(e.getMessage()); Log.e(TAG,"stream",e);
                synchronized(MusicPlayer.class){ if(myGen==gen) stop(); } }
        }finally{
            try{ if(dec!=null){dec.stop();dec.release();} }catch(Exception ignored){}
            try{ ex.release(); }catch(Exception ignored){}
            try{ if(sock!=null) sock.close(); }catch(Exception ignored){}
        }
    }

    // ---------- link resolve (YouTube etc via core yt-dlp) ----------
    public interface ResolveCb{ void run(String streamUrl,String title,String error); }
    public static void resolveLink(String url,ResolveCb cb){
        new Thread(()->{
            try{
                if(url.matches("(?i).*\\.(mp3|m4a|aac|ogg|opus|wav|flac)(\\?.*)?$")){
                    cb.run(url,url,null); return; // direct audio URL
                }
                String u=Vault.core()+"/resolve?url="
                        +URLEncoder.encode(url,"UTF-8");
                HttpURLConnection c=(HttpURLConnection)new URL(u).openConnection();
                c.setConnectTimeout(5000); c.setReadTimeout(60000);
                BufferedReader br=new BufferedReader(new InputStreamReader(
                    c.getResponseCode()<400?c.getInputStream():c.getErrorStream(),
                    StandardCharsets.UTF_8));
                StringBuilder sb=new StringBuilder(); String line;
                while((line=br.readLine())!=null) sb.append(line);
                JSONObject r=new JSONObject(sb.toString());
                if(r.optBoolean("success"))
                    cb.run(r.optString("stream_url"),r.optString("title"),null);
                else cb.run(null,null,r.optString("error","resolve failed"));
            }catch(Exception e){ cb.run(null,null,"resolve: "+e.getMessage()
                +" (bot must be running for YouTube links)"); }
        },"xct-resolve").start();
    }
}
