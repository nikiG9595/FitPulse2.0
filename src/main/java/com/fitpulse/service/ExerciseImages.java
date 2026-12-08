package com.fitpulse.service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component("exerciseImages")
public class ExerciseImages {
    public record Frame(String path, String labelKey) {}

    // Exercises without their own photos yet borrow those of a similar one. Own files, once added, win.
    private static final Map<String, String> BORROWED = Map.of("run-walk", "fast-walk");

    private final ConcurrentHashMap<String, List<Frame>> frames = new ConcurrentHashMap<>();

    public List<Frame> forCode(String code) {
        if (code == null || !code.matches("[a-z0-9-]+")) return List.of();
        return frames.computeIfAbsent(code, key -> {
            var own = findFrames(key);
            return own.isEmpty() && BORROWED.containsKey(key) ? findFrames(BORROWED.get(key)) : own;
        });
    }

    private static List<Frame> findFrames(String code) {
        return Stream.of("start", "finish", "hold")
                .flatMap(position -> Stream.of("webp", "png")
                        .map(extension -> "/images/exercises/" + code + "-" + position + "." + extension)
                        .filter(path -> new ClassPathResource("static" + path).exists())
                        .limit(1)
                        .map(path -> new Frame(path, "exercise.image." + position)))
                .toList();
    }
}
