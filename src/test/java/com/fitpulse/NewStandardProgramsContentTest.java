package com.fitpulse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fitpulse.service.ExerciseVideos;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Content checks for the eight programs of V40, the run-walk exercise and the new short videos. */
class NewStandardProgramsContentTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void newVideosAreConfirmedShortClips() {
        var videos = new ExerciseVideos(mapper);
        for (String code : List.of("stationary-bike", "stepper", "elliptical", "mountain-climber", "wall-sit", "overhead-triceps", "run-walk")) {
            var video = videos.find(code);
            assertThat(video).as(code).isNotNull();
            assertThat(video.durationSeconds()).as(code).isBetween(1, 90);
            assertThat(video.durationSource()).as(code).contains(video.url().substring(video.url().length() - 11));
        }
    }

    @Test
    void runWalkHasTheSameFieldsAsTheOtherExercises() throws Exception {
        JsonNode library = read("/content/exercises.json");
        Set<String> fields = new HashSet<>();
        library.get(0).fieldNames().forEachRemaining(fields::add);
        JsonNode runWalk = null;
        for (JsonNode exercise : library) if ("run-walk".equals(exercise.path("code").asText())) runWalk = exercise;
        assertThat(runWalk).isNotNull();
        Set<String> runWalkFields = new HashSet<>();
        runWalk.fieldNames().forEachRemaining(runWalkFields::add);
        assertThat(runWalkFields).isEqualTo(fields);
        assertThat(runWalk.path("name").asText()).isEqualTo("Бягане с интервали ходене");
    }

    @Test
    void migrationAddsEveryPlanWithExistingExercisesAndOutdoorCouchTo5k() throws Exception {
        String sql;
        try (InputStream stream = getClass().getResourceAsStream("/db/migration/V40__new_standard_training_programs.sql")) {
            sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        Set<String> codes = new HashSet<>();
        for (JsonNode exercise : read("/content/exercises.json")) codes.add(exercise.path("code").asText());
        JsonNode plans = mapper.readTree(java.nio.file.Path.of("docs/new-training-plans.json").toFile());
        int items = 0;
        for (JsonNode plan : plans) {
            assertThat(sql).contains("SELECT '" + plan.get("name").asText() + "','");
            for (JsonNode session : plan.get("sessions"))
                for (JsonNode item : session.get("items")) {
                    assertThat(codes).as(item.get("code").asText()).contains(item.get("code").asText());
                    items++;
                }
        }
        assertThat(sql.split("INSERT INTO program_templates\\(", -1)).hasSize(plans.size() + 1);
        assertThat(sql.split("INSERT INTO program_template_items\\(", -1)).hasSize(items + 1);
        assertThat(sql).contains("'От 0 до 5 км бягане 8 седмици','ENDURANCE','BEGINNER',4,'OUTDOOR'")
                .doesNotContain("DELETE", "UPDATE", "user_program");
    }

    private JsonNode read(String resource) throws Exception {
        try (InputStream stream = getClass().getResourceAsStream(resource)) {
            return mapper.readTree(stream);
        }
    }
}
