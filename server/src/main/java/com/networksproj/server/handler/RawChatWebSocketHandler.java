package com.networksproj.server.handler;

import com.networksproj.server.dto.ErrorMessage;
import com.networksproj.server.model.Message;
import com.networksproj.server.model.MessageType;
import com.networksproj.server.service.ChatService;
import com.networksproj.server.service.MessageDispatcher;
import com.networksproj.server.service.MetricsService;
import com.networksproj.server.service.PresenceService;
import com.networksproj.server.service.SessionService;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import org.springframework.scheduling.annotation.Scheduled;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.List;

@Component
public class RawChatWebSocketHandler extends TextWebSocketHandler {
    private final MetricsService metrics;
    private final SessionService sessions;
    private final Map<WebSocketSession, Long> lastSeen = new ConcurrentHashMap<>();
    private static final long PING_EVERY_MS = 3000;
    private static final long DEAD_AFTER_MS = 9000;
    private final ChatService chat;
    private final ObjectMapper mapper;
    private final MessageDispatcher dispatcher;
    private final PresenceService presence;

    public RawChatWebSocketHandler(MetricsService metrics, SessionService sessions,
                                   ChatService chat, ObjectMapper mapper,
                                   MessageDispatcher dispatcher, PresenceService presence) {
        this.metrics = metrics;
        this.sessions = sessions;
        this.chat = chat;
        this.mapper = mapper;
        this.dispatcher = dispatcher;
        this.presence = presence;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        lastSeen.put(session, System.currentTimeMillis());
        metrics.connectionOpened();
        System.out.println("Connected: " + authenticatedUser(session)
                + " (" + session.getId() + ")");
    }

    // Handles incoming messages.
    @Override
    protected void handleTextMessage(
            WebSocketSession session, TextMessage message) throws Exception {
          lastSeen.put(session, System.currentTimeMillis()); 
        String payload = message.getPayload();

        // Count the bytes received (every frame, valid or not).
        metrics.rawBytesProcessed(payload.getBytes(StandardCharsets.UTF_8).length);

        // The identity comes from the verified token, never from the message.
        String user = authenticatedUser(session);
        if (user == null) {
            sendError(session, null, "Not authenticated", null);
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }

        Message msg;

        // Convert JSON into a Message object.
        try {
            msg = mapper.readValue(payload, Message.class);
        } catch (Exception e) {
            sendError(session, null, "Invalid JSON", null);
            return;
        }

        if (msg == null || msg.getType() == null || msg.getFrom() == null) {
            sendError(session, null, "Type and sender are required", msg == null ? null : msg.getId());
            return;
        }

        // The sender field must match the logged-in user (no impersonation).
        if (!user.equals(msg.getFrom())) {
            sendError(session, user, "Sender does not match the logged-in user", msg.getId());
            return;
        }

        if (msg.getType() == MessageType.CHAT) {
            System.out.println("Received CHAT body from " + msg.getFrom() + " to " + msg.getTo() + ": " + msg.getBody());
        }

        // Handle the message according to its type.
        switch (msg.getType()) {
            case JOIN -> handleJoin(session, msg);
            case CHAT -> handleChat(session, msg);
            case DELIVERED -> handleDelivered(session, msg);
            default -> sendError(session, msg.getFrom(), "Invalid message type", msg.getId());
        }
    }

    // Registers a user and retrieves their missed messages.
    private void handleJoin(WebSocketSession session, Message msg)
            throws Exception {
        long joinStart = System.currentTimeMillis();
        if (msg.getFrom().isBlank()) {
            sendError(session, null, "Username cannot be empty", msg.getId());
            return;
        }

        // Validate the sync timestamp BEFORE registering or acknowledging.
        long since = 0;

        if (msg.getBody() != null) {
            try {
                since = Long.parseLong(msg.getBody());
            } catch (NumberFormatException e) {
                sendError(session, msg.getFrom(), "Invalid timestamp", msg.getId());
                return;
            }
        }

        sessions.register(msg.getFrom(), session);

        send(session, new Message(UUID.randomUUID().toString(), MessageType.ACK,
                "server", msg.getFrom(), "JOIN successful", System.currentTimeMillis()));

        // Retrieve messages missed while offline.
        List<Message> missedList = chat.missedMessages(msg.getFrom(), since);
        for (Message missed : missedList) {
            Message syncMessage = new Message(missed.getId(), MessageType.SYNC,
                    missed.getFrom(), missed.getTo(), missed.getBody(), missed.getTimestamp());
            send(session, syncMessage);
        }
        // Metric 3: time from JOIN received to the last SYNC sent.
        metrics.catchUp(System.currentTimeMillis() - joinStart, missedList.size());

        // Let everyone else know this user is online now.
        presence.announce(msg.getFrom(), true);
    }

