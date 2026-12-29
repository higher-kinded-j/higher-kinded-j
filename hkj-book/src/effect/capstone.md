<!-- description: Place an order in one Java service method with Higher-Kinded-J: validate, find, price, pay, save and notify as six lines on a VResultPath, each outcome tested. -->

# Capstone: Placing an Order

_One service method that takes an order through six steps, each in the shape its own page taught._

~~~admonish info title="What You'll Learn"
- Read a whole service method as six steps, one to a line
- Bring a `ValidationPath`, an `EitherPath` and a `VTaskPath` onto one `VResultPath`
- Say what each outcome has done: what was charged, what was saved and who was told
- Keep a step that may fail from failing the order
- Answer each outcome over HTTP with a status of its own
~~~

~~~admonish example title="See Example Code"
**The code on this page is [OrderService.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/capstone/OrderService.java) and its [OrderServiceTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/capstone/OrderServiceTest.java)**: the page includes them, so the build compiles and runs them. [PlacingAnOrderBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/capstone/PlacingAnOrderBook.java) prints the outcomes. The endpoint is [OrderController.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/capstone/OrderController.java), with its [OrderControllerTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/capstone/OrderControllerTest.java).
~~~

Each page before this one took one step of the order service. This page puts the steps in one method. A customer's request arrives to pay for an order the service already holds, giving their name, their email address and the lines they expect to be charged for. The method checks the request, finds the order, prices it, charges the card, stores the order as paid and tells the customer.

---

## The method {#the-method}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/capstone/OrderService.java:place}}
```

`place` is a [`ForPath` comprehension](forpath_comprehension.md#on-a-path-that-waits) on a `VResultPath<OrderError, Placed>`. Each `from` is one step, and `bound` holds the values of the steps before it, so `charged` can take the order and its price. `yield` is given all six values, and builds the answer from them:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/capstone/OrderService.java:records}}
```

The request is checked when `place` is called, since checking calls no service. Every other step waits until the path is run, and a `Left` from any of them ends the run there. `OrderServiceTest` builds the path and finds nothing searched or charged. Its `Desk` holds the test's stand-ins, each counting what it was asked:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/capstone/OrderServiceTest.java:waits}}
```

---

## One run, drawn {#one-run-drawn}

A test runs `place` with a good request for a new order, and draws each step with the track its value left on:

<pre class="hkj-railway-diagram" role="img" aria-label="Placing an order with a good request. All six steps, validate, find, price, pay, save and notify, leave their value on the success track as a Right.">
{{#include ../../../hkj-examples/src/test/resources/golden/effect-capstone-placed.html.golden}}</pre>

The same run with a card the gateway declines:

<pre class="hkj-railway-diagram" role="img" aria-label="Placing an order with a card the gateway declines. Validate, find and price leave a Right on the success track. Pay moves to the failure track with a Left holding PaymentDeclined. Save and notify are skipped.">
{{#include ../../../hkj-examples/src/test/resources/golden/effect-capstone-declined.html.golden}}</pre>

In words: the charge was refused, so nothing was saved and no one was told. The caller gets a `Left` holding `PaymentDeclined`.

---

## Each line, and the page behind it {#each-line}

| Line | Step | Where its shape was taught |
|---|---|---|
| `accepted` | validate | [ValidationPath](path_validation.md#joining-the-railway) |
| `payable` | find | [Quickstart](quickstart.md#the-method) for the chain, [VResultPath](path_vresult.md#in-use) for making it wait |
| `priced` | price | [VTaskPath](path_vtask.md#in-use), and [The Railway](effect_path_overview.md#recover) for the courier's fallback |
| `charged` | pay | [EitherPath](path_either.md#in-use) for the typed errors, [VResultPath](path_vresult.md#in-use) for the time limit |
| `saved` | save | [Quickstart](quickstart.md#the-method) |
| `notified` | notify | [this page](#notify) |

Each of the first five is a shape from its page. Find and pay were on a `VResultPath` already. Validate, price and save were not, and how each is brought across is what this section adds.

### validate {#validate}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/capstone/OrderService.java:validate}}
```

