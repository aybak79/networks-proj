package com.networksproj.server.config;

import com.networksproj.server.service.MetricsService;
import com.networksproj.server.service.PresenceService;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import java.security.Principal;


@Component
public class StompMetricsListener {

    private final MetricsService metrics;
    private final PresenceService presence;

    public StompMetricsListener(MetricsService metrics, PresenceService presence) {
        this.metrics = metrics;
        this.presence = presence;
    }

    @EventListener
    public void onConnect(SessionConnectedEvent event) {
        metrics.connectionOpened();

        Principal user = event.getUser();
        if (user != null) {
            presence.announce(user.getName(), true);
        }
    }

    @EventListener
    public void onDisconnect(SessionDisconnectEvent event) {
        metrics.connectionClosed();

        Principal user = event.getUser();
        // Only announce "offline" if the user has no other connection (RAW or another STOMP tab).
        if (user != null && !presence.isOnlineExcludingStompSession(user.getName(), event.getSessionId())) {
            presence.announce(user.getName(), false);
        }
    }
}