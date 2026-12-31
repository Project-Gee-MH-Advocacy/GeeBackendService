import java.io.*;
import java.util.*;
import java.security.SecureRandom;
import java.net.URLDecoder;
import static java.nio.charset.StandardCharsets.UTF_8;

/** API Gateway v2 field handling, shared by the public pages and the isolated login. */
class Web {
    static final SecureRandom RNG=new SecureRandom();
    static String token(int length) {
        byte[] random=new byte[length];
        RNG.nextBytes(random);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(random);
    }
    static void require(boolean ok) { if(!ok) throw new IllegalArgumentException("Request denied"); }
    @SuppressWarnings("unchecked")
    static Map<String,Object> obj(Object o) { return o instanceof Map<?,?> m?(Map<String,Object>)m:Map.of(); }
    static List<?> list(Object o) { return o instanceof List<?> l?l:List.of(); }
    static Object at(Object data,String... keys) {
        for(String k:keys) data=obj(data).get(k);
        return data;
    }
    static String str(Object data,String...keys) { return at(data,keys) instanceof String s?s:""; }
    static long number(Object data,String...keys) {
        Object v=at(data,keys);
        return v==null?0:Long.parseLong(v.toString());
    }
    static Map<String,Object> map(Object... pairs) {
        var m=new LinkedHashMap<String,Object>();
        for(int i=0;i<pairs.length;i+=2) m.put((String)pairs[i],pairs[i+1]);
        return m;
    }
    static String resource(String key) {
        try(var input=Web.class.getResourceAsStream("/"+key)) {
            return new String(Objects.requireNonNull(input).readAllBytes(),UTF_8).strip();
        } catch(IOException e) { throw new UncheckedIOException(e); }
    }
    static Map<String,String> form(Map<String,Object> event,int limit,int fields) {
        String body=str(event,"body");
        require(body.length()<=limit);
        if(Boolean.TRUE.equals(event.get("isBase64Encoded"))) body=new String(Base64.getDecoder().decode(body),UTF_8);
        var result=new HashMap<String,String>();
        if(!body.isEmpty()) for(String piece:body.split("&",-1)) {
            String[] bits=piece.split("=",2);
            require(bits.length==2&&result.size()<fields);
            String key=URLDecoder.decode(bits[0],UTF_8),value=URLDecoder.decode(bits[1],UTF_8);
            require(!key.contains("\ufffd")&&!value.contains("\ufffd")&&result.put(key,value)==null);
        }
        return result;
    }
    static String cookie(Map<String,Object> event,String name) {
        for(Object raw:list(event.get("cookies"))) for(String part:raw.toString().split(";")) {
            String p=part.trim();
            if(p.startsWith(name+"=")) return p.substring(name.length()+1);
        }
        return "";
    }
    static String first(String s,String key,String value) {
        int i=s.indexOf(key);
        return i<0?s:s.substring(0,i)+value+s.substring(i+key.length());
    }
    static int bit(boolean yes) { return yes?1:0; }
    static String stamp(long seconds) { return java.time.Instant.ofEpochSecond(seconds).toString(); }
}
