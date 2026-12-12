package com.easybi.ai.learn;

import com.easybi.ai.learn.LearnApi.FeedbackRequest;
import com.easybi.ai.learn.LearnApi.MessageFeedback;
import com.easybi.identity.AppUser;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** A user rates the answers in their own conversations. */
@RestController
@RequestMapping("/api/conversations/{conversationId}/messages/{messageId}/feedback")
public class AskFeedbackController {

    private final AskFeedbackService feedback;

    public AskFeedbackController(AskFeedbackService feedback) {
        this.feedback = feedback;
    }

    @PutMapping
    public MessageFeedback rate(@AuthenticationPrincipal AppUser user, @PathVariable long conversationId,
                                @PathVariable long messageId, @RequestBody FeedbackRequest body) {
        return feedback.rate(user, conversationId, messageId, body);
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@AuthenticationPrincipal AppUser user, @PathVariable long conversationId,
                       @PathVariable long messageId) {
        feedback.remove(user, conversationId, messageId);
    }
}
