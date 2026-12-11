package com.easybi.metadataio;

import com.easybi.metadataio.ImportApi.Artifact;
import com.easybi.metadataio.ImportApi.Counts;
import com.easybi.metadataio.ImportApi.Format;
import com.easybi.metadataio.ImportApi.ImportJob;
import com.easybi.metadataio.ImportApi.ImportJobSummary;
import com.easybi.metadataio.ImportApi.Mode;
import com.easybi.metadataio.ImportApi.PlanRow;
import com.easybi.metadataio.ImportApi.Status;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** The import history (one row per dry run or apply, with its plan). */
@Repository
public class ImportJobRepository {

    private static final String SUMMARY = """
            select id, artifact, format, mode, status, applied, file_name, file_size, counts::text as counts, error,
                   username, started_at, finished_at
            from metadata_import_job
            where (cast(:userId as bigint) is null or user_id = :userId)
              and (cast(:artifact as text) is null or artifact = :artifact)
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public ImportJobRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Stores a finished job and returns it with its id. */
    ImportJob insert(ImportJob job, long userId) {
        long id = jdbc.sql("""
                        insert into metadata_import_job (artifact, format, mode, status, applied, file_name,
                                                         file_size, file_sha256, options, counts, plan, error,
                                                         user_id, username, started_at, finished_at)
                        values (?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb), cast(? as jsonb), ?, ?,
                                ?, ?, ?)
                        returning id""")
                .params(job.artifact().name(), job.format().name(), job.mode().name(), job.status().name(),
                        job.applied(), cap(job.fileName(), 300), job.fileSize(), job.fileSha256(),
                        json.writeValueAsString(job.options()), json.writeValueAsString(job.counts()),
                        json.writeValueAsString(job.plan()), cap(job.error(), 2000), userId, job.username(),
                        job.startedAt(), job.finishedAt())
                .query(Long.class).single();
        return find(id).orElseThrow();
    }

    /** Jobs newest first; {@code userId} null lists everyone's. */
    List<ImportJobSummary> list(Long userId, Artifact artifact, int page, int size) {
        return jdbc.sql(SUMMARY + " order by started_at desc, id desc limit :size offset :offset")
                .param("userId", userId).param("artifact", artifact == null ? null : artifact.name())
                .param("size", size).param("offset", (long) page * size)
                .query((rs, i) -> summary(rs)).list();
    }

    long count(Long userId, Artifact artifact) {
        return jdbc.sql("select count(*) from (" + SUMMARY + ") jobs")
                .param("userId", userId).param("artifact", artifact == null ? null : artifact.name())
                .query(Long.class).single();
    }

    Optional<ImportJob> find(long id) {
        return jdbc.sql("""
                        select id, artifact, format, mode, status, applied, file_name, file_size, file_sha256,
                               options::text as options, counts::text as counts, plan::text as plan, error, username,
                               started_at, finished_at, user_id
                        from metadata_import_job where id = ?""")
                .param(id)
                .query((rs, i) -> new ImportJob(rs.getLong("id"), Artifact.valueOf(rs.getString("artifact")),
                        Format.valueOf(rs.getString("format")), Mode.valueOf(rs.getString("mode")),
                        Status.valueOf(rs.getString("status")), rs.getBoolean("applied"), rs.getString("file_name"),
                        rs.getLong("file_size"), rs.getString("file_sha256"),
                        json.readValue(rs.getString("options"), new TypeReference<Map<String, Object>>() {
                        }), json.readValue(rs.getString("counts"), Counts.class), rs.getString("error"),
                        rs.getString("username"), rs.getObject("started_at", OffsetDateTime.class),
                        rs.getObject("finished_at", OffsetDateTime.class),
                        json.readValue(rs.getString("plan"), new TypeReference<List<PlanRow>>() {
                        })))
                .optional();
    }

    /** Who ran a job (null when the user was deleted). */
    Optional<Long> owner(long id) {
        return jdbc.sql("select user_id from metadata_import_job where id = ?").param(id)
                .query((rs, i) -> {
                    long userId = rs.getLong(1);
                    return rs.wasNull() ? -1L : userId;
                }).optional();
    }

    private ImportJobSummary summary(ResultSet rs) throws SQLException {
        return new ImportJobSummary(rs.getLong("id"), Artifact.valueOf(rs.getString("artifact")),
                Format.valueOf(rs.getString("format")), Mode.valueOf(rs.getString("mode")),
                Status.valueOf(rs.getString("status")), rs.getBoolean("applied"), rs.getString("file_name"),
                rs.getLong("file_size"), json.readValue(rs.getString("counts"), Counts.class), rs.getString("error"),
                rs.getString("username"), rs.getObject("started_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class));
    }

    private static String cap(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
