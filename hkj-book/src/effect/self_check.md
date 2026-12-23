<!-- description: Twelve questions on the Effect Path API's read-in-order pages, from which Path to choose to writing a step of your own, each answer proved by a test the build runs. -->

# Check Your Understanding

_Twelve questions on the Quickstart through the Capstone, each answer proved by the build._

These questions cover the pages from the [Quickstart](quickstart.md) to [the Capstone](capstone.md). They start with recall and end with writing code of your own, and they do not follow page order, on purpose. Answer each question before you open its answer, in your head or on paper. Each answer ends with a link to the section that teaches it, and [Where to go next](#where-to-go-next) turns your score into a plan.

~~~admonish question title="Checkpoint 1: three jobs, three Paths" id="check-self-which-path"
Name the Path you would return from each of these:

1. a search that may find nothing, and has no reason to give;
2. a check of a customer's form, which must report every fault at once;
3. a call to another company's service, which blocks, and whose refusals the caller must tell apart.
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-self-which-path-answer"
**`MaybePath`, `ValidationPath` and `VResultPath`.** A `MaybePath` holds a value or nothing. A `ValidationPath` keeps every error its builder collects. A `VResultPath` waits to be run, and holds a typed error beside the value. The order service uses each for exactly this: `Path.maybe` round the search, `validate` for the request, and `charge` for the gateway. Each is compiled and tested with its page.

Where this lives: [The method](quickstart.md#the-method), [checking a request](path_validation.md#in-use) and [paying for an order](path_vresult.md#in-use).
~~~

~~~admonish question title="Checkpoint 2: a search that finds nothing" id="check-self-empty-search"
`orders.findById(id)` gives an `Optional<Order>`, and this id finds nothing. What does `Path.maybe(orders.findById(id))` hold: an empty `Optional`, or nothing at all? What does `.toEitherPath(OrderError.notFound(id)).run()` then give?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-self-empty-search-answer"
**Nothing at all, and then a `Left` holding `NotFound`.** `Path.maybe` takes the value out of the `Optional`. A value inside becomes the path's value, and an empty one becomes `Nothing`, so the type is `MaybePath<Order>` with no `Optional` left in it. `toEitherPath` then names the error for the empty case:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/selfcheck/SelfCheckBookTest.java:empty_search}}
```

Where this lives: [The method](quickstart.md#the-method) and [The railway model](effect_path_overview.md#the-railway-model).
~~~

~~~admonish question title="Checkpoint 3: who has charged?" id="check-self-charged-when"
Two methods each return a `VResultPath` built round one call to the gateway. The first writes `Path.vresultEither(gateway.charge(order, amount))`. The second writes `Path.vresultDefer(() -> gateway.charge(order, amount))`. Neither caller has run its path. How many charges has each gateway seen?

Each caller then calls `unsafeRun()` twice. How many has each gateway seen now?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-self-charged-when-answer"
**One and none; then one and two.** A `VResultPath` waits to be run, but it can only hold back the work it was given as a supplier. `Path.vresultEither` is given a result, so the charge was made in order to build the path, and no run makes another. `Path.vresultDefer` is given a supplier, which each run calls again:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/selfcheck/SelfCheckBookTest.java:charged_when}}
```

Where this lives: [On a Path that waits](forpath_comprehension.md#on-a-path-that-waits) and [The method](capstone.md#the-method), whose request is checked when `place` is called.
~~~

~~~admonish question title="Checkpoint 4: a rule called with map" id="check-self-mapped-rule"
A colleague calls the Quickstart's rule with `map`, and lets `var` name the type:

<!-- verify:reports "map() here nests the effect" -->
```java
var checked =
    Path.maybe(orders.findById(id))
        .toEitherPath(OrderError.notFound(id))
        .map(order -> requireNotShipped(order));
```

javac accepts it. The order has shipped. Is `checked.run()` a `Left` or a `Right`?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-self-mapped-rule-answer"
**A `Right`.** `map` wraps whatever its function returns, and this function returns a Path. So the outer path is a success, and the refusal sits inside it, on a path nobody reads:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/selfcheck/SelfCheckBookTest.java:hidden_refusal}}
```

The Quickstart's version failed to compile only because it declared the type. With the build plugin, the HKJ checker warns on this line with `map() here nests the effect`.

Where this lives: [The method](quickstart.md#the-method) and [via: a step that may switch](effect_path_overview.md#via).
~~~

~~~admonish question title="Checkpoint 5: two faults in one line" id="check-self-chained-checks"
A colleague checks one line of a request by chaining its two checks:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/selfcheck/SelfCheckBook.java:line_chained}}
```

A line arrives with a blank SKU and a quantity of 0. How many errors does `chained(line).run()` hold? How many would `Path.fields()` report for the same line?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-self-chained-checks-answer"
**One, and two.** `via` runs its step only on a valid value, so the blank SKU ends the chain and the quantity is never checked. The builder runs every check, whatever the others found, and labels each error:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/selfcheck/SelfCheckBook.java:line_assembled}}
```

`SelfCheckBookTest` finds `is required` from the chain. From the builder it finds `sku: is required` and `quantity: must be at least 1`.

Where this lives: [checking a request](path_validation.md#in-use) and [Error accumulation](path_validation.md#error-accumulation-the-point-of-it-all).
~~~

~~~admonish question title="Checkpoint 6: what a step is given" id="check-self-bound"
Here is the Capstone's method:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/capstone/OrderService.java:place}}
```

