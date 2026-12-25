package codes.xct.voice;
import android.content.*;
import android.security.keystore.*;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
public class AccountStore {
    private static SecretKey key() throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
        if(ks.containsAlias("xct_voice_key")) return ((KeyStore.SecretKeyEntry)ks.getEntry("xct_voice_key",null)).getSecretKey();
        KeyGenerator g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder("xct_voice_key",KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }
    public static boolean save(Context ctx,String uid,String pass){
        try{ Cipher c=Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE,key());
            ctx.getSharedPreferences("xct",Context.MODE_PRIVATE).edit()
              .putString("iv",Base64.encodeToString(c.getIV(),Base64.NO_WRAP))
              .putString("ct",Base64.encodeToString(c.doFinal((uid+"\n"+pass).getBytes(StandardCharsets.UTF_8)),Base64.NO_WRAP)).apply();
            return true; }catch(Exception e){ return false; }
    }
    public static String[] load(Context ctx){
        try{ SharedPreferences p=ctx.getSharedPreferences("xct",Context.MODE_PRIVATE);
            String iv=p.getString("iv",null),ct=p.getString("ct",null);
            if(iv==null||ct==null) return null;
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.decode(iv,Base64.NO_WRAP)));
            String[] parts=new String(c.doFinal(Base64.decode(ct,Base64.NO_WRAP)),StandardCharsets.UTF_8).split("\n",2);
            return parts.length==2?parts:null; }catch(Exception e){ return null; }
    }
}
