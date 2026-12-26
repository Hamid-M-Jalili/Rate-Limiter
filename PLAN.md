# Rate Limiter — Audit & Fix Plan

- **Scope:** All of `src/main/java`, `src/test/java`, and `README.md`
- **Goal:** Record what is implemented, what is wrong, what is missing, and the
  phased plan to fix it — each bug with a failing-then-passing test.

---

## 1. Implemented Inventory

| Area | Implementation | Files |
|---|---|---|
| Sliding Window Log | Per-client timestamp list; `isAllowed(limit, windowSize)`, `getRemainingRequests`, `getTimeToReset`; default `10/min` via the 1-arg `RateLimiter` methods | `src/main/java/com/ratelimiter/implementations/SlidingWindowLogRateLimiter.java` |
| Token Bucket | Per-client buckets, integer refill from elapsed time, burst cap, `Config` + `(tokensPerSecond, maxBurstSize)` constructors | `src/main/java/com/ratelimiter/implementations/TokenBucketRateLimiter.java` |
| Leaking Bucket | Per-client bucket, `Config(leakRate, capacity)`, 1-arg `RateLimiter` only | `src/main/java/com/ratelimiter/implementations/LeakingBucketRateLimiter.java` |
| Interfaces | Base `RateLimiter`; `SlidingWindowRateLimiter`; `BucketRateLimiter` (token bucket) | `src/main/java/com/ratelimiter/interfaces/` |
| Strategy enum | Only `HARD` and `SOFT` | `src/main/java/com/ratelimiter/RateLimitingStrategy.java:6-17` |
| Factory | `HARD`/`SOFT` × `TOKEN_BUCKET`/`SLIDING_WINDOW`/`LEAKING_BUCKET` | `src/main/java/com/ratelimiter/factory/RateLimiterFactory.java` |
| Tests / Demos | JUnit 5 tests for all three algorithms; `main()` demos under `src/test/java/Demos/` (not run by Surefire) | `src/test/java/` |

---

## 2. Bugs (ranked)

### P2 — Minor

#### 2.1 Sliding-window read methods mutate under a read lock
- **Where:** `SlidingWindowLogRateLimiter.java:46-67` and `:70-96`.
- **Actual:** `removeOldTimestamps` runs inside `readLock`; the pre-lock size
  check in `getTimeToReset` (line 78) races; `getRemainingRequests` can return
  negative when called with a smaller limit than the recorded count.

#### 2.2 No validation, no eviction
- **Where:** Constructors at `TokenBucketRateLimiter.java:45-54` and
  `LeakingBucketRateLimiter.java:45-54`; `isAllowed` at
  `LeakingBucketRateLimiter.java:56-71`.
- **Actual:** `≤ 0`/null config accepted (null config NPEs on use); maps at
  `TokenBucketRateLimiter.java:16`, `LeakingBucketRateLimiter.java:16`, and
  `SlidingWindowLogRateLimiter.java:17` never evict idle clients — unbounded
  growth despite the README's "memory efficient" claim.

---

## 3. Unimplemented / Missing

- Fixed-window, sliding-window-counter, and GCRA algorithms.
- Blocking `acquire()`/wait; multi-token cost; HTTP headers (`Retry-After`,
  `X-RateLimit-*`); distributed (Redis) storage.
- Injectable clock — everything uses `System.currentTimeMillis()`; tests use
  real `Thread.sleep`.
- Strategy overloads on the *interfaces* (only on the sliding-window concrete
  class); parameterized leaking-bucket `isAllowed(clientId, …)`.
- README inaccuracies: claims a `RateLimitingStrategy.TOKEN_BUCKET` value
  (`README.md:134`; enum has only `HARD`/`SOFT`) and "two implementations"
  (`README.md:3`; there are three).

---

## 4. Fix Plan (phased)

1. **Read methods, validation/eviction** — Atomic sliding-window reads,
   constructor validation, idle-client eviction.
2. **Tests** — Strategy/factory/leaking tests for each fix; convert or assert
   the `Demos` `main()`s.

---

## 5. Acceptance Criteria & Verification

- Each bug in §2 gets a failing-then-passing test.
- Final gate: `mvn test` green.
- README updated to match the fixed code (enum values, implementation count).
