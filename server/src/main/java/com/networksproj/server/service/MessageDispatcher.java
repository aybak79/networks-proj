package com.networksproj.server.service;

import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.ObjectMapper;

@Service
public class MessageDispatcher {

    private final SessionService sessions;
    private final SimpMessagingTemplate messaging;
    private final ObjectMapper mapper;

    public MessageDispatcher(SessionService sessions, SimpMessagingTemplate messaging, ObjectMapper mapper) {
        this.sessions = sessions;
        this.messaging = messaging;
        this.mapper = mapper;
    }

    /** Pushes a message to a user over the raw socket (if open) AND over STOMP (if subscribed). */
    public void toUser(String username, Object message) {
        if (username == null) return;

        WebSocketSession raw = sessions.getSession(username);
        if (raw != null && raw.isOpen()) {
            sendRaw(raw, message);
        }

        try {
            messaging.convertAndSendToUser(username, "/queue/messages", message);
        } catch (Exception e) {
            // one failing delivery must never affect other clients
            System.out.println("Could not send over STOMP: " + e.getMessage());
        }
    }

    /** Sends JSON to one raw socket. Never throws, so one closed connection cannot hurt the others. */
    public void sendRaw(WebSocketSession session, Object message) {
        try {
            String json = mapper.writeValueAsString(message);

            synchronized (session) {
                if (session.isOpen()) {
                    session.sendMessage(new TextMessage(json));
                }
            }
        } catch (Exception e) {
            System.out.println("Could not send message: " + e.getMessage());
        }
    }
}