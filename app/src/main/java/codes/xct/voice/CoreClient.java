package codes.xct.voice;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
public class CoreClient {
    public static final String CORE=Vault.core();
    public static final String PROXY=Vault.proxy();
    public static JSONObject http(String method,String urlStr,String body){
        try{ HttpURLConnection c=(HttpURLConnection)new URL(urlStr).openConnection();
            c.setConnectTimeout(4000); c.setReadTimeout(20000); c.setRequestMethod(method);
            if(body!=null){ c.setDoOutput(true); c.setRequestProperty("Content-Type","application/json");
                try(OutputStream os=c.getOutputStream()){ os.write(body.getBytes(StandardCharsets.UTF_8)); } }
            int code=c.getResponseCode();
            BufferedReader br=new BufferedReader(new InputStreamReader(code<400?c.getInputStream():c.getErrorStream(),StandardCharsets.UTF_8));
            StringBuilder sb=new StringBuilder(); String line;
            while((line=br.readLine())!=null) sb.append(line);
            return new JSONObject(sb.toString());
        }catch(Exception e){ JSONObject r=new JSONObject();
            try{ r.put("success",false); r.put("error",String.valueOf(e.getMessage())); }catch(Exception ignored){}
            return r; }
    }
    public static JSONObject post(String path,JSONObject body){ return http("POST",CORE+path,body.toString()); }
    public static JSONObject get(String path){ return http("GET",CORE+path,null); }
}
