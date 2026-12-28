package com.ratelimiter.implementations;

import com.ratelimiter.RateLimitingStrategy;
import com.ratelimiter.interfaces.SlidingWindowRateLimiter;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Sliding window log rate limiter implementation
 * Uses timestamp-based approach for accurate sliding window calculations
 */
public class SlidingWindowLogRateLimiter implements SlidingWindowRateLimiter {
    
    // Thread-safe storage of client request timestamps
    private final Map<String, RequestHistory> clientRequests = new ConcurrentHashMap<>();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    // Defaults used by the 1-arg RateLimiter methods (wired from the factory)
    private final int defaultLimit;
    private final long defaultWindowSize;
    private final long idleTimeoutMs;

    public SlidingWindowLogRateLimiter() {
        this(10, 60000, 300_000); // default 10 requests per minute, 5 min idle timeout
    }

    public SlidingWindowLogRateLimiter(int defaultLimit, long defaultWindowSize) {
        this(defaultLimit, defaultWindowSize, 300_000);
    }

    public SlidingWindowLogRateLimiter(int defaultLimit, long defaultWindowSize, long idleTimeoutMs) {
        if (defaultLimit <= 0 || defaultWindowSize <= 0 || idleTimeoutMs <= 0) {
            throw new IllegalArgumentException("defaultLimit, defaultWindowSize and idleTimeoutMs must be > 0");
        }
        this.defaultLimit = defaultLimit;
        this.defaultWindowSize = defaultWindowSize;
        this.idleTimeoutMs = idleTimeoutMs;
    }

    /** Evict histories idle for longer than idleTimeoutMs (caller must hold writeLock). */
    private void evictIdle(long currentTime, String keepClientId) {
        clientRequests.entrySet().removeIf(e ->
                !e.getKey().equals(keepClientId) && e.getValue().isIdle(currentTime, idleTimeoutMs));
    }
    
    @Override
    public boolean isAllowed(String clientId, int limit, long windowSize) {
        if (clientId == null || limit <= 0 || windowSize <= 0) {
            return false;
        }
        
        long currentTime = System.currentTimeMillis();
        RequestHistory history = clientRequests.computeIfAbsent(clientId, k -> new RequestHistory());
        
        lock.writeLock().lock();
        try {
            evictIdle(currentTime, clientId);
            // Remove old timestamps outside the sliding window
            history.removeOldTimestamps(currentTime - windowSize);

            if (history.getTimestamps().size() < limit) {
                // Allow request and add timestamp
                history.addTimestamp(currentTime);
                return true;
            }
            return false;
        } finally {
            lock.writeLock().unlock();
        }
    }
    
    @Override
    public int getRemainingRequests(String clientId, int limit, long windowSize) {
        if (clientId == null || limit <= 0 || windowSize <= 0) {
            return 0;
        }
        
        long currentTime = System.currentTimeMillis();
        RequestHistory history = clientRequests.get(clientId);
        
        if (history == null) {
            return limit;
        }
        
        lock.writeLock().lock();
        try {
            // Remove old timestamps outside the sliding window
            history.removeOldTimestamps(currentTime - windowSize);

            return Math.max(0, limit - history.getTimestamps().size());
        } finally {
            lock.writeLock().unlock();
        }
    }
    
    @Override
    public long getTimeToReset(String clientId, int limit, long windowSize) {
        if (clientId == null || limit <= 0 || windowSize <= 0) {
            return 0;
        }
        
        long currentTime = System.currentTimeMillis();
        RequestHistory history = clientRequests.get(clientId);
        
        if (history == null) {
            return 0; // No waiting needed
        }

        lock.writeLock().lock();
        try {
            // Remove old timestamps outside the sliding window
            history.removeOldTimestamps(currentTime - windowSize);

            if (history.getTimestamps().size() >= limit) {
                long oldestTimestamp = history.getTimestamps().get(0); // First element is oldest
                return Math.max(0, windowSize - (currentTime - oldestTimestamp));
            }
            
            return 0;
        } finally {
            lock.writeLock().unlock();
        }
    }
    
