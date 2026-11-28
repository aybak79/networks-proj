package com.networksproj.server.controller;

import com.networksproj.server.dto.ConversationSummary;
import com.networksproj.server.model.Message;
import com.networksproj.server.model.MessageType;
import com.networksproj.server.security.CurrentUser;
import com.networksproj.server.service.ChatService;
import com.networksproj.server.service.MessageDispatcher;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class ConversationController {

    private final ChatService chat;
    private final MessageDispatcher dispatcher;

    public ConversationController(ChatService chat, MessageDispatcher dispatcher) {
        this.chat = chat;
        this.dispatcher = dispatcher;
    }

    @GetMapping("/conversations")
    public List<ConversationSummary> conversations(Principal principal,
                                                   @RequestParam(required = false) String user) {
        return chat.conversations(CurrentUser.resolve(principal, user));
    }

    // Called when the user opens a chat: marks the friend's messages as read and tells the friend.
    @PostMapping("/conversations/{friend}/read")
    public void markRead(Principal principal, @PathVariable String friend) {
        String me = CurrentUser.resolve(principal, null);
        int changed = chat.markRead(me, friend);

        if (changed > 0) {
            Message receipt = new Message(UUID.randomUUID().toString(), MessageType.READ,
                    me, friend, me, System.currentTimeMillis());
            // the dispatcher reaches the friend over RAW and STOMP
            dispatcher.toUser(friend, receipt);
        }
    }
}