On the line marked `// pay`, what are `bound._1()`, `bound._2()` and `bound._3()`? Is `yield` given a tuple too?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-self-bound-answer"
**The customer, the order and the price; and no, `yield` is given six parameters of its own.** A step in a comprehension is given every value bound so far, as a tuple numbered in the order the values were bound. Validate bound the customer, find the order, and price the price. The receipt is what the pay line itself binds, so it is not in the tuple yet. `SelfCheckBookTest` finds the gateway asked for 43.50, which is the price, where the order's goods alone come to 40.00.

Where this lives: [ForPath in use](forpath_comprehension.md#in-use) and [The method](capstone.md#the-method).
~~~

~~~admonish question title="Checkpoint 7: a slow morning" id="check-self-slow-gateway"
The gateway is slow all morning. Five customers in a row place an order through the Capstone's `place`, and each charge runs out of time. The circuit breaker is set to open after two failures. What does each caller get? Is the circuit open when the sixth customer arrives?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-self-slow-gateway-answer"
**Each gets a `Left` holding `PaymentUnavailable`, and the circuit is still closed.** The time limit wraps the breaker, and cuts the charge short before the breaker has seen it succeed or throw. So a gateway that is only slow never opens the circuit, and the sixth customer waits as long as the first five did. The breaker's own `callTimeout` is the setting that counts a slow call. `SelfCheckBookTest` holds this, and counts five charges: the gateway was asked each time, and may have taken the money.

Where this lives: [VResultPath in use](path_vresult.md#in-use) and [What each outcome has done](capstone.md#outcomes).
~~~

~~~admonish question title="Checkpoint 8: would you approve it?" id="check-self-retried-charge"
A colleague adds a retry to the charge, for a gateway whose connection sometimes drops:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/selfcheck/SelfCheckBook.java:retried}}
```

Would you approve it?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-self-retried-charge-answer"
**No: it can charge the card twice.** A retry repeats a call that threw, and a call that threw may still have taken the money. Here the gateway takes the payment, the connection drops, and the retry asks again:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/selfcheck/SelfCheckBookTest.java:charged_twice}}
```

A declined card is not the danger, since a `Left` is an answer and is not retried, as VResultPath's own checkpoint showed. Leave the retry off a charge, or send an idempotency key with it.

Where this lives: [VResultPath in use](path_vresult.md#in-use) and [What the method leaves to you](capstone.md#what-it-leaves).
~~~

~~~admonish question title="Checkpoint 9: two searches at once" id="check-self-both-orders"
A customer asks to merge two orders. Both must be found, the caller must be told which one is missing, and neither search should wait for the other. Which Path does each search return? Which joins the two: `zipWith` or `ForPath.par`?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-self-both-orders-answer"
**A `VResultPath`, joined with `ForPath.par`.** A search that may refuse with `NotFound` needs a typed error. It must also wait to be run, or there is no work left to start at once. On a `VResultPath`, `zipWith` runs its two paths one after the other, and `par` starts both:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/selfcheck/SelfCheckBook.java:both_orders}}
```

The first `Left` to arrive becomes the result. `SelfCheckBookTest` makes each search wait until the other has started, and finds `NotFound` when one order is missing.

Where this lives: [Several calls in one comprehension](path_vresult.md#several-calls) and [Typed errors, run at once](forpath_comprehension.md#vresultpath-typed-errors-run-at-once).
~~~

~~~admonish question title="Checkpoint 10: an unknown order is new" id="check-self-status-or-new"
Write a method that takes an `EitherPath<OrderError, Order>` and gives the order's status. An id nobody has counts as `NEW`. Every other error passes on unchanged.
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-self-status-or-new-answer"
**`recoverWith`, with a success for `NotFound` and the same error back for the rest:**

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/selfcheck/SelfCheckBook.java:status_or_new}}
```

