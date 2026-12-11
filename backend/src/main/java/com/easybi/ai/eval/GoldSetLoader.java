package com.easybi.ai.eval;

import com.easybi.common.ApiException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Gold sets: the files {@code classpath:eval/*.json} shipped with EasyBi, plus {@code *.json} in
 * {@code easybi.ai.eval.gold-set-dir} when set. A file's name (without {@code .json}) is its id and must match the
 * {@code id} inside. Files are checked when read ({@link #check}); a broken file is skipped with a warning.
 */
@Component
public class GoldSetLoader {

    private static final Logger log = LoggerFactory.getLogger(GoldSetLoader.class);
    static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_.-]{0,99}");
    static final int MAX_QUESTIONS = 500;

    private final JsonMapper json;
    private final EvalProperties properties;

    public GoldSetLoader(EvalProperties properties) {
        this.json = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        this.properties = properties;
    }

    /** Every readable gold set, by id. */
    public Map<String, GoldSet> all() {
        Map<String, GoldSet> sets = new TreeMap<>();
        try {
            for (Resource r : new PathMatchingResourcePatternResolver().getResources("classpath*:eval/*.json")) {
                try (InputStream in = r.getInputStream()) {
                    add(sets, r.getFilename(), in);
                }
            }
        } catch (IOException e) {
            log.warn("Could not list the built-in gold sets: {}", e.getMessage());
        }
        if (properties.goldSetDir() != null) {
            Path dir = Path.of(properties.goldSetDir());
            if (Files.isDirectory(dir)) {
                try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.json")) {
                    for (Path file : files) {
                        try (InputStream in = Files.newInputStream(file)) {
                            add(sets, file.getFileName().toString(), in);
                        }
                    }
                } catch (IOException e) {
                    log.warn("Could not read gold sets from {}: {}", dir, e.getMessage());
                }
            }
        }
        return sets;
    }

    public GoldSet get(String id) {
        GoldSet set = id == null ? null : all().get(id);
        if (set == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Gold set not found");
        }
        return set;
    }

    private void add(Map<String, GoldSet> sets, String fileName, InputStream in) {
        if (fileName == null || !fileName.endsWith(".json")) {
            return;
        }
        String id = fileName.substring(0, fileName.length() - ".json".length());
        try {
            GoldSet set = json.readValue(in, GoldSet.class);
            List<String> problems = check(set, id);
            if (!problems.isEmpty()) {
                log.warn("Gold set {} skipped: {}", fileName, String.join("; ", problems));
                return;
            }
            sets.putIfAbsent(id, set);
        } catch (JacksonException e) {
            log.warn("Gold set {} skipped: not valid JSON for a gold set ({})", fileName, e.getOriginalMessage());
        }
    }

    /** What is wrong with a gold set: ids, questions and expectations; empty when it is usable. */
    public static List<String> check(GoldSet set, String expectedId) {
        List<String> problems = new ArrayList<>();
        if (set.id() == null || !ID.matcher(set.id()).matches()) {
            problems.add("id must match " + ID.pattern());
        } else if (expectedId != null && !set.id().equals(expectedId)) {
            problems.add("id '" + set.id() + "' differs from the file name");
        }
        if (set.version() < 1) {
            problems.add("version must be 1 or more");
        }
        if (set.questions().isEmpty() || set.questions().size() > MAX_QUESTIONS) {
            problems.add("between 1 and " + MAX_QUESTIONS + " questions are needed");
        }
        Set<String> ids = new HashSet<>();
        for (GoldSet.Question q : set.questions()) {
            String where = "question " + q.id();
            if (q.id() == null || q.id().isBlank() || q.id().length() > 40 || !ids.add(q.id())) {
                problems.add("question ids must be unique, 1-40 characters (" + q.id() + ")");
            }
            if (q.question() == null || q.question().isBlank() || q.question().length() > 1000) {
                problems.add(where + ": the question must have 1-1000 characters");
            }
            if (q.difficulty() == null) {
                problems.add(where + ": difficulty is required");
            }
            if (q.expected() == null || q.expected().tables().isEmpty()) {
                problems.add(where + ": expected.tables is required");
                continue;
            }
            if (q.expected().dimensions().isEmpty() && q.expected().measures().isEmpty()
                    && q.expected().calculated().isEmpty()) {
                problems.add(where + ": expect at least one dimension, measure or calculated field");
            }
            List<String> columns = new ArrayList<>();
            q.expected().dimensions().forEach(d -> columns.add(d.column()));
            q.expected().measures().stream().filter(m -> m.column() != null).forEach(m -> columns.add(m.column()));
            q.expected().filters().forEach(f -> columns.add(f.column()));
            q.expected().having().stream().filter(h -> h.column() != null).forEach(h -> columns.add(h.column()));
            q.expected().calculated().forEach(c -> columns.addAll(c.columns()));
            for (String column : columns) {
                if (column == null || column.split("\\.").length < 2) {
                    problems.add(where + ": columns are written table.column (" + column + ")");
                }
            }
            if (q.expected().measures().stream().anyMatch(m -> m.aggregation() == null)) {
                problems.add(where + ": every expected measure needs an aggregation");
            }
            if (q.expected().filters().stream().anyMatch(f -> f.operator() == null)
                    || q.expected().having().stream().anyMatch(h -> h.operator() == null)) {
                problems.add(where + ": every filter and having condition needs an operator");
            }
            if (q.expected().topN() != null && (q.expected().topN().n() == null || q.expected().topN().n() < 1)) {
                problems.add(where + ": topN.n must be 1 or more");
            }
        }
        return problems;
    }
}
