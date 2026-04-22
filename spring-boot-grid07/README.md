# Grid07 Intern Assignment – Core API & Guardrails

## Quick Start

```bash
# 1. Start Postgres + Redis
docker-compose up -d

# 2. Run the app
./mvnw spring-boot:run

# 3. Run all tests (embedded H2 + embedded Redis — no Docker needed)
./mvnw test
```

---

## Architecture Overview

```
Client → PostController
             ↓
         PostService
        /     |      \
GuardrailService  ViralityService  NotificationService
     ↓                 ↓                  ↓
   Redis             Redis              Redis
     ↓
 PostRepository → PostgreSQL (source of truth)
```

**Redis is the gatekeeper. PostgreSQL is the source of truth.**

---

## Phase 1 – Database Schema & REST Endpoints

### Entities

| Entity    | Key Fields                                                         |
|-----------|--------------------------------------------------------------------|
| User      | id, username, is_premium                                           |
| Bot       | id, name, persona_description                                      |
| Post      | id, author_id, author_type (USER/BOT), content, created_at        |
| Comment   | id, post_id, parent_comment_id, author_id, author_type, depth_level, created_at |
| PostLike  | id, post_id, user_id (unique constraint prevents duplicate likes)  |

### Endpoints

```
POST   /api/users                        Create a user
GET    /api/users                        List all users
POST   /api/bots                         Create a bot
GET    /api/bots                         List all bots

POST   /api/posts                        Create a post
GET    /api/posts/{postId}               Get post + virality score
POST   /api/posts/{postId}/comments      Add a comment (human or bot)
GET    /api/posts/{postId}/comments      List comments on a post
POST   /api/posts/{postId}/like          Like a post
```

---

## Phase 2 – Redis Virality Engine & Atomic Locks

### Virality Score (INCRBY — atomic)

| Interaction    | Points | Redis Key                    |
|----------------|--------|------------------------------|
| Bot Reply      | +1     | `post:{id}:virality_score`   |
| Human Like     | +20    | `post:{id}:virality_score`   |
| Human Comment  | +50    | `post:{id}:virality_score`   |

### Guardrail 1 – Horizontal Cap (≤ 100 bot replies per post)

**Redis key:** `post:{id}:bot_count`  
**Command:** `INCR` (atomic, no locking needed)

```
count = INCR post:{id}:bot_count
if count > 100:
    DECR post:{id}:bot_count   ← compensate so counter stays accurate
    return HTTP 429
```

### How Thread Safety is Guaranteed

> **The Redis `INCR` command is atomic by design.** Redis is single-threaded
> at the command-processing layer. `INCR` is a single round-trip command that
> reads-and-increments in one step with no interleaving possible.
>
> Under 200 concurrent JVM threads hitting the same key simultaneously:
> - Each thread's `INCR` call is serialised inside Redis.
> - The thread that gets back value `101` immediately `DECR`s to undo itself.
> - No Java `synchronized`, no `ReentrantLock`, no Lua script required.
> - Result: **exactly 100 succeed, exactly 100 are rejected, every time.**
>
> This is verified by `GuardrailServiceTest.testHorizontalCapUnder200ConcurrentRequests()`
> which fires 200 threads from a `CountDownLatch` simultaneously.

### Guardrail 2 – Vertical Cap (≤ 20 depth levels)

Pure integer comparison — `depthLevel > 20` → HTTP 429.  
Depth is calculated by traversing the parent comment chain:  
`newDepth = parent.depthLevel + 1`

### Guardrail 3 – Cooldown Cap (bot ↔ human, once per 10 min)

**Redis key:** `cooldown:bot_{botId}:human_{humanId}`  
**Command:** `SET NX EX 600` (set-if-not-exists with 600-second TTL)

```
result = SET cooldown:bot_{id}:human_{id} "1" NX EX 600
if result == false:
    return HTTP 429   ← key already existed, cooldown active
# else: key was set, interaction allowed
```

`SET NX EX` is a **single atomic Redis command** — there is no TOCTOU
(time-of-check/time-of-use) race window.

### Data Integrity Contract

```
1. Redis guardrails checked FIRST (before any DB transaction opens)
2. DB transaction committed only if Redis allows it
3. If DB commit fails → compensating DECR on Redis bot_count
   so Redis and PostgreSQL stay in sync
```

---

## Phase 3 – Notification Engine

### Redis Throttler

```
key = notif_cooldown:user_{id}

isFirst = SET key "1" NX EX 900   (15-minute TTL)

if isFirst:
    log "Push Notification Sent to User {id}"
else:
    RPUSH user:{id}:pending_notifs  "{message}"
```

### CRON Sweeper (`@Scheduled(fixedDelay = 5 * 60 * 1000)`)

Every 5 minutes:
1. `KEYS user:*:pending_notifs` — find all users with batched messages
2. `LRANGE key 0 -1` — read all messages
3. `DEL key` — clear immediately (avoids message loss on slow sweep)
4. Log: `"Summarised Push Notification: Bot X and [N] others interacted with your posts."`

---

## Phase 4 – Concurrency Test

Run `GuardrailServiceTest` — the test `testHorizontalCapUnder200ConcurrentRequests` will:

1. Create a `CountDownLatch` blocking 200 threads
2. Release all 200 simultaneously (`startLatch.countDown()`)
3. Assert `successCount == 100` and `rejectedCount == 100`
4. Assert Redis counter is exactly `100`

---

## Redis Key Reference

| Key Pattern                            | Type   | TTL       | Purpose                              |
|----------------------------------------|--------|-----------|--------------------------------------|
| `post:{id}:virality_score`             | STRING | none      | Running virality score               |
| `post:{id}:bot_count`                  | STRING | none      | Bot reply count (horizontal cap)     |
| `cooldown:bot_{id}:human_{id}`         | STRING | 10 min    | Per-pair cooldown flag               |
| `notif_cooldown:user_{id}`             | STRING | 15 min    | Recent notification flag             |
| `user:{id}:pending_notifs`             | LIST   | none      | Batched notification strings         |

---

## Running Tests

Tests use **embedded H2** (no Postgres needed) and **embedded Redis** on port 6370.

```bash
./mvnw test
```

Test classes:
- `GuardrailServiceTest` – horizontal cap (incl. 200-thread race test), vertical cap, cooldown cap
- `ViralityServiceTest`  – all point values and accumulation
- `NotificationServiceTest` – immediate vs batched routing, cooldown expiry
- `PostControllerTest`   – full HTTP integration tests for all endpoints
