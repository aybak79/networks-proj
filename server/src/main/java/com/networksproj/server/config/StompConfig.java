package com.networksproj.server.config;

import com.networksproj.server.service.JwtService;
import com.networksproj.server.service.MetricsService;

import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@Configuration
@EnableWebSocketMessageBroker
public class StompConfig implements WebSocketMessageBrokerConfigurer {

    private final JwtService jwt;
    private final MetricsService metrics;

    // Spring injects both because they are @Service beans
    public StompConfig(JwtService jwt, MetricsService metrics) {
        this.jwt = jwt;
        this.metrics = metrics;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws-stomp")
                .setAllowedOriginPatterns("*");
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic", "/queue")
                .setHeartbeatValue(new long[]{3000, 3000})  
                .setTaskScheduler(stompHeartbeatScheduler());
        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");
    }

    // Runs on every frame the client sends; we only act on CONNECT.
    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                StompHeaderAccessor accessor =
                        MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);

                // Count every STOMP frame the client sends (CONNECT, SUBSCRIBE, SEND, ...),
                // headers included, like the raw handler counts every frame it receives.
                if (accessor != null && accessor.getCommand() != null) {
                    metrics.stompBytesProcessed(frameSize(message, accessor));
                }

                if (accessor != null && StompCommand.CONNECT.equals(accessor.getCommand())) {

                    // The token travels in a STOMP header: Authorization: Bearer <jwt>
                    String header = accessor.getFirstNativeHeader("Authorization");
                    String token = (header != null && header.startsWith("Bearer "))
                            ? header.substring(7) : null;

                    String username = (token == null) ? null : jwt.validateAndGetUsername(token);

                    if (username == null) {
                        // Rejects the connection: the client receives a STOMP ERROR frame
                        throw new MessageDeliveryException("Invalid or missing token");
                    }

                    // This becomes the Principal for the whole session
                    accessor.setUser(() -> username);
                }
                return message;
            }
        });
    }

    // Size in bytes of the STOMP frame as it travelled over the socket:
    //   COMMAND\n  header:value\n ...  \n  body  NUL
    private static int frameSize(Message<?> message, StompHeaderAccessor accessor) {
        int size = accessor.getCommand().name().length() + 1;

        for (Map.Entry<String, List<String>> header : accessor.toNativeHeaderMap().entrySet()) {
            int key = header.getKey().getBytes(StandardCharsets.UTF_8).length;
            for (String value : header.getValue()) {
                size += key + 1 + value.getBytes(StandardCharsets.UTF_8).length + 1;
            }
        }

        size += 1; // blank line between the headers and the body
        if (message.getPayload() instanceof byte[] body) {
            size += body.length;
        }
        return size + 1; // the NUL that ends the frame
    }
    @Bean
    public TaskScheduler stompHeartbeatScheduler() {
        ThreadPoolTaskScheduler s = new ThreadPoolTaskScheduler();
        s.setPoolSize(1);
        s.setThreadNamePrefix("stomp-heartbeat-");
    return s;
}
}