`validate` is the ValidationPath page's method, unchanged, and it keeps every fault. `toEitherPath()` moves the list to a `Left`, and `mapError` wraps it in `Rejected`, one case of the service's own error. `Path.vresultEither` takes the `Either` that results, and puts it on a `VResultPath`.

`map(NewOrder::customer)` keeps the checked customer and lets the lines go. The order on record already has its lines, and those are the ones priced. The request's lines are checked so that a customer who asks for something malformed is told, before anything is charged.

### find {#find}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/capstone/OrderService.java:find}}
```

The inside is the Quickstart's chain: `Path.maybe` for the repository's `Optional`, `toEitherPath` to name the missing order, and `via` for a rule. `Path.vresultDefer` wraps it, so the repository is not asked until the path is run. The rule is new: it refuses an order that has shipped, as the Quickstart's did, and also one that has been paid for.

### price {#price}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/capstone/OrderService.java:price}}
```

This is the VTaskPath page's step with both guards on both calls. There the rate had a fallback and the courier a time limit. Here each has both, and the courier's fallback is The Railway's standard charge. Each call is also detached before its limit, as the VTaskPath page's [Timeouts](path_vtask.md#timeouts) shows, so a call that ignores the interrupt is left behind at the limit, not waited for. It keeps its connection until it ends, so give its client a read timeout too. The two are still asked at the same time. A `VTaskPath` has no typed error, so one more method brings it across:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/capstone/OrderService.java:handled}}
```

The price here is the goods plus the courier's quote. The earlier pages charged for the goods alone, so their receipts were for 40.00, and this one is for 43.50.

### pay {#pay}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/capstone/OrderService.java:pay}}
```

This is the VResultPath page's `charge`: one attempt, a circuit breaker, and a time limit that lands as `PaymentUnavailable`. One thing differs. That page charged the order's total, and this one charges the price the step before worked out, which is why `place` hands it `bound._3()`.

The charge is not detached, unlike the calls either side of it. A detached charge could still be running, and take the money, after the caller had been told `PaymentUnavailable`. So the step waits for the call to stop, and a gateway client that ignores the interrupt holds the order past the limit: give that client a read timeout of its own.

A charge that the limit cuts short does not count towards opening the circuit, as [that page](path_vresult.md#in-use) says. So a gateway that is only slow is asked again for the next order. To count it, give the breaker a `callTimeout` shorter than the limit. The caller is still told `PaymentUnavailable`, as `OrderServiceTest` holds.

### save {#save}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/capstone/OrderService.java:save}}
```

`paid` copies the order with the status `PAID`, as the Quickstart's did. The repository's `save` returns the stored order, so `Either.right` is all the step needs. By this line the card has been charged. [What the method leaves to you](#what-it-leaves) says what that means for a save that fails.

---

## A step that does not fail the order {#notify}

No earlier page taught notify, because its rule is new. The customer has paid by the time the notice goes out. A mail server that is down must not turn a paid order into an error.

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/capstone/OrderService.java:notify}}
```

The call may throw and may hang, so it is detached and takes `withTimeout`, and then `handleError` gives `false` in place of either failure. The step always succeeds. What it carries is whether the customer is known to have been told, and `Placed` reports it as `notified`. A caller can send the notice again later without asking what went wrong, though a notice the limit left behind may still arrive, so the customer may get two.

The notice goes to the address in the request, which is the one validate checked, and `OrderServiceTest` holds that with a request whose address differs from the stored order's. Nothing here checks that the caller may act on the order: [What the method leaves to you](#what-it-leaves) says where that belongs.

`OrderServiceTest` takes the notifier down, and finds the order paid, stored and reported as not notified:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/capstone/OrderServiceTest.java:notice}}
```

---

## What each outcome has done {#outcomes}

`unsafeRun()` runs the path and hands back the `Either`. Here it is for a good request, the same request again, a bad request, an unknown order and a declined card:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/capstone/PlacingAnOrderBook.java:outcomes}}
```

