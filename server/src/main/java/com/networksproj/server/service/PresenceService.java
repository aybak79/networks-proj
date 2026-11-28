package com.networksproj.server.service;

import com.networksproj.server.model.Message;
import com.networksproj.server.model.MessageType;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.stereotype.Service;

import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

@Service
public class PresenceService {

    private final SessionService sessions;
    private final SimpUserRegistry stompUsers;
    private final MessageDispatcher dispatcher;

    public PresenceService(SessionService sessions, SimpUserRegistry stompUsers, MessageDispatcher dispatcher) {
        this.sessions = sessions;
        this.stompUsers = stompUsers;
        this.dispatcher = dispatcher;
    }

    public boolean isOnline(String username) {
        return isOnlineExcludingStompSession(username, null);
    }

    public boolean isOnlineExcludingStompSession(String username, String closingSessionId) {
        if (sessions.isOnline(username)) return true;

        SimpUser user = stompUsers.getUser(username);
        if (user == null) return false;
        return user.getSessions().stream()
                .anyMatch(s -> closingSessionId == null || !s.getId().equals(closingSessionId));
    }

    public Set<String> onlineUsers() {
        Set<String> result = new TreeSet<>();
        for (String name : sessions.getOnlineUsers()) {
            if (sessions.isOnline(name)) result.add(name);
        }
        for (SimpUser user : stompUsers.getUsers()) {
            if (user.hasSessions()) result.add(user.getName());
        }
        return result;
    }

    public void announce(String username, boolean online) {
        Message presence = new Message(UUID.randomUUID().toString(), MessageType.PRESENCE,
                username, null, online ? "ONLINE" : "OFFLINE", System.currentTimeMillis());

        for (String other : onlineUsers()) {
            if (!other.equals(username)) {
                dispatcher.toUser(other, presence);
            }
        }
    }
}