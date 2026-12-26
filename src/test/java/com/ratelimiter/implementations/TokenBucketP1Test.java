package com.ratelimiter.implementations;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class TokenBucketP1Test {

    @Test
    public void testLaterCallRespectsNewBurstSize() {
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(10, 20);
        assertTrue(limiter.isAllowed("client", 10, 20));
        // First call fixed capacity at 20; a later call with capacity 5 must clamp
        assertEquals(5, limiter.getRemainingRequests("client", 10, 5));
        assertTrue(limiter.isAllowed("client", 10, 5));
        assertEquals(4, limiter.getRemainingRequests("client", 10, 5));
    }

    @Test
    public void testRefillPreservesSubSecondCredit() throws InterruptedException {
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(3, 10);
        for (int i = 0; i < 10; i++) {
            assertTrue(limiter.isAllowed("client"));
        }
        assertFalse(limiter.isAllowed("client"));
        Thread.sleep(400); // 1 token (333ms interval), 67ms credit must survive
        Thread.sleep(300); // 367ms since last refill -> 1 more token
        assertTrue(limiter.isAllowed("client"));
        assertTrue(limiter.isAllowed("client"));
        assertFalse(limiter.isAllowed("client"));
    }

    @Test
    public void testTimeToNextTokenUsesCeil() {
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(3, 5);
        for (int i = 0; i < 5; i++) {
            assertTrue(limiter.isAllowed("client"));
        }
        long wait = limiter.getTimeToReset("client");
        assertTrue(wait > 0 && wait <= 334, "expected 1..334ms, got " + wait);
    }
}