    // Saves and delivers a chat message.
    private void handleChat(WebSocketSession session, Message msg)
            throws Exception {

        if (sessions.getSession(msg.getFrom()) != session) {
            sendError(session, msg.getFrom(), "Please JOIN first", msg.getId());
            return;
        }

        if (msg.getId() == null || msg.getTo() == null || msg.getBody() == null) {
            sendError(session, msg.getFrom(),
                    "CHAT requires an ID, recipient and body", msg.getId());
            return;
        }

        if (msg.getBody().length() > 2000) {
            sendError(session, msg.getFrom(), "Message too long (max 2000 characters)", msg.getId());
            return;
        }

        // The recipient must be a registered user.
        if (!chat.userExists(msg.getTo())) {
            sendError(session, msg.getFrom(), "User not found: " + msg.getTo(), msg.getId());
            return;
        }

        // Save the message before delivering it.
        Message saved = chat.saveIfNew(msg);

        if (saved == null) {
            // Duplicate: the message is already stored, so just re-confirm it.
            sendAck(session, msg);
            return;
        }

        // Count only new, accepted chat messages.
        metrics.rawMessageProcessed();

        // Deliver to the recipient over whichever protocol they are using (RAW and/or STOMP).
        dispatcher.toUser(saved.getTo(), saved);

        // Confirm that the server accepted the message.
        sendAck(session, msg);
    }

    // Receiver confirms a CHAT reached their device; tell the original sender.
    private void handleDelivered(WebSocketSession session, Message msg) throws Exception {
        if (msg.getBody() == null) {
            sendError(session, msg.getFrom(), "DELIVERED requires the message id in body", msg.getId());
            return;
        }

        Message original = chat.markDelivered(msg.getBody(), msg.getFrom());
        if (original == null) {
            sendError(session, msg.getFrom(), "Unknown message", msg.getId());
            return;
        }

        // The original sender may be on RAW or STOMP, so use the dispatcher.
        dispatcher.toUser(original.getFrom(), new Message(UUID.randomUUID().toString(), MessageType.DELIVERED,
                msg.getFrom(), original.getFrom(), original.getId(), System.currentTimeMillis()));
    }

    // Confirms that the server stored the message with this ID.
    // The ACK goes straight back on the connection that sent the message.
    private void sendAck(WebSocketSession session, Message original) {
        send(session, new Message(UUID.randomUUID().toString(), MessageType.ACK,
                "server", original.getFrom(), original.getId(), System.currentTimeMillis()));
    }

    // Sends an ERROR. ref is the id of the message that caused it (null if unknown).
    private void sendError(WebSocketSession session, String username, String reason, String ref) {
        send(session, ErrorMessage.of(username, reason, ref));
    }

    // Converts an object into JSON and sends it to this one socket.
    // The dispatcher catches errors so one closed connection doesn't affect the server.
    private void send(WebSocketSession session, Object msg) {
        dispatcher.sendRaw(session, msg);
    }

    // Reads the username that JwtHandshakeInterceptor stored after checking the token.
    private String authenticatedUser(WebSocketSession session) {
        Object user = session.getAttributes().get("username");
        return (user instanceof String s) ? s : null;
    }

    // A network error on one socket: close only that socket.
    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception)
            throws Exception {
        System.out.println("Transport error: " + exception.getMessage());
        if (session.isOpen()) {
            session.close(CloseStatus.SERVER_ERROR);
        }
    }

    // Removes a user when their connection closes.
    @Override
    public void afterConnectionClosed(
            WebSocketSession session, CloseStatus status) {
             if (lastSeen.remove(session) == null) return; 
        String user = sessions.remove(session);
        metrics.connectionClosed();

        // Only announce "offline" if they are not still connected another way (e.g. STOMP).
        if (user != null && !presence.isOnline(user)) {
            presence.announce(user, false);
        }
    }



@Override
protected void handlePongMessage(WebSocketSession session, PongMessage message) {
    lastSeen.put(session, System.currentTimeMillis());
}

@Scheduled(fixedRate = PING_EVERY_MS)
public void pingAll() {
    long now = System.currentTimeMillis();
    for (Map.Entry<WebSocketSession, Long> e : lastSeen.entrySet()) {
        WebSocketSession s = e.getKey();
        if (now - e.getValue() > DEAD_AFTER_MS) {
            System.out.println("No pong, dropping " + s.getId());
            afterConnectionClosed(s, CloseStatus.GOING_AWAY); // updates the count and presence now
            try { s.close(CloseStatus.GOING_AWAY); } catch (Exception ignored) {}
        } else {
            synchronized (s) {
                try { if (s.isOpen()) s.sendMessage(new PingMessage()); }
                catch (Exception ignored) {}
            }
        }
    }
}
}
