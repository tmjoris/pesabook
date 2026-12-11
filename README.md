# pesabook

[![CI](https://github.com/tmjoris/pesabook/actions/workflows/ci.yml/badge.svg)](https://github.com/tmjoris/pesabook/actions/workflows/ci.yml)

A payments service that can be retried safely, keeps a ledger that can be
audited, undoes a mistake without pretending it never happened, and decides
whether a payment looks wrong before the money moves.

Java 21, Spring Boot 3.3, Spring Security (JWT bearer tokens), PostgreSQL, Redis,
Kafka, Flyway, Spock, Testcontainers.

## The problem

Two failures that look unrelated share a cause: a payment system that cannot say
with certainty what has already happened to a given instruction.

The first is the duplicate charge. A client sends a payment, the connection
drops before the response arrives, and the client or the person holding the
phone tries again. Without a way to recognise the second attempt as the same
intent, the money moves twice.

The second is the payment that reaches the wrong person. Recovering it means
reversing something that has already settled, and a system that corrects by
editing or deleting leaves nobody able to say what actually took place.

## How I know these are real

Among Kenyans who reported losing money through mobile money, **70.0 percent
lost it by sending to the wrong recipient**. That is the 2024 FinAccess
Household Survey, run jointly by the Central Bank of Kenya, the Kenya National
Bureau of Statistics and FSD Kenya, section 4.5 on page 57.

The same survey, page 58, asked what problems people meet using financial
services:

| Reported issue | Mobile money | Bank | SACCO |
| --- | --- | --- | --- |
| System downtime | 21.1% | 11.0% | 0.8% |
| Money lost | 9.8% | 1.5% | 2.2% |

Mobile money users report downtime at about twice the rate bank users do, and
losing money at roughly six times the rate. Those two rows are one story told
twice: downtime produces the timeout that produces the retry that produces the
duplicate.

On scale, the Central Bank of Kenya publishes the figures monthly. In July 2026
there were **221.07 million agent cash in and cash out transactions worth
KSh 728.7 billion**, across 575,400 active agents. That is roughly 7.1 million
transactions a day, so a race condition that fires rarely still fires
constantly. The figure covers agent cash in and cash out only, not person to
person or merchant payments, so the true total is larger.

The clearest evidence comes from the rail itself. M-PESA's published result
codes include **15, "Duplicate Detected"**, alongside 1 for insufficient funds
and 17 for internal failure. A payment network does not spend a code on
something hypothetical.

On fraud, GSMA's 2026 industry report puts worldwide fraud losses close to 500
billion dollars and says more than 30 percent of adults in Sub Saharan Africa
have received a scam or extortion message. CGAP's May 2026 survey work across
Kenya, Rwanda, Tanzania and Uganda found over 60 percent of users had received
a fraud attempt and **14 percent of Kenyan users actually lost money**, and that
those who did trusted their provider less afterwards.

## Why this design rather than another

Both halves already have measured results published by payment systems rather
than by vendors selling something.

Confirmation of Payee in the United Kingdom cut misdirected payment claims by
**53 percent** and now runs 1.9 million checks a day across more than 99 percent
of Faster Payments. Rabobank's equivalent in the Netherlands cut misdirected
payments by half within nine months. On the risk side, Visa's account to account
pilot caught **54 percent of fraudulent transactions the banks' own systems had
missed**, and EBA CLEARING's network level detection produced about a 35 percent
fall in fraud for early adopters on SEPA.

Those figures say the category of control works. They are not a claim about this
code, and the distinction matters enough to spell out. Confirmation of Payee
compares the recipient's **name** against the account before the payment leaves,
so the sender is told "that account belongs to John Kamau, not Jane Kamau". What
is implemented here is a `new-recipient` rule that flags a large first payment to
a party never paid before. That is a weaker control aimed at the same failure,
and the 53 percent does not transfer to it. A real payee check needs a name to
verify against, which means either a directory this service does not have or a
lookup against the rail it would sit in front of.

The idempotency half is settled practice rather than invention. Stripe applies a
key to every POST, stores the first response per key and replays it on retry,
including the 500s, and rejects a key that returns with different parameters.
Square documents the same semantics. Modern Treasury publishes eight guarantees
for a ledger, among them that credits always equal debits and that records are
archived rather than deleted. Square's engineering team built an immutable
double entry ledger after, in their words, "occasionally observing
inconsistencies in the data, resulting in customer inquiries and delayed
deposits".

### What I am not claiming

Nobody publishes a duplicate charge rate or a failed transaction rate for
M-PESA or for Kenyan mobile money. I looked across regulator publications,
CGAP, GSMA, FinAccess and several search engines, and did not find one. The
argument above stands on what is measured: misdirected payments, downtime,
volume, and a result code the operator saw fit to define.

There is also a limit to what the duplicate half can do on its own. A retry is
recognised because the client sends the same key twice. A client that generates
a fresh key for every attempt will be charged twice and this service cannot tell
the difference, because from the outside those are two different instructions.
What is implemented here is the server half of a contract with two sides. The
header is mandatory rather than optional so the other half has to exist.

CGAP is also blunt that these controls cost something. Delays frustrate people,
payee verification produces warning fatigue, and aggressive checks exclude
legitimate users. The new recipient rule here fires only above an amount
threshold for that reason. A warning that fires constantly is one people learn
to click through.

## The design

### Idempotency

Every POST that moves money requires an `Idempotency-Key` header. It is required
rather than optional, because the unsafe path should not be the one a caller
gets by forgetting something.

The claim on a key is an insert on a primary key, not a read followed by a
write. Two concurrent requests both attempt the insert, the database lets
exactly one through, and the loser learns it lost from the constraint. Checking
first and inserting afterwards leaves a window where both callers believe they
are first, and that window is exactly where a retry over a slow mobile network
lands.

The insert is written as `insert ... on conflict do nothing` rather than through
`save()`. Spring Data decides between insert and merge by asking whether the
entity looks new, and an entity whose id the application assigns never looks
new, so `save()` issues a select followed by an update and quietly overwrites
the record belonging to whoever arrived first. That is the double charge the key
exists to prevent, arriving through the mechanism meant to stop it. A mocked
repository cannot exhibit it, which is why the claim is covered against a real
PostgreSQL rather than a stand in.

What a caller gets back:

| Situation | Response |
| --- | --- |
| New key | the work runs, `201`, `Idempotent-Replay: false` |
| Same key, same body, first attempt finished | the stored response, `Idempotent-Replay: true` |
| Same key, same body, first attempt still running | `409` with `Retry-After` |
| Same key, different body | `422`, and nothing runs |
| No key | `400` |

The different body case is refused rather than served the old answer because it
is a client bug, not a retry. Quietly replaying would tell a caller that the
amount they last sent had moved, when the amount they first sent had moved.

### Who can call what

Every `/v1` call needs a bearer token, a JWT signed with HS256, and each
endpoint needs a scope:

| Scope | Allows |
| --- | --- |
| `payments:read` | reading accounts, statements and transfers |
| `payments:write` | opening and funding accounts, sending transfers |
| `payments:review` | the review queue, approving or refusing a held transfer, reversals |

Sending money and approving it are separate scopes on purpose, so the client
that sends payments cannot also wave its own held payments through. A missing
or bad token gets `401`, a token without the scope gets `403`, both in the same
error shape as everything else.

The reviewer on a decision comes from the token's subject, never from the
request body, and is stored on the transfer as `reviewed_by`. Nobody can record
a decision in someone else's name.

The caller is also part of the idempotency fingerprint. If a second client
happens to send a key the first one already used, it gets `422` rather than the
first client's stored response, which would otherwise leak one client's payment
to another.

Tokens are checked against a shared secret, with a fixed issuer and audience.
Behind a real identity provider such as Entra ID or Keycloak the decoder would
be built from the provider's published keys instead, and nothing else changes,
because the rules only look at scopes and the subject.

### Rate limiting

Each client may make 120 requests a minute, counted per token subject in Redis
so every instance shares one count. Past the limit the answer is `429` with
`Retry-After`. The count and its expiry are set in one Lua script, because
`INCR` followed by `EXPIRE` as two calls leaves a gap where a crash keeps the
key forever and that client is then limited forever.

Like the idempotency gate, the limiter fails open: if Redis is unreachable,
requests go through. Losing protection against a noisy client for a while is
better than turning a cache outage into a payments outage.

### Events

Every time a transfer lands in a state (posted, held, blocked, refused,
reversed), an event is written to an `outbox_event` table **in the same
transaction** as the transfer. A relay then sends unsent events to the Kafka
topic `pesabook.transfers` in batches, and marks them sent only once Kafka has
acknowledged the whole batch.

Writing to Kafka straight from the request would go wrong one of two ways:
publish an event for a transfer that then rolled back, or commit a transfer
whose event was never sent. The outbox closes both gaps.

The record key is the transfer id, so every event for one transfer goes to the
same partition and is read in order: `transfer.held_for_review` before the
`transfer.posted` that follows an approval. The relay takes its batch with
`FOR UPDATE SKIP LOCKED`, so several instances can run it without sending the
same rows twice. Delivery is at least once, so each record carries an
`event-id` header a consumer can use to drop a repeat.

The relay is off unless `OUTBOX_RELAY_ENABLED=true`. Without a broker the
service still runs and events wait in the table.

### The ledger

Entries are append only. `LedgerEntry` has no setter and nothing in the
application updates or deletes one. Every transfer writes exactly two entries, a
debit and an equal credit, inside one transaction, and the pair is checked to
sum to zero before it is written.

Balances are derived by summing entries rather than kept in a column. A stored
balance is a second copy of something the entries already say, and two copies of
one fact drift.

The whole ledger sums to zero, and one of the integration specs asserts exactly
that after a sequence of transfers and a reversal. If it ever stops holding,
money has been created or destroyed.

### Reversals

Reversing posts the mirror image of the original as a new transfer. The original
transfer and its entries are untouched. What a reader sees afterwards is that
something happened and was then undone, which is the truth, rather than a ledger
claiming it never happened.

A transfer can be reversed once. That is enforced by a unique constraint on
`transfer.reverses`, not by reading before writing, so two operators hitting the
button at the same moment cannot both succeed. The code checks too, but only to
produce a clearer message. The constraint is what makes it safe.

A reversal is allowed to take an account negative. Refusing would leave money
sitting where it does not belong because the recipient had already spent it.

### Risk

Three rules run before anything is written, and the strictest answer wins.
**Velocity** counts recent transfers from the sending account. A compromised
account tends to be drained quickly, so a burst is worth attention even when
each payment looks ordinary alone.

**Amount anomaly** has a flat ceiling and a comparison against the account's own
recent history. The comparison uses the median rather than the mean, because one
previous large payment would pull a mean up far enough to hide the next one.
Accounts with fewer than five previous transfers are left alone, since there is
no normal to compare against yet.

**New recipient** flags a sizeable first payment to a party never paid before.
This is aimed directly at the 70.0 percent figure above.

A transfer that is held or blocked writes no entries, so no balance moves, but
the attempt is still recorded with the reasons attached. A refused attempt is
one of the more useful things in a history.

## The API

| Method | Path | Scope | Idempotent | Purpose |
| --- | --- | --- | --- | --- |
| POST | `/v1/accounts` | write | no | open an account |
| GET | `/v1/accounts/{id}` | read | | the account and its balance |
| POST | `/v1/accounts/{id}/funding` | write | yes | bring money in from outside the ledger |
| GET | `/v1/accounts/{id}/statement` | read | | every entry with a running balance |
| POST | `/v1/transfers` | write | yes | send money |
| GET | `/v1/transfers/{id}` | read | | one transfer and its status |
| GET | `/v1/transfers?status=HELD_FOR_REVIEW&limit=50&cursor=` | review | | the review queue, a page at a time |
| POST | `/v1/transfers/{id}/decision` | review | yes | approve or refuse a held transfer |
| POST | `/v1/transfers/{id}/reversals` | review | yes | undo a posted transfer |
| POST | `/v1/demo/tokens` | none | | sandbox only: get a token with chosen scopes |
| GET | `/actuator/health` | none | | liveness and readiness |
| GET | `/docs` | none | | Swagger UI, with an Authorize button for the token |

The statement endpoint is what makes the append only ledger useful to a person
rather than only to the code. Its closing balance is computed by summing the
same entries the account balance is summed from, so the two cannot disagree.

The review queue comes back a page at a time, newest first, with a
`nextCursor` to pass as `cursor` for the next page. The cursor is the last
row's `(created_at, id)`, and the next page seeks past it on an index rather
than skipping an offset, so page 200 costs the same as page 1 and a transfer
leaving the queue between pages cannot push a row onto the wrong page.

Approving a held transfer rechecks the funds rather than trusting the check from
when the hold was placed. Time passes while something sits in a queue, and the
sender may have spent the money in between. A spec covers exactly that.

## Trying it without cloning anything

The API is deployed at https://pesabook.onrender.com, and Swagger UI at
`/docs` lists every endpoint with its schema and a button that actually sends
the request. If that address no longer answers, the same service also runs at
https://pesabook-i58j.onrender.com, on the same database.

The sandbox has `POST /v1/demo/tokens`, which hands anyone a token with the
scopes they ask for. A real deployment turns it off and takes tokens from its
identity provider.

Two things to know before you click. The free instance sleeps after fifteen
minutes, so the first request waits while the container comes back, usually
ten to twenty seconds, and the database wakes alongside it. A request that appears to hang is
almost always this. Second, the data is public and anyone can write to it, so
treat it as a sandbox rather than evidence of anything.

The shortest path to seeing the point of the project:

```
BASE=https://pesabook.onrender.com
# if that one no longer answers:
# BASE=https://pesabook-i58j.onrender.com

# a token that can read and send
TOKEN=$(curl -s -X POST $BASE/v1/demo/tokens -H 'Content-Type: application/json' \
  -d '{"subject":"you","scopes":["payments:read","payments:write"]}' | jq -r .accessToken)
AUTH="Authorization: Bearer $TOKEN"

# open two accounts
ALICE=$(curl -s -X POST $BASE/v1/accounts -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"reference":"alice-'$RANDOM'","currency":"KES"}' | jq -r .id)
BOB=$(curl -s -X POST $BASE/v1/accounts -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"reference":"bob-'$RANDOM'","currency":"KES"}' | jq -r .id)

# put money into the first one
curl -s -X POST $BASE/v1/accounts/$ALICE/funding -H "$AUTH" \
  -H 'Content-Type: application/json' -H "Idempotency-Key: $(uuidgen)" \
  -d '{"amountMinor":100000,"currency":"KES"}' > /dev/null

# send a payment, keeping the key
KEY=$(uuidgen)
curl -s -X POST $BASE/v1/transfers -H "$AUTH" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $KEY" \
  -d "{\"sourceAccount\":\"$ALICE\",\"targetAccount\":\"$BOB\",\"amountMinor\":2500,\"currency\":\"KES\"}" \
  -D - -o /dev/null | grep -i idempotent-replay

# send the very same request again
curl -s -X POST $BASE/v1/transfers -H "$AUTH" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $KEY" \
  -d "{\"sourceAccount\":\"$ALICE\",\"targetAccount\":\"$BOB\",\"amountMinor\":2500,\"currency\":\"KES\"}" \
  -D - -o /dev/null | grep -i idempotent-replay

# 97500, not 95000
curl -s $BASE/v1/accounts/$ALICE -H "$AUTH" | jq .balanceMinor
```

The header reads `Idempotent-Replay: false` the first time and `true` the
second, and the balance moves once. Change the amount while keeping the key and
the API returns 422 rather than quietly doing something different from what the
caller last asked for.

`GET /v1/accounts/{id}/statement` shows the entries behind that balance, which
is the append only ledger rather than a summary of one.

## Running it locally

```
docker compose up --build
```

That starts PostgreSQL, Redis, Kafka and the service, with the sandbox token
endpoint and the event relay switched on. The walkthrough above works as is
with `BASE=http://localhost:8080`. To watch the events arrive while you run it:

```
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:9092 --topic pesabook.transfers \
  --from-beginning --property print.key=true
```

`scripts/smoke.sh` runs the same walkthrough against the compose stack and
checks every answer, including a 429 from the rate limiter and the events on
Kafka. CI runs it on every push.

## Deployment

The deployed service is a GraalVM native executable rather than a JVM. On the
free instance's 0.15 of a CPU the JVM needed over four minutes to start, and
still about eighty seconds with class data sharing and the JIT held to its
first tier. The native executable starts in about six seconds there, measured
in CI by starting it with exactly that CPU and memory.

Compiling it needs several gigabytes of memory, more than the host's build
machines offer, so CI compiles it, runs the same walkthrough against it, and
publishes `ghcr.io/tmjoris/pesabook:<commit>`. Render waits for CI to pass and
then builds `Dockerfile.render`, which is one line pulling that commit's image.
Settings that used to be conditional beans (the sandbox token endpoint, the
Kafka relay) are read at runtime instead, because a native image fixes which
beans exist when it is compiled and one binary has to serve every environment.

## Tests

```
./gradlew unitTest   # no Docker needed
./gradlew test       # everything, needs a Docker daemon
```

`unitTest` exists because the integration specs start PostgreSQL and Redis
through Testcontainers. On a machine without Docker, run `unitTest` locally and
let CI run the rest. CI is the authority on the concurrency spec.

The spec worth reading first is `IdempotencyConcurrencySpec`. It fires twenty
simultaneous copies of one request at a running server and asserts that exactly
one did the work, that every other attempt was replayed or told to wait, that
the balance moved once, and that the ledger still sums to zero.

108 specs pass. 74 of them need no Docker.

## Known gaps

Tokens are checked against a shared HS256 secret rather than an identity
provider's published keys. That is one bean to swap, but it is not done.

Idempotency records and sent outbox events are never pruned. Stripe expires
keys after 24 hours; this keeps both forever, so the tables grow without bound.

The rate limiter is a fixed window, so a client can send up to twice its limit
across the boundary between two minutes. A sliding window or token bucket would
smooth that out at the cost of a little more Redis work per request.

Nothing consumes the Kafka events yet beyond the specs and the console
consumer. A notifier or a reconciliation job is the obvious first one.

Redis holds a short lived in flight marker for each key, taken before the
database is touched, so a retry arriving mid flight is turned away without
spending a round trip on it. It is deliberately only a fast path. A caller it
lets through still has to win the insert, and when Redis is unreachable the gate
lets everyone through and PostgreSQL enforces the rule exactly as before. Losing
the cache costs throughput and cannot make the system wrong, which is the
property worth protecting when something sits in front of a rule about money.
Its health indicator is off by default for the same reason: a cache should not
decide whether an instance is considered live.

The risk thresholds are reasoned rather than fitted. They are configurable
because the right values depend on the corridor and cannot be derived from
first principles, and nothing here has been tuned against real fraud data.

The deployed instance hands out tokens to anyone, so its data is effectively
public. That is fine for a sandbox and would not be fine anywhere else.

## Sources

- 2024 FinAccess Household Survey, Central Bank of Kenya, KNBS and FSD Kenya, sections 4.5 and 4.6: https://www.centralbank.go.ke/wp-content/uploads/2024/12/2024-FINACCESS-HOUSEHOLD-SURVEY-MAIN-REPORT.pdf
- Central Bank of Kenya mobile payments statistics: https://www.centralbank.go.ke/national-payments-system/mobile-payments/
- GSMA State of the Industry Report on Mobile Money 2026: https://www.gsma.com/sotir/
- CGAP, solutions to protect consumers from fraud in digital finance, May 2026: https://www.cgap.org/research/publication/solutions-to-protect-consumers-fraud-in-digital-finance
- M-PESA Daraja result codes, from the documentation as archived before the portal moved behind sign in: https://web.archive.org/web/20210612172916/https://developer.safaricom.co.ke/docs
- Stripe, idempotent requests: https://docs.stripe.com/api/idempotent_requests
- Stripe engineering, designing robust and predictable APIs with idempotency: https://stripe.com/blog/idempotency
- Square, idempotency: https://developer.squareup.com/docs/build-basics/common-api-patterns/idempotency
- Square engineering, Books, an immutable double entry accounting database service: https://developer.squareup.com/blog/books-an-immutable-double-entry-accounting-database-service/
- Modern Treasury, ledger guarantees: https://docs.moderntreasury.com/ledgers/docs/ledgers-guarantees
