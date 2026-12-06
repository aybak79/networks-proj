package com.networksproj.server.controller;

import java.security.Principal;

import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Controller;
import com.networksproj.server.dto.ErrorMessage;
import com.networksproj.server.model.Message;
import com.networksproj.server.model.MessageType;
import com.networksproj.server.service.ChatService;
import com.networksproj.server.service.MessageDispatcher;
import com.networksproj.server.service.MetricsService;
import java.util.UUID;

@Controller
public class ChatController {
    private final ChatService chatService;
    private final SimpMessagingTemplate messaging;
    private final MetricsService metrics;
    private final MessageDispatcher dispatcher;

    public ChatController(ChatService chatService, SimpMessagingTemplate messaging,
                          MetricsService metrics, MessageDispatcher dispatcher) {
        this.chatService = chatService;
        this.messaging = messaging;
        this.metrics = metrics;
        this.dispatcher = dispatcher;
    }

    @MessageMapping("/chat.send")
    public void send(@Payload Message msg, Principal principal) {
        if (principal == null) return;
        String sender = principal.getName();
        System.out.println("Received CHAT body from " + sender + " to " + msg.getTo() + ": " + msg.getBody());

        if (msg.getId() == null || msg.getTo() == null) {
            sendError(sender, "id and to are required", msg.getId());
            return;
        }

        if (msg.getBody() == null) {
            sendError(sender, "CHAT requires a body", msg.getId());
            return;
        }

        if (msg.getBody().length() > 2000) {
            sendError(sender, "Message too long (max 2000 characters)", msg.getId());
            return;
        }

        // The recipient must be a registered user.
        if (!chatService.userExists(msg.getTo())) {
            sendError(sender, "User not found: " + msg.getTo(), msg.getId());
            return;
        }

        msg.setFrom(sender);
        msg.setType(MessageType.CHAT);

        Message saved = chatService.saveIfNew(msg);
        if (saved != null) {
            metrics.stompMessageProcessed();
            // Deliver over whichever protocol the recipient is using (RAW and/or STOMP).
            dispatcher.toUser(saved.getTo(), saved);
        }

        // The ACK goes straight back on the sender's own STOMP connection.
        messaging.convertAndSendToUser(sender, "/queue/messages",
                new Message(UUID.randomUUID().toString(), MessageType.ACK, "server", sender,
                        msg.getId(), System.currentTimeMillis()));
    }

    // ref = id of the message that caused the error (may be null)
    private void sendError(String user, String reason, String ref) {
        messaging.convertAndSendToUser(user, "/queue/messages", ErrorMessage.of(user, reason, ref));
    }

    @MessageMapping("/chat.delivered")
    public void delivered(@Payload Message msg, Principal principal) {
        if (principal == null || msg.getBody() == null) return;
        String receiver = principal.getName();

        Message original = chatService.markDelivered(msg.getBody(), receiver);
        if (original == null) return;

        // The original sender may be on RAW or STOMP, so use the dispatcher.
        dispatcher.toUser(original.getFrom(),
                new Message(UUID.randomUUID().toString(), MessageType.DELIVERED,
                        receiver, original.getFrom(), original.getId(), System.currentTimeMillis()));
    }
}