    /**
     * New method with strategy support for soft rate limiting
     */
    public boolean isAllowed(String clientId, int limit, long windowSize, RateLimitingStrategy strategy) {
        if (clientId == null || limit <= 0 || windowSize <= 0) {
            return false;
        }
        
        // Default to HARD strategy for backward compatibility
        if (strategy == null) {
            strategy = RateLimitingStrategy.HARD;
        }
            lock.writeLock().unlock();
        long currentTime = System.currentTimeMillis();
        
        lock.writeLock().lock();
        RequestHistory history = clientRequests.computeIfAbsent(clientId, k -> new RequestHistory());
        try {
            // Remove old timestamps outside the sliding window
            evictIdle(currentTime, clientId);
            history.removeOldTimestamps(currentTime - windowSize);
            
            // Check if we're under limit or handling soft rate limiting
            if (history.getTimestamps().size() < limit) {
                // Allow request and add timestamp
                history.addTimestamp(currentTime);
                return true;
            }
            
            // Handle different strategies
            switch (strategy) {
                case HARD:
                    // Request denied - over limit for hard strategy
                    return false;
                    
                case SOFT:
                    // Soft limiting allows one extra request beyond the limit, recorded
                    // like a normal request, so the allowance is bounded per window.
                    if (history.getTimestamps().size() < limit + 1) {
                        history.addTimestamp(currentTime);
                        return true;
                    }
                    return false;
                    
                default:
                    return false;
            }
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     */
    public int getRemainingRequests(String clientId, int limit, long windowSize, RateLimitingStrategy strategy) {
        if (clientId == null || limit <= 0 || windowSize <= 0) {
            return 0;
        }
        
        // Default to HARD strategy for backward compatibility  
        if (strategy == null) {
            strategy = RateLimitingStrategy.HARD;
        }
        
        long currentTime = System.currentTimeMillis();
        RequestHistory history = clientRequests.get(clientId);
        
        if (history == null) {
            return limit;
        }
        
        lock.writeLock().lock();
        try {
            // Remove old timestamps outside the sliding window
            history.removeOldTimestamps(currentTime - windowSize);
            
            // Return remaining requests based on strategy
            int currentRequests = history.getTimestamps().size();
            
            switch (strategy) {
                case HARD:
                    return limit - currentRequests;
                    
                case SOFT:
                    // For soft limiting, we could potentially show a different view of 
                    // remaining requests or indicate queuing. This implementation will
                    // return 0 when over the limit to maintain compatibility with existing behavior.
                    // More advanced approach would be to add some grace period logic here.
                    if (currentRequests >= limit) {
                        return 0;
                    }
                    return limit - currentRequests;
                    
                default:
                    return limit - currentRequests;
            }
        } finally {
            lock.writeLock().unlock();
        }
    }
    
    /**
     * New method with strategy support for soft rate limiting
     */
    public long getTimeToReset(String clientId, int limit, long windowSize, RateLimitingStrategy strategy) {
        if (clientId == null || limit <= 0 || windowSize <= 0) {
            return 0;
        }
        
        // Default to HARD strategy for backward compatibility
        if (strategy == null) {
            strategy = RateLimitingStrategy.HARD;
        }
        
        long currentTime = System.currentTimeMillis();
        RequestHistory history = clientRequests.get(clientId);
        
        if (history == null || history.getTimestamps().size() < limit) {
            return 0; // No waiting needed
        }
        
        lock.writeLock().lock();
        try {
            // Remove old timestamps outside the sliding window
            history.removeOldTimestamps(currentTime - windowSize);
            
            // If we're still over limit, calculate when next slot opens (for HARD strategy)
            if (history.getTimestamps().size() >= limit) {
                switch (strategy) {
                    case HARD:
                        long oldestTimestamp = history.getTimestamps().get(0); // First element is oldest
                        return Math.max(0, windowSize - (currentTime - oldestTimestamp));
                        
                    case SOFT:
                        // Soft allowance is exhausted (limit + 1 recorded): wait for the
                        // oldest timestamp to expire, as with HARD.
                        if (history.getTimestamps().size() >= limit + 1) {
                            long softOldestTimestamp = history.getTimestamps().get(0);
                            return Math.max(0, windowSize - (currentTime - softOldestTimestamp));
                        }
                        return 0;
                        
                    default:
                        return 0;
                }
        }
            return 0;
            
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public boolean isAllowed(String clientId) {
        // Default implementation: using typical sliding window parameters 
        // This provides backward compatibility while adhering to the new interface structure
        return this.isAllowed(clientId, defaultLimit, defaultWindowSize);
    }
    
    @Override
    public int getRemainingRequests(String clientId) {
        // Default implementation: using typical sliding window parameters 
        // This provides backward compatibility while adhering to the new interface structure
        return this.getRemainingRequests(clientId, defaultLimit, defaultWindowSize);
    }
    
    @Override
    public long getTimeToReset(String clientId) {
        // Default implementation: using typical sliding window parameters 
        // This provides backward compatibility while adhering to the new interface structure
        return this.getTimeToReset(clientId, defaultLimit, defaultWindowSize);
    }
    
    /**
     * Internal class to track request timestamps for a specific client
     */
    private static class RequestHistory {
        private final java.util.List<Long> timestamps = new java.util.ArrayList<>();
        private final ReentrantReadWriteLock historyLock = new ReentrantReadWriteLock();
        
        public void addTimestamp(long timestamp) {
            historyLock.writeLock().lock();
            try {
                timestamps.add(timestamp);
            } finally {
                historyLock.writeLock().unlock();
            }
        }
        
        public java.util.List<Long> getTimestamps() {
            historyLock.readLock().lock();
            try {
                // Return a copy to prevent external modification
                return new java.util.ArrayList<>(timestamps);
            } finally {
                historyLock.readLock().unlock();
            }
        }
        
        /** Idle if empty, or the newest timestamp is older than idleTimeoutMs. */
        public boolean isIdle(long currentTime, long idleTimeoutMs) {
            historyLock.readLock().lock();
            try {
                return timestamps.isEmpty() || timestamps.get(timestamps.size() - 1) <= currentTime - idleTimeoutMs;
            } finally {
                historyLock.readLock().unlock();
            }
        }

        public void removeOldTimestamps(long cutoffTime) {
            historyLock.writeLock().lock();
            try {
                timestamps.removeIf(timestamp -> timestamp <= cutoffTime);
            } finally {
                historyLock.writeLock().unlock();
            }
        }
    }
}
