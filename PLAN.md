# Rate Limiter â€” Audit & Fix Plan

- **Scope:** All of `src/main/java`, `src/test/java`, and `README.md`
- **Goal:** Record what is implemented, what is wrong, what is missing, and the
  phased plan to fix it â€” each bug with a failing-then-passing test.

---

## 1. Implemented Inventory

| Area | Implementation | Files |
|---|---|---|
| Sliding Window Log | Per-client timestamp list; `isAllowed(limit, windowSize)`, `getRemainingRequests`, `getTimeToReset`; default `10/min` via the 1-arg `RateLimiter` methods | `src/main/java/com/ratelimiter/implementations/SlidingWindowLogRateLimiter.java` |
| Token Bucket | Per-client buckets, integer refill from elapsed time, burst cap, `Config` + `(tokensPerSecond, maxBurstSize)` constructors | `src/main/java/com/ratelimiter/implementations/TokenBucketRateLimiter.java` |
| Leaking Bucket | Per-client bucket, `Config(leakRate, capacity)`, 1-arg `RateLimiter` only | `src/main/java/com/ratelimiter/implementations/LeakingBucketRateLimiter.java` |
| Interfaces | Base `RateLimiter`; `SlidingWindowRateLimiter`; `BucketRateLimiter` (token bucket) | `src/main/java/com/ratelimiter/interfaces/` |
| Strategy enum | Only `HARD` and `SOFT` | `src/main/java/com/ratelimiter/RateLimitingStrategy.java:6-17` |
| Factory | `HARD`/`SOFT` Ã— `TOKEN_BUCKET`/`SLIDING_WINDOW`/`LEAKING_BUCKET` | `src/main/java/com/ratelimiter/factory/RateLimiterFactory.java` |
| Tests / Demos | JUnit 5 tests for all three algorithms; `main()` demos under `src/test/java/Demos/` (not run by Surefire) | `src/test/java/` |


---

## 2. Unimplemented / Missing

- Fixed-window, sliding-window-counter, and GCRA algorithms.
- Blocking `acquire()`/wait; multi-token cost; HTTP headers (`Retry-After`,
  `X-RateLimit-*`); distributed (Redis) storage.
- Injectable clock — everything uses `System.currentTimeMillis()`; tests use
  real `Thread.sleep`.
- Strategy overloads on the *interfaces* (only on the sliding-window concrete
  class); parameterized leaking-bucket `isAllowed(clientId, …)`.
- Convert or assert the `Demos` `main()`s under `src/test/java/Demos/`.