An `Either` says how the run ended. A caller also needs to know what the run did on the way, and `OrderServiceTest` holds that for each outcome:

| Outcome | Searched | Charged | Saved as paid | Told |
|---|---|---|---|---|
| `Right(Placed)` | yes | once | yes | yes, or `notified=false` |
| `Left(Rejected)` | no | no | no | no |
| `Left(NotFound)`, `Left(AlreadyShipped)`, `Left(AlreadyPaid)` | yes | no | no | no |
| `Left(PaymentDeclined)` | yes | asked once, refused | no | no |
| `Left(PaymentUnavailable)`, from the time limit | yes | asked once, answer unknown | no | no |
| `Left(PaymentUnavailable)`, from an open circuit | yes | not asked | no | no |

`PaymentUnavailable` has two sources, and the error does not say which. After a time limit the gateway may have taken the money. After an open circuit it was never asked:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/capstone/OrderServiceTest.java:open}}
```

A run can also throw. A gateway that throws, where it should have answered, is a fault and not a refusal: the run throws, and nothing is saved. `OrderServiceTest` holds that too.

~~~admonish note title="`OrderError` so far"
`NotFound`, `AlreadyShipped`, and `CheckoutError` with `PaymentDeclined` and `PaymentUnavailable`. This page adds two more cases to `CheckoutError`: `Rejected`, which carries a refused request's faults, and `AlreadyPaid`.
~~~

---

## What the method leaves to you {#what-it-leaves}

The method is short because it does not do four things, and a real service needs each of them:

- **The check in find is not a lock.** Two calls for one order at the same moment can both find it `NEW`, and then both charge. An idempotency key sent with the charge is the usual remedy, since a gateway that takes one charges once for a key however often it is asked.
- **No transaction spans the charge.** Find and save are two repository calls, with another company's call between them. A save that throws before it writes leaves a charged card, an order that says `NEW`, and a run that throws without the receipt, as `OrderServiceTest` holds. Matching the two needs the gateway's record of its charges, which `PaymentGateway` lacks.
- **Nothing checks who is asking.** Any caller with an order's id can place it, and have the receipt sent to their own address. That check is authorisation, and belongs at the boundary, before `place` is called.
- **One time limit serves four calls.** The rate service, the courier, the gateway and the notifier all take the same `limit`. A real service gives each its own.

---

## At the Spring boundary {#spring-boundary}

The method returns a path, and a controller is where the path runs. When a controller returns an `EitherPath`, the [Spring Boot starter](../spring/spring_boot_integration.md) writes it as the response. It has no handler for a `VResultPath`, so the controller converts at the edge, as the [VResultPath page](path_vresult.md) said:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/capstone/OrderController.java:controller}}
```

`toEitherPath()` runs the path on the request's thread and keeps the typed `Left`, so that thread waits for the run. `toVTaskPath(...)` would free it, but turns the `Left` into an exception, and the status of each case goes with it.

