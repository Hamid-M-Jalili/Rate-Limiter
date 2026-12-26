# Rate Limiter — Audit & Fix Plan

- **Status:** P0 done — baseline verified (`testLeakingEffect` failed before the
  fix); P0 suites green: Leaking 8/8, Sliding Window 10/10, `RateLimiterTest`
  4/4. Note: `TokenBucketRateLimiterTest` has 10 pre-existing failures (tests
  pass `(100, 60000)` as token-bucket params) — untouched by the P0 work.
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

### P0 — Critical

#### 2.1 Leaking bucket is inverted
- **Where:** `LeakingBucketRateLimiter.java:132` (`tokens = capacity`), `:142-156`
  (`tryConsume` decrements), `:161-169` (`leak()` subtracts leaked tokens).
- **Actual:** Starts *full*; consuming decrements; waiting makes it *harder* to be
  allowed, not easier.
- **Expected:** A real leaking bucket starts *empty*, requests *add* water, and
  leaking frees space.
- **Evidence:** `LeakingBucketRateLimiterTest.java:65-82` (`testLeakingEffect`:
  fill 5, sleep 1.2s at 2/s, expect allowed) should fail — after leaking,
  `tokens = max(0, 0 − 2) = 0`.
- **✅ Fixed:** bucket starts empty, `tryConsume` adds tokens when
  `tokens + tokenCount <= capacity`, `getRemainingTokens` returns free space.
  `testLeakingEffect` passes.

#### 2.2 `SOFT` is unlimited
- **Where:** `SlidingWindowLogRateLimiter.java:132-138`.
- **Actual:** Over-limit `SOFT` returns `true` *without recording a timestamp* —
  infinite requests, no queue/grace/delay.
- **Expected:** A bounded grace period / extra allowance, recorded like a normal
  request.
- **Related:** `getTimeToReset(SOFT)` always returns `0`
  (`SlidingWindowLogRateLimiter.java:230-234`); factory `SOFT` for token/leaking
  buckets returns the identical instance as `HARD`
  (`RateLimiterFactory.java:52-66`).
- **✅ Fixed:** `SOFT` allows `limit + 1` recorded requests per window, then
  denies; `getTimeToReset(SOFT)` waits for the oldest timestamp when exhausted.
  Proven by `testSoftAllowsOneExtraAndRecordsIt`, `testHardDeniesAtLimit`,
  `testSoftTimeToResetWhenExhausted`.

### P1 — Major

#### 2.3 Token-bucket 3-arg overload is first-call-wins
- **Where:** `TokenBucketRateLimiter.java:75-90` (`computeIfAbsent`, line 82).
- **Actual:** A bucket's rate/capacity are fixed by the first call; later calls
  with different `tokensPerSecond`/`maxBurstSize` silently reuse them.

#### 2.4 Refill / time math truncates
- **Where:** `TokenBucketRateLimiter.java:179-187` (refill) and `:210-233`
  (`getTimeToNextToken`, line 226).
- **Actual:** `(elapsed * tps) / 1000` drops fractional tokens and resets
  `lastRefillTime` on any whole token, losing sub-second credit;
  `(1000 / tps)` integer division gives 333ms instead of 334ms at 3/s.

#### 2.5 Factory ignores sliding-window config
- **Where:** `RateLimiterFactory.java:36-66` (returns bare
  `new SlidingWindowLogRateLimiter()`), `Config` fields at `:75-76`.
- **Actual:** `slidingWindowLimit`/`slidingWindowTime` are stored but never used,
  and the factory returns base `RateLimiter`, so the 4-arg strategy overloads
  aren't reachable through it.

#### 2.6 Leaking `getTimeToReset` is almost always `0`
- **Where:** `LeakingBucketRateLimiter.java:192-215` (`getTimeToNextLeak`).
- **Actual:** Returns `0` whenever `tokens < capacity`, which is true after the
  first request.
- **✅ Fixed** (with §2.1): under the corrected semantics `tokens < capacity`
  means free space exists; when full, `getTimeToReset` returns the time until
  one token leaks. Proven by `testGetTimeToResetWhenFull`.

### P2 — Minor

#### 2.7 Sliding-window read methods mutate under a read lock
- **Where:** `SlidingWindowLogRateLimiter.java:46-67` and `:70-96`.
- **Actual:** `removeOldTimestamps` runs inside `readLock`; the pre-lock size
  check in `getTimeToReset` (line 78) races; `getRemainingRequests` can return
  negative when called with a smaller limit than the recorded count.

#### 2.8 No validation, no eviction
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

1. ✅ **Baseline** — Ran `mvn test`; confirmed `testLeakingEffect` fails.
2. ✅ **Leaking bucket** — Start empty, add-on-consume, leak frees space; fix
   `getTimeToReset`.
3. ✅ **`SOFT`** — Bounded extra allowance (`limit + 1`), recorded like a normal
   request.
4. **Factory + token-bucket params** — Wire sliding-window config through the
   factory; make the 3-arg token-bucket overload respect its parameters.
5. **Refill math, read methods, validation/eviction** — Fractional-token
   refill, atomic sliding-window reads, constructor validation, idle-client
   eviction.
6. **Tests** — Strategy/factory/leaking tests for each fix; convert or assert
   the `Demos` `main()`s.

---

## 5. Acceptance Criteria & Verification

- Each bug in §2 gets a failing-then-passing test.
- Final gate: `mvn test` green, including `testLeakingEffect`.
- README updated to match the fixed code (enum values, implementation count).

---

## 6. Open Decisions

- ✅ Leaking-bucket definition: start empty, add-on-consume (done in §4.2).
- ✅ `SOFT` extra allowance: `limit + 1` recorded requests per window (done in §4.3).
- Whether to keep the 3-arg token-bucket overload or make it config-only.

