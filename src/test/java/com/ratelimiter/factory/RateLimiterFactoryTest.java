package com.ratelimiter.factory;

import com.ratelimiter.RateLimitingStrategy;
import com.ratelimiter.factory.RateLimiterFactory.Config;
import com.ratelimiter.interfaces.RateLimiter;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class RateLimiterFactoryTest {

    @Test
    public void testSlidingWindowConfigWiredHard() {
        Config config = new Config(RateLimiterFactory.Algorithm.SLIDING_WINDOW)
                .setSlidingWindowLimit(2)
                .setSlidingWindowTime(60000);
        RateLimiter limiter = RateLimiterFactory.createRateLimiter(RateLimitingStrategy.HARD, config);
        assertTrue(limiter.isAllowed("client"));
        assertTrue(limiter.isAllowed("client"));
        assertFalse(limiter.isAllowed("client")); // default 10 would allow more
        assertEquals(0, limiter.getRemainingRequests("client"));
    }

    @Test
    public void testSlidingWindowConfigWiredSoft() {
        Config config = new Config(RateLimiterFactory.Algorithm.SLIDING_WINDOW)
                .setSlidingWindowLimit(2)
                .setSlidingWindowTime(60000);
        RateLimiter limiter = RateLimiterFactory.createRateLimiter(RateLimitingStrategy.SOFT, config);
        assertTrue(limiter.isAllowed("client"));
        assertTrue(limiter.isAllowed("client"));
        assertFalse(limiter.isAllowed("client")); // SOFT grace is limit+1 via 4-arg only; 1-arg uses limit
        assertEquals(0, limiter.getRemainingRequests("client"));
    }

    @Test
    public void testTokenBucketConfigWired() {
        Config config = new Config(RateLimiterFactory.Algorithm.TOKEN_BUCKET)
                .setTokenBucketConfig(new com.ratelimiter.implementations.TokenBucketRateLimiter.Config(10, 3));
        RateLimiter limiter = RateLimiterFactory.createRateLimiter(RateLimitingStrategy.HARD, config);
        assertTrue(limiter.isAllowed("client"));
        assertTrue(limiter.isAllowed("client"));
        assertTrue(limiter.isAllowed("client"));
        assertFalse(limiter.isAllowed("client"));
    }
}