`recover` would not do. It puts a value in place of every error, `AlreadyShipped` included. `recoverWith` puts a Path there, and that Path may be a failure.

Where this lives: [Operators as railway switches](effect_path_overview.md#operators-as-railway-switches) and [Error Handling](path_either.md#error-handling).
~~~

~~~admonish question title="Checkpoint 11: delivery in euros" id="check-self-delivery"
Write a method that gives the courier's quote in euros, as a `VTaskPath<BigDecimal>`. Ask the rate service and the courier at the same time. Use a stored rate when the rate service fails. A courier that fails should fail the path.
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-self-delivery-answer"
**`handleError` on the rate alone, then `parZipWith`:**

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/selfcheck/SelfCheckBook.java:delivery_in_euros}}
```

A quote of 3.50 comes to 4.10 at a rate of 1.17, and to 4.03 at the stored 1.15 when the rate service is down. A courier that is down fails the path with its `IOException`. `ForPath.par(rate, quote).yield(...)` is the same join, and counts as right. `handleError` after the join does not: it would hide the courier's failure as well.

Where this lives: [VTaskPath in use](path_vtask.md#in-use) and [Steps that need nothing from each other](forpath_comprehension.md#independent-steps).
~~~

~~~admonish question title="Checkpoint 12: a time limit with a name" id="check-self-charge-within"
Write the charge as a `VResultPath<OrderError, PaymentReceipt>`. A declined card becomes `PaymentDeclined`. A gateway that does not answer within a limit becomes `PaymentUnavailable`, and nothing is thrown.
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-self-charge-within-answer"
**`Path.vresultDefer`, then `mapError`, then `withTimeout` with the error the limit becomes:**

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/selfcheck/SelfCheckBook.java:charge_within}}
```

The second argument of `withTimeout` is what puts the timeout on the typed track. `SelfCheckBookTest` stalls the gateway and finds a `Left` holding `PaymentUnavailable`, after one charge.

Where this lives: [VResultPath in use](path_vresult.md#in-use).
~~~

~~~admonish example title="See Example Code"
**The code on this page is [SelfCheckBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/selfcheck/SelfCheckBook.java) and [SelfCheckBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/selfcheck/SelfCheckBookTest.java)**: the page includes both, and the test asserts every result an answer predicts. The answers drawn from the earlier pages are proved by those pages' own tests, and the build holds the HKJ checker to the warning Checkpoint 4 quotes. Open them after the twelve, since they hold the answers.
~~~

---

## Where to go next {#where-to-go-next}

A question counts when every part of your answer was right before you opened it, and code you wrote counts when it does what the answer's does. Whatever your score, open the *Where this lives* link of any answer you missed.

| Your score | Next step |
|---|---|
| 10 to 12, with Checkpoints 11 and 12 among them | You can ship. Read the rest of the chapter as a task calls for it: [Path Types Overview](path_types.md) for the other Paths, [Resilience Patterns](../resilience/ch_intro.md) for the calls that are safe to repeat, and [Look It Up](look_it_up.md) for an answer to a specific question |
| Any other score from 6 to 11 | Reread the sections you missed, try those questions again, then carry on as for 10 to 12 |
| 5 or fewer | Go back to the [Quickstart](quickstart.md) and read each page through to [the Capstone](capstone.md), working the [Effect API journey](../tutorials/effect/effect_journey.md) alongside, then take the questions again |

---

**Previous:** [Capstone: Placing an Order](capstone.md)
**Next:** [Path Types Overview](path_types.md)
