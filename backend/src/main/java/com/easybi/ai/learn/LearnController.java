package com.easybi.ai.learn;

import com.easybi.ai.learn.LearnApi.ExampleRequest;
import com.easybi.ai.learn.LearnApi.ExampleStatus;
import com.easybi.ai.learn.LearnApi.ExampleUpdate;
import com.easybi.ai.learn.LearnApi.ExampleView;
import com.easybi.ai.learn.LearnApi.FeedbackStatus;
import com.easybi.ai.learn.LearnApi.FeedbackView;
import com.easybi.ai.learn.LearnApi.PromoteRequest;
import com.easybi.ai.learn.LearnApi.Rating;
import com.easybi.ai.learn.LearnApi.ReviewRequest;
import com.easybi.common.PageResult;
import com.easybi.identity.AppUser;
import com.easybi.knowledge.KnowledgeController;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Stewards: ratings of Ask's answers and the verified examples made from them (/api/knowledge). */
@RestController
@RequestMapping("/api/knowledge")
@PreAuthorize(KnowledgeController.STEWARDS)
public class LearnController {

    private final AskFeedbackService feedback;
    private final AskExampleService examples;

    public LearnController(AskFeedbackService feedback, AskExampleService examples) {
        this.feedback = feedback;
        this.examples = examples;
    }

    @GetMapping("/feedback")
    public PageResult<FeedbackView> feedback(@RequestParam(required = false) FeedbackStatus status,
                                             @RequestParam(required = false) Rating rating,
                                             @RequestParam(required = false) Long workspaceId,
                                             @RequestParam(defaultValue = "0") int page,
                                             @RequestParam(defaultValue = "25") int size) {
        return feedback.list(status, rating, workspaceId, page, size);
    }

    @GetMapping("/feedback/{id}")
    public FeedbackView feedback(@PathVariable long id) {
        return feedback.get(id);
    }

    @PostMapping("/feedback/{id}/review")
    public FeedbackView review(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                               @RequestBody(required = false) ReviewRequest body) {
        return feedback.review(user, id, body == null ? null : body.note());
    }

    @PostMapping("/feedback/{id}/example")
    @ResponseStatus(HttpStatus.CREATED)
    public FeedbackView promote(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                @RequestBody(required = false) PromoteRequest body) {
        return feedback.promote(user, id, body);
    }

    @GetMapping("/examples")
    public PageResult<ExampleView> examples(@RequestParam(required = false) Long workspaceId,
                                            @RequestParam(required = false) ExampleStatus status,
                                            @RequestParam(required = false) String q,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "25") int size) {
        return examples.list(workspaceId, status, q, page, size);
    }

    @GetMapping("/examples/{id}")
    public ExampleView example(@PathVariable long id) {
        return examples.get(id);
    }

    @PostMapping("/examples")
    @ResponseStatus(HttpStatus.CREATED)
    public ExampleView create(@AuthenticationPrincipal AppUser user, @RequestBody ExampleRequest body) {
        return examples.create(user, body);
    }

    @PatchMapping("/examples/{id}")
    public ExampleView update(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                              @RequestBody ExampleUpdate body) {
        return examples.update(user, id, body);
    }

    @DeleteMapping("/examples/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        examples.delete(user, id);
    }
}
