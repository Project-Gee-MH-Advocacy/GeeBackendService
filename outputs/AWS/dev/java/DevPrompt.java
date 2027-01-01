import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.util.List;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Only these fixed prompts ship in the DEV watcher. Practice topics stay local. */
enum DevPrompt {
    SELECTION("selection",1), PROBE("probe",1), LIBRARY("library",1),
    MAP("library-map",2), QUIET("library-quiet",2), BOOK("library-book",2);

    final String path;
    final List<String> parts;

    DevPrompt(String name,int count) {
        path = "prompts/" + name + ".md";
        parts = read(path,count);
    }

    // Each paragraph represents one field. Never silently shift a missing field into another slot.
    static List<String> read(String path,int count) {
        try {
            String text = UTF_8.newDecoder().decode(ByteBuffer.wrap(Dev.resource(path))).toString().replace("\r\n","\n");
            if (text.endsWith("\n")) text = text.substring(0,text.length()-1);
            var fields = List.of(text.split("\n\n",-1));
            if (fields.size() != count || fields.stream().anyMatch(s -> s.isBlank() || !s.equals(s.strip())
                    || s.contains("\uFEFF") || s.chars().anyMatch(Character::isISOControl)))
                throw new IllegalArgumentException("Invalid DEV prompt fields in " + path);
            return fields;
        } catch (CharacterCodingException error) {
            throw new IllegalArgumentException("Invalid UTF-8 in " + path,error);
        }
    }
}