The controller does not check who is asking. That is the check [What the method leaves to you](#what-it-leaves) puts at the boundary: whatever secures the endpoint confirms that the caller may act on the order before `place` runs.

The starter writes a `Right` as its value with status 200, and a `Left` as an error body with a status chosen for the error's type.

`OrderError` knows nothing of HTTP, so each case's status is set in the application's configuration. These lines go in `application.properties`:

```properties
{{#include ../../../hkj-examples/src/test/resources/effect-capstone-statuses.properties:statuses}}
```

`NotFound` needs no entry: the starter reads "not found" in the name of a class and answers 404. An error that nothing maps is answered 400. [Error Status Mapping](../spring/spring_boot_integration.md#error-status-mapping) has every rule, including an annotation for an error type that may know its own status.

Here are three requests for one order: a bad request, a good one, and the good one again. Each answer's JSON is laid out for reading.

```text
{{#include ../../../hkj-examples/src/test/resources/golden/effect-capstone-http.golden}}
```

Four things about those answers:

- **A `Right` is written bare, and a `Left` in an envelope.** The 200 is the `Placed` record. Each refusal is `success` and `error`, in an order that is not fixed.
- **The body does not name the case.** `error` holds the record's fields, so `AlreadyPaid` and `AlreadyShipped`, both 409, look the same to a caller. Give each case its own status, or a field that names it, where a caller must tell them apart.
- **A 503 here does not mean nothing happened.** `PaymentUnavailable` has [two sources](#outcomes), and after a time limit the gateway may have taken the money. A caller that retries on 503 can charge twice, so tell it to find out first.
- **A run that throws is not a `Left`.** A gateway that throws leaves the controller as an exception, and Spring's own error handling answers it.

`OrderControllerTest` is a `@WebMvcTest` slice that holds the status of every case and the transcript, and [Slice Testing with `@WebMvcTest`](../spring/spring_boot_integration.md#slice-testing-with-webmvctest) says how such a test is set up. Its `backstage` stands in for the orders and the gateway, and `place` posts a request:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/capstone/OrderControllerTest.java:declined}}
```

~~~admonish tip title="You can ship now"
You have a whole service method on one typed railway, with a test for what each outcome has charged, saved and sent. Every line of it came from a page you have read. [Check Your Understanding](self_check.md) asks twelve questions on those pages, and the rest of the chapter is for when a task sends you there.
~~~

~~~admonish question title="Checkpoint: a request with three faults" id="check-capstone-refused"
A request arrives with a blank name, an email address with no `@`, and a second line asking for none of an item. The order it names is new. Before you read on: how many faults does the caller get, and how many times is the repository searched?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-capstone-refused-answer"
**Three faults, and no search.** `validate` checks every field and keeps every fault, so `Rejected` carries all three. It is the first line of the comprehension and its `Left` ends the run, so the repository, the gateway and the notifier are never called. Where this lives: [validate](#validate).

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/capstone/OrderServiceTest.java:refused}}
```
~~~

~~~admonish question title="Checkpoint: the gateway does not answer" id="check-capstone-stalled"
The request is good and the order is new, but the gateway does not answer within the limit. Before you read on: what does the caller get, how many times was the gateway asked, and what status does the order have on record?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-capstone-stalled-answer"
**A `Left` holding `PaymentUnavailable`, one charge, and an order still `NEW`.** The time limit puts its error on the typed track, so nothing is thrown, and save never runs. The gateway was asked once and may have taken the money. A caller cannot tell this from an open circuit by the error alone, so it treats `PaymentUnavailable` as "find out", not as "nothing happened". Where this lives: [pay](#pay) and [What each outcome has done](#outcomes).

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/capstone/OrderServiceTest.java:stalled}}
```
~~~

~~~admonish info title="Hands-On Learning"
Build chains like these yourself in the [Effect API journey](../tutorials/effect/effect_journey.md): [Tutorial01_EffectPathBasics.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/effect/Tutorial01_EffectPathBasics.java) and [Tutorial02_EffectPathAdvanced.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/effect/Tutorial02_EffectPathAdvanced.java).
~~~

~~~admonish tip title="See Also"
- [Path Types Overview](path_types.md): the Paths this lane did not need
- [Resilience](../resilience/ch_intro.md): retry, breaker and bulkhead for the calls that are safe to repeat
- [Capstone: An Order Desk](../optics/capstone.md): the same order service, amended with optics
- [Mapping at the Boundary](../mapping/ch_intro.md): the same service's requests and responses
~~~

---

**Previous:** [VResultPath](path_vresult.md)
**Next:** [Check Your Understanding](self_check.md)
