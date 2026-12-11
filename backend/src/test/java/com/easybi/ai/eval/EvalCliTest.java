package com.easybi.ai.eval;

import com.easybi.ai.eval.EvalApi.RunView;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import com.easybi.identity.UserRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The command-line eval runner's exit statuses (the run itself is mocked). */
class EvalCliTest {

    private final EvalRunService runs = mock(EvalRunService.class);
    private final UserRepository users = mock(UserRepository.class);
    private final AppUser admin = new AppUser(1, "bi.admin", "Admin", "", true, EnumSet.of(Role.DATA_ADMIN));
    private final AppUser analyst = new AppUser(2, "ann", "Ann", "", true, EnumSet.of(Role.ANALYST));

    private EvalCli cli(String username, String output, Double minScore) {
        when(users.findByUsername("bi.admin")).thenReturn(Optional.of(admin));
        when(users.findByUsername("ann")).thenReturn(Optional.of(analyst));
        EvalProperties properties = new EvalProperties(null, null, new EvalProperties.Cli(" fixture_sales.v1 ",
                username, 7L, output, minScore, 5, false));
        return new EvalCli(runs, users, properties, JsonMapper.builder().build());
    }

    private static RunView run(String status, Object score) {
        Map<String, Object> metrics = score == null ? Map.of() : Map.of("meanDefinitionScore", score);
        return new RunView(3, "fixture_sales.v1", 1, status, 7L, "bi.admin", "OPENAI", "m", null, "ask-2",
                Map.of(), Map.of(), 1, 1, metrics, null, null, null, List.of());
    }

    @Test
    void aGoodRunExitsWithZeroAndIsWrittenOut(@TempDir Path dir) throws Exception {
        when(runs.runNow(any(), argThat(r -> r.goldSetId().equals("fixture_sales.v1") && r.workspaceId() == 7L
                && r.k() == 5 && !r.execute()))).thenReturn(run("SUCCEEDED", 0.8));
        Path out = dir.resolve("run.json");
        EvalCli cli = cli("bi.admin", out.toString(), 0.6);
        AtomicInteger status = new AtomicInteger(-1);
        cli.onExit(status::set);
        cli.run(null);
        assertThat(status.get()).isZero();
        assertThat(Files.readString(out)).contains("\"promptVersion\" : \"ask-2\"").contains("meanDefinitionScore");
    }

    @Test
    void lowScoresAndFailedRunsExitWithOne() {
        when(runs.runNow(any(), any())).thenReturn(run("SUCCEEDED", 0.4));
        assertThat(cli("bi.admin", null, 0.6).execute()).isEqualTo(1);
        when(runs.runNow(any(), any())).thenReturn(run("SUCCEEDED", null));
        assertThat(cli("bi.admin", null, 0.6).execute()).isEqualTo(1);
        assertThat(cli("bi.admin", null, null).execute()).isZero();
        when(runs.runNow(any(), any())).thenReturn(run("FAILED", 1.0));
        assertThat(cli("bi.admin", null, null).execute()).isEqualTo(1);
    }

    @Test
    void runsThatCannotStartExitWithTwo(@TempDir Path dir) {
        assertThat(cli(null, null, null).execute()).isEqualTo(2);
        assertThat(cli("ann", null, null).execute()).isEqualTo(2);
        assertThat(cli("nobody", null, null).execute()).isEqualTo(2);
        when(runs.runNow(any(), any())).thenThrow(new ApiException(HttpStatus.NOT_FOUND, "Gold set not found"));
        assertThat(cli("bi.admin", null, null).execute()).isEqualTo(2);
        org.mockito.Mockito.doReturn(run("SUCCEEDED", 1.0)).when(runs).runNow(any(), any());
        assertThat(cli("bi.admin", dir.resolve("missing").resolve("run.json").toString(), null).execute())
                .isEqualTo(2);
    }
}
