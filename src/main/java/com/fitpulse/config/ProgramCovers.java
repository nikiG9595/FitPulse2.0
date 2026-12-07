package com.fitpulse.config;

import com.fitpulse.model.entity.ProgramTemplate;
import com.fitpulse.model.entity.UserProgram;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cover photo of a standard training program. A program gets its own cover when a file named after it
 * (see {@link #slug(String)}) is in static/images/programs; until then every card shows the shared FitPulse photo.
 */
@Component("programCovers")
public class ProgramCovers {
    static final String FALLBACK = "/images/pwa/fitness-hero.jpg";
    private static final List<String> EXTENSIONS = List.of(".webp", ".jpg", ".png");
    private static final Map<Character, String> LATIN = Map.ofEntries(
            Map.entry('а', "a"), Map.entry('б', "b"), Map.entry('в', "v"), Map.entry('г', "g"), Map.entry('д', "d"),
            Map.entry('е', "e"), Map.entry('ж', "zh"), Map.entry('з', "z"), Map.entry('и', "i"), Map.entry('й', "y"),
            Map.entry('к', "k"), Map.entry('л', "l"), Map.entry('м', "m"), Map.entry('н', "n"), Map.entry('о', "o"),
            Map.entry('п', "p"), Map.entry('р', "r"), Map.entry('с', "s"), Map.entry('т', "t"), Map.entry('у', "u"),
            Map.entry('ф', "f"), Map.entry('х', "h"), Map.entry('ц', "ts"), Map.entry('ч', "ch"), Map.entry('ш', "sh"),
            Map.entry('щ', "sht"), Map.entry('ъ', "a"), Map.entry('ь', "y"), Map.entry('ю', "yu"), Map.entry('я', "ya"));
    private final Map<String, String> found = new ConcurrentHashMap<>();

    public String of(ProgramTemplate template) {
        return template == null ? FALLBACK : found.computeIfAbsent(slug(template.getName()), ProgramCovers::find);
    }

    public String of(UserProgram program) {
        return of(program.getSourceTemplate());
    }

    /** "Сила с щанга 4 дни" → "sila-s-shtanga-4-dni" (Bulgarian streamlined transliteration). */
    public static String slug(String name) {
        StringBuilder out = new StringBuilder();
        for (char c : name.toLowerCase(Locale.ROOT).toCharArray()) {
            String latin = LATIN.get(c);
            if (latin != null) out.append(latin);
            else if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) out.append(c);
            else out.append('-');
        }
        return out.toString().replaceAll("-+", "-").replaceAll("^-|-$", "");
    }

    private static String find(String slug) {
        for (String extension : EXTENSIONS) {
            String path = "/images/programs/" + slug + extension;
            if (new ClassPathResource("static" + path).exists()) return path;
        }
        return FALLBACK;
    }
}
