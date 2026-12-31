import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import java.util.List;
import java.util.regex.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.ISO_8859_1;

/** Minimal PDF writer for approved training media. Never parse arbitrary customer PDFs. */
final class DevPdf extends Dev {
    private final Map<String,?> record;
    private final List<byte[]> objects=new ArrayList<>();
    private final List<String> pages=new ArrayList<>();
    private final Map<String,Integer> images=new TreeMap<>();
    DevPdf(Map<String,?> record) { this.record=record; }
    private static byte[] latin(String s) { return s.getBytes(ISO_8859_1); }
    private int add(byte[] data) { objects.add(data); return objects.size(); }
    private int add(String s) { return add(latin(s)); }
    private int stream(String info,byte[] body) {
        var buf=new ByteArrayOutputStream();
        buf.writeBytes(latin("<<"+info+" /Length "+body.length+">>\nstream\n"));
        buf.writeBytes(body);
        buf.writeBytes(latin("\nendstream"));
        return add(buf.toByteArray());
    }
    private static String text(String text,String font,double size,int x,int y) {
        String safe=text.replaceAll("[\\p{Cntrl}]"," ").replace("\\","\\\\").replace("(","\\(").replace(")","\\)");
        return "BT /"+font+" "+size+" Tf "+x+" "+y+" Td ("+safe+") Tj ET\n";
    }
    private String border(int i) {
        String cat=str(record,"category"),color=Media.COLORS.get(cat);
        require(color!=null);
        StringBuilder rgb=new StringBuilder();
        for(int n=0;n<6;n+=2) rgb.append(Integer.parseInt(color.substring(n,n+2),16)/255.0).append(" ");
        boolean draft=Boolean.TRUE.equals(record.get("draft"));
        String label=draft?"DRAFT  /  OWNER REVIEW":"ASSET ID: "+record.get("id")+"    /    SEQ: "+record.get("seq");
        return "q 23 0 0 26 23 758 cm /Mark Do Q\n"+rgb+"rg\n"+
            text(cat.toUpperCase(Locale.ROOT),"Bold",9,52,774)+text(label,"Bold",9,410,774)+
            text("DATE CREATED: "+record.get("created")+"    /    DATE OF OCCURRENCE: "+
                (str(record,"event").isEmpty()?"Unknown":record.get("event"))+"    /    LAST UPDATED: "+record.get("updated"),"Reg",7.5,52,761)+
            "23 754 566 1 re f\n0.64 0.05 0.13 rg 0 0 612 18 re f\n1 1 1 rg\n"+
            text("PRIVATE & CONFIDENTIAL - DO NOT SHARE OR REDISTRIBUTE","Bold",8,23,6)+
            (draft?"":text("PAGE UID: "+Media.uid(record,i),"Bold",8,360,6))+
            text(i+" of "+pages.size(),"Bold",8,539,6)+"0.06 0.18 0.27 rg\n";
    }
    void lines(List<String> lines) {
        var buf=new StringBuilder();
        for(int i=0;i<lines.size();i++) buf.append(text(lines.get(i),"Mono",10,32,724-15*i));
        pages.add(buf.toString());
    }
    private void image(String name,BufferedImage image) {
        var buf=new ByteArrayOutputStream();
        try(var out=new BufferedOutputStream(new DeflaterOutputStream(buf))) {
            for(int y=0;y<image.getHeight();y++) for(int x=0;x<image.getWidth();x++) {
                int rgb=image.getRGB(x,y);
                out.write(rgb>>16); out.write(rgb>>8); out.write(rgb);
            }
        } catch(IOException e) { throw new UncheckedIOException(e); }
        images.put(name,stream("/Type /XObject /Subtype /Image /Width "+image.getWidth()+" /Height "+image.getHeight()+
            " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /FlateDecode",buf.toByteArray()));
    }
    void picture(BufferedImage image) {
        image("Picture",image);
        double scale=Math.min(566d/image.getWidth(),712d/image.getHeight());
        int w=(int)(image.getWidth()*scale),h=(int)(image.getHeight()*scale);
        pages.add("q "+w+" 0 0 "+h+" "+(612-w)/2+" "+(30+(712-h)/2)+" cm /Picture Do Q\n");
    }
    private static String inflate(String input) {
        var data=new ByteArrayOutputStream();
        long acc=0;
        int n=0;
        for(int c:input.toCharArray()) {
            if(c=='~') break;
            if(Character.isWhitespace(c)) continue;
            if(c=='z' && n==0) { data.writeBytes(new byte[4]); continue; }
            require(c>='!' && c<='u');
            acc=acc*85+c-33;
            if(++n==5) {
                for(int shift=24;shift>=0;shift-=8) data.write((int)(acc>>shift));
                n=0; acc=0;
            }
        }
        require(n!=1);
        for(int i=n;i<5;i++) acc=acc*85+84;
        for(int i=0;i<n-1;i++) data.write((int)(acc>>(24-8*i)));
        try(var in=new InflaterInputStream(new ByteArrayInputStream(data.toByteArray()))) {
            return new String(in.readNBytes(100_000),ISO_8859_1);
        } catch(IOException e) { throw new UncheckedIOException(e); }
    }
    /** Copy the ReportLab fixture's fonts and image resources with their original indirect references. */
    String importPage(byte[] input) {
        require(objects.isEmpty() && "Fictional-Record.pdf".equals(Media.FIXTURES.get(digest(input))));
        String pdf=new String(input,ISO_8859_1);
        require(pdf.contains("/Count 1") && pdf.contains("/MediaBox [ 0 0 612 792 ]") && !pdf.contains("/Encrypt"));
        for(int i=1;i<=5;i++) {
            int pos=pdf.indexOf("\n"+i+" 0 obj\n");
            require(pos>0);
            add(pdf.substring(pos+9,pdf.indexOf("\nendobj",pos)));
        }
        String resources=pdf.substring(pdf.indexOf("/Resources <<")+11,pdf.indexOf("/Rotate 0"));
        int begin=pdf.indexOf("stream\n",pdf.indexOf("\n10 0 obj\n"))+7;
        String content=inflate(pdf.substring(begin,pdf.indexOf("endstream",begin)));
        images.put("Original",stream("/Type /XObject /Subtype /Form /BBox [0 0 612 792] /Resources "+resources,latin(content)));
        pages.add("q 0.89898 0 0 0.89898 30.91 30 cm /Original Do Q\n");
        Matcher match=Pattern.compile("\\(((?:\\\\.|[^()])*)\\) Tj").matcher(content);
        var text=new StringJoiner("\n");
        while(match.find()) text.add(match.group(1).replace("\\(","(").replace("\\)",")"));
        return text.toString();
    }
    byte[] render() {
        image("Mark",Media.clean(resource("mark.png")));
        int parent=add("");
        int root=add("<< /Type /Catalog /Pages "+parent+" 0 R >>");
        StringBuilder resources=new StringBuilder("<< /Font <<");
        for(String[] entry:List.of(new String[]{"Reg","Helvetica"},new String[]{"Bold","Helvetica-Bold"},new String[]{"Mono","Courier"}))
            resources.append(" /").append(entry[0]).append(" << /Type /Font /Subtype /Type1 /BaseFont /").append(entry[1]).append(" >>");
        resources.append(" >> /XObject <<");
        images.forEach((name,index)->resources.append(" /").append(name).append(" ").append(index).append(" 0 R"));
        resources.append(" >> >>");
        StringBuilder kids=new StringBuilder();
        for(int i=0;i<pages.size();i++) {
            int body=stream("",latin(border(i+1)+pages.get(i)));
            int page=add("<< /Type /Page /Parent "+parent+" 0 R /MediaBox [0 0 612 792] /Resources "+resources+" /Contents "+body+" 0 R >>");
            kids.append(page).append(" 0 R ");
        }
        objects.set(parent-1,latin("<< /Type /Pages /Count "+pages.size()+" /Kids ["+kids+"] >>"));
        var out=new ByteArrayOutputStream();
        out.writeBytes(latin("%PDF-1.4\n%âãÏÓ\n"));
        var xref=new StringBuilder("xref\n0 "+(objects.size()+1)+"\n0000000000 65535 f \n");
        for(int i=0;i<objects.size();i++) {
            xref.append(String.format(Locale.ROOT,"%010d 00000 n \n",out.size()));
            out.writeBytes(latin((i+1)+" 0 obj\n")); out.writeBytes(objects.get(i)); out.writeBytes(latin("\nendobj\n"));
        }
        int start=out.size();
        out.writeBytes(latin(xref+"trailer\n<< /Size "+(objects.size()+1)+" /Root "+root+" 0 R >>\nstartxref\n"+start+"\n%%EOF\n"));
        return out.toByteArray();
    }
    /** Generate a bounded raster preview from the exact source and versioned metadata. */
    static byte[] preview(Map<String,Object> record,byte[] data,int page) {
        var result=Media.process(str(record,"kind"),data,record);
        require(page>=0 && page<num(result.metadata(),"pageCount"));
        var image=new BufferedImage(980,1268,BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();
        try {
            g.scale(1.6,1.6);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(Color.WHITE); g.fillRect(0,0,613,793);
            g.drawImage(Media.clean(resource("mark.png")),23,8,23,26,null);
            g.setColor(new Color(Integer.parseInt(Media.COLORS.get(str(record,"category")),16)));
            g.setFont(new Font("SansSerif",Font.BOLD,9));
            g.drawString(str(record,"category"),52,18);
            g.drawString(Boolean.TRUE.equals(record.get("draft"))?"DRAFT / OWNER REVIEW":"ASSET ID: "+record.get("id")+" / SEQ: "+record.get("seq"),410,18);
            g.drawString("Created "+record.get("created")+"   Event "+record.get("event")+"   Updated "+record.get("updated"),52,32);
            g.drawLine(23,38,589,38);
            if(record.get("kind").equals("image") || "Fictional-Record.pdf".equals(Media.FIXTURES.get(digest(data)))) {
                if (record.get("kind").equals("text")) {
                    data=resource("samples/reading.png");
                    require(digest(data).equals("23becc5fe571ca690cc2237f6f176fd7c7272050b93db0fd09d382cea2ba71a0"));
                }
                var source=Media.clean(data);
                double factor=Math.min(566d/source.getWidth(),712d/source.getHeight());
                int w=(int)(source.getWidth()*factor),h=(int)(source.getHeight()*factor);
                g.drawImage(source,(612-w)/2,(812-h)/2,w,h,null);
            } else {
                g.setFont(new Font("Monospaced",Font.PLAIN,9));
                int y=66;
                for(String line:Media.wrap((String)((List<?>)result.metadata().get("pages")).get(page))) {
                    g.drawString(line,32,y); y+=15;
                }
            }
            g.setColor(new Color(0xA40E20)); g.fillRect(0,774,613,19);
            g.setColor(Color.WHITE); g.setFont(new Font("SansSerif",Font.BOLD,8));
            g.drawString("PRIVATE & CONFIDENTIAL - DO NOT SHARE OR REDISTRIBUTE",23,786);
            if(!Boolean.TRUE.equals(record.get("draft"))) g.drawString("PAGE UID: "+Media.uid(record,page+1),360,786);
            g.drawString((page+1)+" of "+result.metadata().get("pageCount"),539,786);
            return Media.png(image);
        } finally { g.dispose(); }
    }
}
