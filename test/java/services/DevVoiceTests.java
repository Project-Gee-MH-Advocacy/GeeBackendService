import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import javax.sound.sampled.*;

/** Deterministic PCM signals. No microphone or native synthesis is used. */
public final class DevVoiceTests extends DevOfflineTests {
    static byte[] tone(int hz,int samples) {
        ByteBuffer signal=ByteBuffer.allocate(samples*2).order(ByteOrder.LITTLE_ENDIAN);
        for (int i=0;i<samples;i++) signal.putShort((short)(12000*Math.sin(2*Math.PI*hz*i/16000)));
        return signal.array();
    }
    static void audio(Path file,AudioFormat format,byte[] content) throws IOException {
        try (var stream=new AudioInputStream(new ByteArrayInputStream(content),format,content.length/format.getFrameSize())) {
            AudioSystem.write(stream,format.isBigEndian()?AudioFileFormat.Type.AIFF:AudioFileFormat.Type.WAVE,file.toFile());
        }
    }
    static void wave(Path file,byte[] pcm) throws IOException {
        audio(file,new AudioFormat(16000,16,1,true,false),pcm);
    }
    static final class Synth extends Process implements ChatVoice.Launcher {
        int status,launches,cleanups;
        boolean timeout;
        Path directory;
        @Override public Process start(ProcessBuilder builder) throws IOException {
            var args=builder.command();
            eq(builder.redirectError(),ProcessBuilder.Redirect.DISCARD);
            if (++launches==1) {
                eq(args.getFirst(),"/usr/bin/say"); eq(args.getLast(),"rights");
                Path path=Path.of(args.get(4)); directory=path.getParent();
                Files.writeString(path,"synthetic");
            } else {
                eq(args.getFirst(),"/usr/bin/afconvert");
                check(Files.isRegularFile(Path.of(args.get(1))));
                wave(Path.of(args.get(2)),tone(450,4000));
            }
            return this;
        }
        @Override public int exitValue() { return status; }
        @Override public int waitFor() { return status; }
        @Override public boolean waitFor(long time,TimeUnit unit) { eq(time,15L); eq(unit,TimeUnit.SECONDS); return !timeout; }
        @Override public void destroy() { cleanups++; }
        @Override public InputStream getInputStream() { throw new UnsupportedOperationException(); }
        @Override public InputStream getErrorStream() { throw new UnsupportedOperationException(); }
        @Override public OutputStream getOutputStream() { throw new UnsupportedOperationException(); }
    }
    static void formats(Path work) throws Exception {
        Path file=work.resolve("voice.wav");
        denied(()->ChatVoice.read(file));
        Files.write(file,new byte[262145]); denied(()->ChatVoice.read(file));
        for (AudioFormat format:List.of(new AudioFormat(16000,8,1,false,false),new AudioFormat(16000,16,1,true,true),
                new AudioFormat(16000,24,1,true,false),new AudioFormat(16000,16,2,true,false),new AudioFormat(8000,16,1,true,false))) {
            audio(file,format,new byte[12000]); denied(()->ChatVoice.read(file));
        }
        for (int bytes:List.of(6398,192002)) {
            wave(file,new byte[bytes]); denied(()->ChatVoice.read(file));
        }
        var sample=tone(450,4000);
        wave(file,sample); check(Arrays.equals(sample,ChatVoice.read(file)));
        denied(()->ChatVoice.reference("free text"));
        var ok=new Synth();
        check(Arrays.equals(sample,ChatVoice.reference("rights",null,ok)));
        eq(ok.cleanups,2); check(!Files.exists(ok.directory));
        for (boolean timeout:List.of(true,false)) {
            var failure=new Synth(); failure.timeout=timeout; failure.status=1;
            denied(()->ChatVoice.reference("rights",null,failure));
            eq(failure.cleanups,1); check(!Files.exists(failure.directory));
        }
    }
    static void recognize(Path work,String mode) throws Exception {
        Path dir=Files.createDirectory(work.resolve("voice"));
        byte[] sample=tone(440,4000);
        eq(ChatVoice.recognize(sample),null);
        var spike=new byte[8000]; spike[799]=120;
        eq(ChatVoice.recognize(spike),null);
        wave(dir.resolve("rights.wav"),sample);
        check(Arrays.equals(ChatVoice.reference("my rights"),sample));
        switch(mode) {
            case "single" -> {
                eq(ChatVoice.recognize(sample),"rights");
                eq(ChatVoice.recognize(tone(440,20000)),null);
                eq(ChatVoice.recognize(tone(3200,4000)),null);
            }
            case "ambiguous" -> {
                wave(dir.resolve("complaint.wav"),sample);
                eq(ChatVoice.recognize(sample),null);
            }
            case "many" -> {
                wave(dir.resolve("complaint.wav"),tone(1000,4000));
                wave(dir.resolve("form.wav"),new byte[8000]);
                wave(dir.resolve("notice.wav"),tone(900,20000));
                eq(ChatVoice.recognize(sample),"rights");
                eq(ChatVoice.recognize(tone(1000,4000)),"complaint");
            }
            default -> throw new AssertionError(mode);
        }
    }
    public static void main(String[] args) throws Exception {
        if (args.length==0) {
            for (String mode:List.of("single","ambiguous","many")) isolated(DevVoiceTests.class,mode,false);
            System.out.println("PASS DEV audio formats, recognition and synthesis lifecycle");
            return;
        }
        Path work=Path.of(args[1]);
        check(Files.isSameFile(work,Path.of(".")) && Path.of(System.getenv("GEE_CHAT_VOICE_FIXTURES")).equals(work.resolve("voice")));
        if (args[0].equals("single")) formats(work);
        recognize(work,args[0]);
    }
}
