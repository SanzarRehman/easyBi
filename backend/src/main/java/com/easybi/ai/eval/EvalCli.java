package com.easybi.ai.eval;

import com.easybi.ai.eval.EvalApi.RunRequest;
import com.easybi.ai.eval.EvalApi.RunView;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import com.easybi.identity.UserRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.IntConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs one eval at startup and exits, for CI or a terminal (the AI provider must be configured as usual):
 * <pre>
 * java -jar easybi-backend.jar --spring.main.web-application-type=none \
 *      --easybi.ai.eval.cli.gold-set=bpa_final_1.v1 --easybi.ai.eval.cli.username=bi.admin \
 *      --easybi.ai.eval.cli.workspace-id=1 --easybi.ai.eval.cli.output=eval-run.json \
 *      --easybi.ai.eval.cli.min-definition-score=0.6
 * </pre>
 * The exit status is 0 when the run finished and met the minimum score, 1 when it did not, 2 when it could not
 * start. The run is stored like any other, so it also shows up in {@code GET /api/ai/eval/runs}.
 */
@Component
@ConditionalOnProperty("easybi.ai.eval.cli.gold-set")
public class EvalCli implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(EvalCli.class);

    private final EvalRunService runs;
    private final UserRepository users;
    private final EvalProperties.Cli cli;
    private final JsonMapper json;
    private IntConsumer exit = System::exit;

    public EvalCli(EvalRunService runs, UserRepository users, EvalProperties properties, JsonMapper json) {
        this.runs = runs;
        this.users = users;
        this.cli = properties.cli();
        this.json = json;
    }

    void onExit(IntConsumer exit) {
        this.exit = exit;
    }

    @Override
    public void run(ApplicationArguments args) {
        exit.accept(execute());
    }

    /** Runs the eval and returns the exit status. */
    int execute() {
        AppUser user = cli.username() == null ? null : users.findByUsername(cli.username()).orElse(null);
        if (user == null || !(user.hasRole(Role.PLATFORM_ADMIN) || user.hasRole(Role.DATA_ADMIN))) {
            log.error("easybi.ai.eval.cli.username must name a PLATFORM_ADMIN or DATA_ADMIN user");
            return 2;
        }
        RunView run;
        try {
            run = runs.runNow(user, new RunRequest(cli.goldSet(), cli.workspaceId(), null, null, cli.k(),
                    cli.execute(), null));
        } catch (RuntimeException e) {
            log.error("The eval run could not start: {}", e.getMessage());
            return 2;
        }
        Object score = run.metrics() == null ? null : run.metrics().get("meanDefinitionScore");
        log.info("Eval run {} of {} finished: {}; metrics {}", run.id(), run.goldSetId(), run.status(),
                run.metrics());
        if (cli.output() != null) {
            try {
                Files.writeString(Path.of(cli.output()), json.writer().with(SerializationFeature.INDENT_OUTPUT)
                        .writeValueAsString(run));
            } catch (IOException e) {
                log.error("Could not write {}: {}", cli.output(), e.getMessage());
                return 2;
            }
        }
        if (!"SUCCEEDED".equals(run.status())) {
            return 1;
        }
        if (cli.minDefinitionScore() != null
                && (!(score instanceof Number n) || n.doubleValue() < cli.minDefinitionScore())) {
            log.error("Mean definition score {} is below the minimum {}", score, cli.minDefinitionScore());
            return 1;
        }
        return 0;
    }
}
