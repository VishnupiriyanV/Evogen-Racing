package evogen.common;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The shared simulation must give bit-identical results on every machine, so the common module uses
 * integer / fixed-point maths only and never depends on the rendering library.
 */
class DeterminismRulesTest {
    private static final Path SOURCES = Path.of("src/main/java");
    private static final Pattern FLOATING = Pattern.compile("\\b(float|double|Float|Double)\\b");
    private static final Pattern COMMENTS_AND_STRINGS =
            Pattern.compile("//[^\\n]*|/\\*.*?\\*/|\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])'", Pattern.DOTALL);

    @Test
    void noFloatingPointInCommonSources() throws IOException {
        assertEquals(List.of(), offenders(FLOATING));
    }

    @Test
    void commonDoesNotDependOnTheRenderer() throws IOException {
        assertEquals(List.of(), offenders(Pattern.compile("\\bcom\\.badlogic\\b")));
    }

    private static List<String> offenders(Pattern pattern) throws IOException {
        List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(SOURCES)) {
            for (Path file : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                String code = COMMENTS_AND_STRINGS.matcher(Files.readString(file)).replaceAll(" ");
                if (pattern.matcher(code).find()) found.add(SOURCES.relativize(file).toString());
            }
        }
        return found;
    }
}
