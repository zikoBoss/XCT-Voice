package codes.xct.voice;
import java.util.*;
import android.content.Context;
public class AppState {
    public static volatile boolean botRunning=false, muteHear=false, muteMic=true, arabic=false, musicPlaying=false;
    public static volatile String chatColorHex="";
    public static final List<String> chatLines=Collections.synchronizedList(new ArrayList<>());
    private static final Set<Long> seenSeq=new HashSet<>();
    private static boolean prefsLoaded=false;
    // Mic is OFF by default on first entry; hear on. User choice persists.
    public static synchronized void initPrefs(Context ctx){
        if(prefsLoaded) return; prefsLoaded=true;
        android.content.SharedPreferences p=ctx.getSharedPreferences("xct",Context.MODE_PRIVATE);
        muteMic=p.getBoolean("mute_mic",true);
        muteHear=p.getBoolean("mute_hear",false);
    }
    public static void savePrefs(Context ctx){
        ctx.getSharedPreferences("xct",Context.MODE_PRIVATE).edit()
            .putBoolean("mute_mic",muteMic).putBoolean("mute_hear",muteHear).apply();
    }
    public static void addChat(String s){ synchronized(chatLines){ chatLines.add(s); while(chatLines.size()>60) chatLines.remove(0); } }
    // Main UI and overlay both poll /events; claim each event seq once so a
    // message is appended to the shared list exactly once.
    public static boolean addChatSeq(long seq,String s){
        synchronized(seenSeq){
            if(seq>0 && !seenSeq.add(seq)) return false;
            if(seenSeq.size()>1000) seenSeq.removeIf(x->x<seq-500);
        }
        addChat(s); return true;
    }
}
