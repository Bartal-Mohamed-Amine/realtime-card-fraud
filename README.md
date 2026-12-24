# Accept or refuse?

When you pay by card, someone has a few milliseconds to say yes or no. This project is that someone: a small payment system in Java that reads each payment, compares it with the habits of the card, and answers before the shop notices.

**[Watch it work](https://bartal-mohamed-amine.github.io/realtime-card-fraud/)** (a recording of the real system)

[![The live screen: money saved, and the last payments printed as receipts](docs/screen.png)](https://bartal-mohamed-amine.github.io/realtime-card-fraud/)

## Does it work?

Tested on 575,786 payments from 30 days that the model never saw, with 1,249 frauds among them:

| | Stolen money saved | Honest payments refused, in 10,000 | Cost of all mistakes, per day |
|---|---|---|---|
| Accept everything | 0% | 0 | 48,500 DH |
| Hand-written rules | 26% | 19 | 38,800 DH |
| **This system** | **77%** | **21** | **14,700 DH** |

And it is fast. Time to answer, network included, on one GitHub machine with 4 cores that also runs Redis, Kafka and the test itself:

| Payments per second | Half answered in | 99% answered in | Slowest |
|---|---|---|---|
| 500 | 0.4 ms | 2.7 ms | 9 ms |
| 1,000 | 0.4 ms | 6.8 ms | 108 ms |
| 2,000 | 0.4 ms | 3.5 ms | 73 ms |
| 3,000 | 0.4 ms | 3.3 ms | 14 ms |

In the second run, something paused for a moment, and I did not find out what: 70 payments out of 30,000 waited more than 100 ms for their history, and were answered "try again". Every payment got an answer.

The payments are simulated, because banks do not publish theirs. **These percentages measure the method, not what a real bank would get.**

## The idea: a mistake has a price

Most fraud detectors use one limit: refuse above a certain chance of fraud. But refusing a coffee and refusing a television are not the same mistake.

So the system compares two costs for each payment. If it accepts a fraud, the bank loses the amount, plus 100 DH to treat the complaint. If it refuses an honest customer, that costs 80 DH in lost fees and anger. It refuses only when the first risk is the larger one. With the same model, this costs 20% less than the best single limit.

The two prices are my assumptions. They are at the top of [`model/train.py`](model/train.py), and changing them changes the decisions.

## What happens to a payment

```mermaid
flowchart LR
  S[Shop] -- ISO 8583 --> A[Java<br>payment system]
  A <-- "habits of the card" --> R[(Redis)]
  A -- "yes or no" --> S
  A -. "every decision" .-> K[[Kafka]] --> L[Live screen]
```

1. The shop sends an **ISO 8583** message, the format that card payments have used since the eighties. The reader is written from scratch, and 50,000 damaged messages cannot crash it.
2. **Redis** gives what we know about the card: its usual amounts, its countries, its last 24 payments.
3. **734 small trees** give a chance of fraud. They are trained with LightGBM in Python and run in plain Java.
4. The shop gets its answer. When it is no, the system also knows why.
5. **Kafka** receives the decision afterwards, so a slow Kafka never makes a shop wait.

## The hard parts

**Training and reality must see the same thing.** Many models fail because the numbers are computed one way for training and another way in production. Here the same Java class does both. A test also checks that Python and Java give the same score to 300 payments.

**Two payments at the same moment.** If a thief uses a card in two places at once, neither payment may erase the other. The write to Redis succeeds only if nobody changed the history since it was read. If somebody did, the payment is judged again.

**The same message twice.** When a shop loses the answer, it asks again. It must get the same answer, and the customer must pay once.

**Redis stops.** A shop cannot wait. After 100 ms the system answers without the history: small payments in Moroccan shops still work, the others are asked to try again.

**Card numbers are secret.** They are hashed with a key as soon as they arrive. Redis, Kafka, the logs and the screen never see them. The simulated cards start with 999999, which no bank uses.

## What it gets wrong

- **A stolen wallet is hard to catch.** Only 40% of those payments are stopped, because the first ones look like ordinary shopping.
- **Most refusals are still mistakes.** About 6 out of 10 refused payments were honest. A real bank would ask the customer to confirm on the phone instead of refusing.
- **New cards suffer more:** 38 honest refusals in 10,000, because there are no habits to compare with.
- **I invented both the thieves and the detector.** I gave honest people strange habits (trips, shopping days, big purchases) and made a quarter of the thieves careful, but real thieves have more imagination.
- **It is not a bank.** It does not check balances, PIN codes or card expiry, it accepts only dirhams, and the line is not encrypted.

## Try it

```bash
docker compose up --build     # then open http://localhost:8080 and wait a minute
```

```bash
mvn verify                    # 25 tests, 4 of them with a real Redis and Kafka (needs Docker)
```

To train the model again:

```bash
mvn -q package -DskipTests
java -cp target/classes io.github.bartal.cards.tools.Dataset model/payments.csv
pip install -r model/requirements.txt && python model/train.py model/payments.csv
```

MIT license.
