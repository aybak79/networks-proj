package com.networksproj.server.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class MetricsService {

    private final AtomicInteger activeConnections = new AtomicInteger(0);
    private final AtomicLong totalConnections = new AtomicLong(0);

    private final AtomicLong totalMessages = new AtomicLong(0);
    private long lastSampleTotal = 0;
    private volatile double messagesPerSecond = 0;
    private volatile double peakMessagesPerSecond = 0;

    private final AtomicLong totalBytes = new AtomicLong(0);
    private long lastSampleBytes = 0;
    private volatile double bytesPerSecond = 0;
    private static final long MAX_LIVE_LATENCY_MS = 30_000;
    private final AtomicLong latencyTotalMs = new AtomicLong(0);
    private final AtomicLong latencyCount = new AtomicLong(0);

    private final AtomicLong rawBytes = new AtomicLong(0);
    private final AtomicLong stompBytes = new AtomicLong(0);
    private final AtomicLong rawMessages = new AtomicLong(0);
    private final AtomicLong stompMessages = new AtomicLong(0);

    private volatile long lastCatchUpMs = 0;
    private volatile long lastCatchUpMessages = 0;

    private final Instant startedAt = Instant.now();

    public void connectionOpened() {
        activeConnections.incrementAndGet();
        totalConnections.incrementAndGet();
    }

    public void connectionClosed() {
        activeConnections.updateAndGet(c -> Math.max(0, c - 1));
    }

    public void messageProcessed() {
        totalMessages.incrementAndGet();
    }

    public void bytesProcessed(int bytes) {
        totalBytes.addAndGet(bytes);
    }

    public void deliveryLatency(long ms) {
        if (ms < 0 || ms > MAX_LIVE_LATENCY_MS) return; 
        latencyTotalMs.addAndGet(ms);
        latencyCount.incrementAndGet();
    }

    public void rawBytesProcessed(int bytes) {
        rawBytes.addAndGet(bytes);
        bytesProcessed(bytes);
    }

    public void stompBytesProcessed(int bytes) {
        stompBytes.addAndGet(bytes);
        bytesProcessed(bytes);
    }

    public void rawMessageProcessed() {
        rawMessages.incrementAndGet();
        messageProcessed();
    }

    public void stompMessageProcessed() {
        stompMessages.incrementAndGet();
        messageProcessed();
    }

    public void catchUp(long ms, int messages) {
        lastCatchUpMs = ms;
        lastCatchUpMessages = messages;
    }

    @Scheduled(fixedRate = 1000)
    void sampleRate() {
        long now = totalMessages.get();
        messagesPerSecond = now - lastSampleTotal;
        lastSampleTotal = now;
        if (messagesPerSecond > peakMessagesPerSecond) {
            peakMessagesPerSecond = messagesPerSecond;
        }

        long nowBytes = totalBytes.get();
        bytesPerSecond = nowBytes - lastSampleBytes;
        lastSampleBytes = nowBytes;
    }

    public MetricsSnapshot snapshot() {
        return new MetricsSnapshot(
                activeConnections.get(),
                totalConnections.get(),
                totalMessages.get(),
                messagesPerSecond,
                peakMessagesPerSecond,
                totalBytes.get(),
                bytesPerSecond,
                latencyCount.get() == 0 ? 0 : (double) latencyTotalMs.get() / latencyCount.get(),
                latencyCount.get(),
                rawBytes.get(),
                stompBytes.get(),
                rawMessages.get(),
                stompMessages.get(),
                lastCatchUpMs,
                lastCatchUpMessages,
                java.time.Duration.between(startedAt, Instant.now()).getSeconds());
    }

    public record MetricsSnapshot(
            int activeConnections,
            long totalConnections,
            long totalMessages,
            double messagesPerSecond,
            double peakMessagesPerSecond,
            long totalBytes,
            double bytesPerSecond,
            double avgLatencyMs,
            long latencySamples,
            long rawBytes,
            long stompBytes,
            long rawMessages,
            long stompMessages,
            long lastCatchUpMs,
            long lastCatchUpMessages,
            long uptimeSeconds) {}
}