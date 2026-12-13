package com.easybi.embed;

import com.easybi.dashboard.DashboardApi.DashboardRun;
import com.easybi.dashboard.DashboardApi.RunRequest;
import com.easybi.embed.EmbedApi.EmbedDashboard;
import com.easybi.embed.EmbedApi.EmbedReport;
import com.easybi.embed.EmbedApi.ReportRunRequest;
import com.easybi.embed.EmbedTokenService.Grant;
import com.easybi.query.QueryResult;
import com.easybi.share.ShareApi.ItemType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * The anonymous side of public embeds (no session, no CSRF: see {@link EmbedSecurityConfig}). The token travels in
 * the {@value #TOKEN_HEADER} header, never in the API URL, and must belong to the item in the path. Every answer
 * carries {@code frame-ancestors} from the token ({@code 'none'} until it is checked) and is never cached.
 */
@RestController
public class PublicEmbedController {

    public static final String TOKEN_HEADER = "X-Embed-Token";
    static final String FRAME_HEADER = "X-Embed-Frame-Ancestors";

    private final EmbedTokenService tokens;
    private final PublicEmbedService embeds;
    private final FramePolicy frames;

    public PublicEmbedController(EmbedTokenService tokens, PublicEmbedService embeds, FramePolicy frames) {
        this.tokens = tokens;
        this.embeds = embeds;
        this.frames = frames;
    }

    @GetMapping("/api/embed/public/dashboards/{id}")
    public EmbedDashboard dashboard(@PathVariable long id, @RequestHeader(value = TOKEN_HEADER, required = false)
                                    String token, HttpServletResponse response) {
        return embeds.dashboard(grant(token, ItemType.DASHBOARD, id, response));
    }

    @PostMapping("/api/embed/public/dashboards/{id}/run")
    public DashboardRun runDashboard(@PathVariable long id, @RequestHeader(value = TOKEN_HEADER, required = false)
                                     String token, @RequestBody(required = false) RunRequest body,
                                     HttpServletResponse response) {
        return embeds.runDashboard(grant(token, ItemType.DASHBOARD, id, response), body);
    }

    @GetMapping("/api/embed/public/reports/{id}")
    public EmbedReport report(@PathVariable long id, @RequestHeader(value = TOKEN_HEADER, required = false)
                              String token, HttpServletResponse response) {
        return embeds.report(grant(token, ItemType.REPORT, id, response));
    }

    @PostMapping("/api/embed/public/reports/{id}/run")
    public QueryResult runReport(@PathVariable long id, @RequestHeader(value = TOKEN_HEADER, required = false)
                                 String token, @RequestBody(required = false) ReportRunRequest body,
                                 HttpServletResponse response) {
        return embeds.runReport(grant(token, ItemType.REPORT, id, response), body);
    }

    /**
     * For the web server in front of the app (nginx {@code auth_request}): the {@code frame-ancestors} of the embed
     * page in {@code X-Original-URI}, as the {@value #FRAME_HEADER} header of an empty 204.
     */
    @GetMapping("/api/embed/frame-policy")
    public ResponseEntity<Void> framePolicy(@RequestHeader(value = "X-Original-URI", required = false) String uri) {
        return ResponseEntity.status(HttpStatus.NO_CONTENT).header(FRAME_HEADER, frames.forPage(uri))
                .header("Cache-Control", "no-store").build();
    }

    private Grant grant(String token, ItemType type, long id, HttpServletResponse response) {
        headers(response, FramePolicy.NONE);
        Grant grant = tokens.resolve(token, type, id, true);
        headers(response, FramePolicy.forToken(grant.allowedOrigins()));
        return grant;
    }

    private static void headers(HttpServletResponse response, String frameAncestors) {
        response.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors " + frameAncestors);
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Referrer-Policy", "no-referrer");
    }
}
