import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.List;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import static java.nio.charset.StandardCharsets.*;

/** The AWS workers accept only exact, independently reviewed synthetic inputs. */
final class Media extends Dev {
    static final Map<String,String> COLORS=Map.of("Involuntary Rights","006983","Contemporaneous Evidence","00695F",
        "Personal Account","155D86","Legal Document","183461","Medical Record","286237");
    static final Map<String,Object> FIXTURES=parse(resource("fixtures.json"));
    static final Map<String,Object> MEDIA=parse(resource("media/manifest.json"));
    static final int PART=16*1024*1024;
    record Result(Map<String,byte[]> files,Map<String,Object> metadata) {}
    static boolean validSize(Object n) {
        return (n instanceof Integer || n instanceof Long) && ((Number)n).longValue()>0 && ((Number)n).longValue()<=20_000_000_000L;
    }
    static String text(byte[] data) {
        try {
            String s=UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
            require(s.chars().noneMatch(c->c<32 && c!='\n' && c!='\r' && c!='\t'));
            return s.startsWith("\ufeff")?s.substring(1):s;
        } catch (IOException e) { throw new IllegalArgumentException("Invalid UTF-8"); }
    }
    static String detect(byte[] data) {
        require(data.length>0 && data.length<=PART);
        String start=new String(data,0,Math.min(12,data.length),ISO_8859_1);
        if(start.startsWith("%PDF-")) return "text";
        if(start.startsWith("ÿØÿ") || start.startsWith("\u0089PNG\r\n\u001a\n")) return "image";
        if(start.startsWith("ftyp",4) && Set.of("isom","iso2","mp41","mp42","qt  ").contains(start.substring(8))) return "video";
        if(start.startsWith("RIFF") && start.startsWith("WAVE",8) || start.startsWith("ID3") || start.matches("(?s)ÿ[ûóò].*")) return "audio";
        text(data);
        return "text";
    }
    static String uid(Map<String,?> record,int i) {
        String key=str(record,"id")+"/"+num(record,"seq")+"/"+i;
        return digest(key.getBytes(UTF_8)).substring(0,16).toUpperCase(Locale.ROOT);
    }
    static byte[] sample(String sha) {
        byte[] data=resource("samples/"+str(FIXTURES,sha));
        require(digest(data).equals(sha));
        return data;
    }
    static byte[] derivative(String sha,String type) {
        var entry=obj(MEDIA,sha);
        require(Set.of("speech.flac","poster.jpg").contains(type));
        if (!entry.containsKey(type) && type.equals("speech.flac") && entry.containsKey("poster.jpg")) return null;
        byte[] content=resource("media/"+str(FIXTURES,sha)+"."+type);
        require(digest(content).equals(entry.get(type)));
        return content;
    }
    static BufferedImage clean(byte[] data) {
        try(var in=new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            var reader=ImageIO.getImageReaders(in).next();
            try {
                reader.setInput(in);
                int w=reader.getWidth(0), h=reader.getHeight(0);
                require(w>0 && h>0 && (long)w*h<=25_000_000 && reader.getNumImages(true)==1);
                var out=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
                Graphics2D g=out.createGraphics();
                g.setColor(Color.WHITE); g.fillRect(0,0,w,h);
                g.drawImage(reader.read(0),0,0,null); g.dispose();
                return out;
            } finally { reader.dispose(); }
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }
    static byte[] png(BufferedImage image) {
        try(var buf=new ByteArrayOutputStream()) {
            require(ImageIO.write(image,"png",buf));
            return buf.toByteArray();
        } catch(IOException e) { throw new UncheckedIOException(e); }
    }
    static List<String> wrap(String text) {
        var lines=new ArrayList<String>();
        text.lines().forEach(s->{
            String line=s.replace("\t","        ");
            while(line.length()>90) {
                int split=line.lastIndexOf(' ',90);
                if(split<1) split=90;
                lines.add(line.substring(0,split));
                line=line.substring(split).stripLeading();
                require(lines.size()<=13_500);
            }
            lines.add(line);
            require(lines.size()<=13_500);
        });
        return lines;
    }
    static Result process(String kind,byte[] data,Map<String,?> record) {
        require(kind.equals(detect(data)));
        String sha=digest(data);
        var files=new LinkedHashMap<String,byte[]>();
        var meta=map();
        var pages=new ArrayList<String>();
        var document=new DevPdf(record);
        if(kind.equals("image")) {
            var image=clean(data);
            files.put("display.png",png(image));
            document.picture(image);
        } else if(kind.equals("text")) {
            if(new String(data,0,Math.min(5,data.length),ISO_8859_1).equals("%PDF-")) {
                require("Fictional-Record.pdf".equals(FIXTURES.get(sha)));
                pages.add(document.importPage(data));
            } else {
                var lines=wrap(text(data));
                for(int i=0;i<Math.max(1,lines.size());i+=45) {
                    var segment=lines.subList(i,Math.min(i+45,lines.size()));
                    pages.add(String.join("\n",segment));
                    document.lines(segment);
                }
            }
        } else {
            double seconds=decimal(obj(MEDIA,sha).get("duration"));
            require(seconds>0 && seconds<=86400);
            if(kind.equals("video")) files.put("poster.jpg",derivative(sha,"poster.jpg"));
            document.lines(List.of(String.format(Locale.ROOT,"%s   /   Duration %.2f seconds",kind.toUpperCase(Locale.ROOT),seconds),
                "Original media retained unchanged."));
            meta.put("duration",seconds);
            meta.put("references",java.util.stream.IntStream.rangeClosed(0,(int)seconds/30).map(i->i*30).boxed().toList());
        }
        pageMetadata(meta,kind,record,pages);
        files.put("copy.pdf",document.render());
        return new Result(files,meta);
    }
    static void pageMetadata(Map<String,Object> meta,String kind,Map<String,?> record,List<String> pages) {
        boolean draft=Boolean.TRUE.equals(record.get("draft"));
        int count=Math.max(1,pages.size());
        require(count<=300);
        meta.put("pageUIDs",draft?List.of():java.util.stream.IntStream.rangeClosed(1,count).mapToObj(i->uid(record,i)).toList());
        if(kind.equals("text") || kind.equals("image")) {
            meta.put("pageCount",count);
            meta.put("pages",pages);
            meta.put("needsOCR",kind.equals("image") || pages.stream().anyMatch(String::isBlank));
        }
    }
}
