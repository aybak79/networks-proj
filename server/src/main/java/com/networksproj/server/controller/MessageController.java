package com.networksproj.server.controller;

import com.networksproj.server.model.Message;
import com.networksproj.server.security.CurrentUser;
import com.networksproj.server.service.ChatService;
import com.networksproj.server.service.MetricsService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.List;

@RestController
@RequestMapping("/api")
public class MessageController {

    private final ChatService chat;
    private final MetricsService metrics;

    public MessageController(ChatService chat, MetricsService metrics) {
        this.chat = chat;
        this.metrics = metrics;
    }

    @GetMapping("/messages")
    public List<Message> history(Principal principal,
                                 @RequestParam("with") String peer,
                                 @RequestParam(required = false) String user,
                                 @RequestParam(defaultValue = "0") long since) {
        String me = CurrentUser.resolve(principal, user);
        if (peer.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "with is required");
        }
        return chat.history(me, peer, since);
    }

    // STOMP's version of RAW's JOIN/SYNC: every message sent to me since `since`.
    // Also records the catch-up time for the metrics page (Metric 3).
    @GetMapping("/sync")
    public List<Message> sync(Principal principal,
                              @RequestParam(required = false) String user,
                              @RequestParam(defaultValue = "0") long since) {
        long start = System.currentTimeMillis();
        String me = CurrentUser.resolve(principal, user);
        List<Message> missed = chat.missedMessages(me, since);
        metrics.catchUp(System.currentTimeMillis() - start, missed.size());
        return missed;
    }
}