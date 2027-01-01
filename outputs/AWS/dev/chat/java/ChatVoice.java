import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import javax.sound.sampled.*;

/**
 * Local, fixed-vocabulary topic matching. Compare short-window spectral features using
 * dynamic time warping. No speech is persisted. The user confirms the topic in the UI.
 */
final class ChatVoice extends Dev {
    static final Map<String,String> PHRASES = Map.of(
            "rights","rights", "my rights","rights", "rights advisor","advisor",
            "form seven","form", "show me form seven","form", "review hearing","hearing",
            "rights notice","notice", "complaint","complaint", "make a complaint","complaint", "review panel","panel");
    private static final Map<String,List<double[]>> REFERENCES = new HashMap<>();
    private static final int FRAME = 400, HOP = 160, BANDS = 24;
    private static final double[] WINDOW = new double[FRAME], FILTER = new double[BANDS];
    static {
        for (int i=0; i<FRAME; i++) WINDOW[i] = 0.54 - 0.46 * Math.cos(2.0*Math.PI*i/(FRAME-1));
        for (int i=0; i<BANDS; i++) FILTER[i] = 2*Math.cos(2*Math.PI*(110*Math.pow(1.19,i))/16000);
    }
    static byte[] read(Path wave) throws Exception {
        require(Files.isRegularFile(wave) && Files.size(wave) <= 262144);
        try (var audio = AudioSystem.getAudioInputStream(wave.toFile())) {
            var format = audio.getFormat();
            require(format.getEncoding().equals(AudioFormat.Encoding.PCM_SIGNED) && !format.isBigEndian()
                    && format.getSampleSizeInBits()==16 && format.getChannels()==1 && format.getSampleRate()==16000);
            byte[] bytes = audio.readNBytes(192002);
            require(bytes.length >= 6400 && bytes.length <= 192000);
            return bytes;
        }
    }
    interface Launcher { Process start(ProcessBuilder command) throws IOException; }
    private static void run(Launcher launcher,String... command) throws Exception {
        var process = launcher.start(new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD));
        try { require(process.waitFor(15,TimeUnit.SECONDS) && process.exitValue()==0); }
        finally { process.destroy(); }
    }
    // Only fixed reference phrases reach the Mac synthesizer. No user audio leaves this JVM.
    static byte[] reference(String phrase) throws Exception {
        return reference(phrase,System.getenv("GEE_CHAT_VOICE_FIXTURES"),ProcessBuilder::start);
    }
    static byte[] reference(String phrase,String supplied,Launcher launcher) throws Exception {
        require(PHRASES.containsKey(phrase));
        if (supplied != null) {
            var directory = Path.of(supplied).toRealPath();
            var path = directory.resolve(phrase.replace(' ','-') + ".wav");
            if (!Files.exists(path)) path = directory.resolve(PHRASES.get(phrase) + ".wav");
            require(path.toRealPath().startsWith(directory));
            return read(path);
        }
        var dir = Files.createTempDirectory("gee-voice-");
        var aiff = dir.resolve("synthetic.aiff");
        var wave = dir.resolve("synthetic.wav");
        try {
            run(launcher,"/usr/bin/say","-v","Samantha","-o",aiff.toString(),phrase);
            run(launcher,"/usr/bin/afconvert",aiff.toString(),wave.toString(),"-f","WAVE","-d","LEI16@16000","-c","1");
            return read(wave);
        } finally {
            Files.deleteIfExists(aiff);
            Files.deleteIfExists(wave);
            Files.deleteIfExists(dir);
        }
    }

    private static List<double[]> features(byte[] pcm) {
        var samples = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        int peak = 0;
        for (int i=0; i<samples.limit(); i++) peak = Math.max(peak,Math.abs((int)samples.get(i)));
        var frames = new ArrayList<double[]>();
        if (peak < 140) return frames;
        var window = new double[FRAME];
        for (int offset=0; offset+FRAME<=samples.limit(); offset+=HOP) {
            double energy = 0;
            for (int i=0; i<FRAME; i++) {
                double value = samples.get(offset+i) / (double)peak;
                energy += value*value;
                window[i] = value * WINDOW[i];
            }
            if (energy < 0.015) continue;
            double sum = 0, norm = 0;
            var spectrum = new double[BANDS];
            for (int band=0; band<BANDS; band++) {
                double first=0, second=0;
                for (double value : window) {
                    double next = value + first * FILTER[band] - second;
                    second = first;
                    first = next;
                }
                spectrum[band] = Math.log(1e-6 + first*first + second*second - FILTER[band]*first*second);
                sum += spectrum[band];
            }
            for (int i=0; i<BANDS; i++) {
                spectrum[i] -= sum / BANDS;
                norm += spectrum[i]*spectrum[i];
            }
            if (norm > 1e-8) {
                for (int i=0; i<BANDS; i++) spectrum[i] /= Math.sqrt(norm);
                frames.add(spectrum);
            }
        }
        return frames;
    }

    private static double distance(List<double[]> query,List<double[]> example) {
        if (example.size()<8 || query.size()>3*example.size() || example.size()>3*query.size())
            return Double.POSITIVE_INFINITY;
        double[] previous = new double[example.size()+1];
        Arrays.fill(previous,Double.POSITIVE_INFINITY);
        previous[0] = 0;
        for (double[] frame : query) {
            double[] row = new double[previous.length];
            row[0] = Double.POSITIVE_INFINITY;
            for (int i=1; i<row.length; i++) {
                double cost = 1;
                double[] reference = example.get(i-1);
                for (int b=0; b<BANDS; b++) cost -= frame[b]*reference[b];
                row[i] = cost + Math.min(previous[i-1],Math.min(previous[i],row[i-1]) + 0.03);
            }
            previous = row;
        }
        return previous[example.size()] / Math.max(query.size(),example.size());
    }
    static synchronized String recognize(byte[] pcm) {
        require(pcm.length>=6400 && pcm.length<=192000 && pcm.length%2==0);
        var query = features(pcm);
        if (query.size()<8) return null;
        if (REFERENCES.isEmpty()) {
            for (var phrase : PHRASES.keySet()) {
                try { REFERENCES.put(phrase,features(reference(phrase))); }
                catch (InterruptedException stop) { Thread.currentThread().interrupt(); return null; }
                catch (Exception unavailable) { /* The topic selector remains available. */ }
            }
        }
        var scores = new HashMap<String,Double>();
        REFERENCES.forEach((phrase,example) -> scores.merge(PHRASES.get(phrase),distance(query,example),Math::min));
        var ranked = scores.entrySet().stream().sorted(Map.Entry.comparingByValue()).toList();
        if (ranked.isEmpty() || ranked.getFirst().getValue()>0.38 ||
                (ranked.size()>1 && ranked.get(1).getValue() - ranked.getFirst().getValue()<0.018)) return null;
        return ranked.getFirst().getKey();
    }
}
