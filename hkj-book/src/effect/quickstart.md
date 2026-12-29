<!-- description: Write one Java service method with typed errors using the Effect Path API: find an order, apply a rule, change it and save it, in one expression. -->

# Quickstart: One Service Method {#quickstart}

_Find an order, apply a rule, change it and save it, with a typed error for each reason it can refuse._

~~~admonish info title="What You'll Learn"
- Write a service method as one Effect Path expression
- Choose `via` or `map` for a step
- Predict what the method returns for a missing order and for a refused one
- Say which steps run after a failure, and in what order the others run
~~~

~~~admonish example title="See Example Code"
**The code on this page is [QuickstartBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/quickstart/QuickstartBook.java) and its [QuickstartBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/quickstart/QuickstartBookTest.java)** - the page includes them directly, so they are compiled and tested with the library.
~~~

This page assumes you have Higher-Kinded-J on your classpath. If not, start with the [book-level Quickstart](../quickstart.md).

You do not need to understand higher-kinded types, typeclasses, or the Kind encoding to use any of the code on this page. Path types are ordinary Java values you chain with familiar methods.

## The method {#the-method}

An order service marks an order as paid. The order may not exist, and an order that has shipped must not change. The method needs two imports from the library, beside the order service's own types:

<!-- verify -->
```java
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
```

Here is the whole method, where `orders` is the service's repository:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/quickstart/QuickstartBook.java:service}}
```

It reads top to bottom, one step to a line:

1. `orders.findById(id)` is a Spring Data-style search, which gives an `Optional<Order>`. `Path.maybe` wraps it in a `MaybePath`, so the next steps apply only when an order was found.
2. `toEitherPath` names the error for an empty search. From here the value is an `EitherPath<OrderError, Order>`: an order, or the reason there is none.
3. `via` runs a step that can itself refuse. `requireNotShipped` gives the order back, or an `AlreadyShipped` error.
4. `map` runs a step with no error of its own to report, and wraps whatever the step returns: `paid` copies the order with the status `PAID`, and `orders.save` stores the copy.

`OrderError` is a sealed interface with a record for each refusal, `NotFound` and `AlreadyShipped` among them. Its factory `notFound` returns an `OrderError`, not a `NotFound`, which leaves a later step free to give any other error. Write `new OrderError.NotFound(id)` there and javac rejects the `via`, as [a chain typed on one variant](compiler_errors.md#a-chain-typed-on-one-variant) explains.

The rule that `via` calls is an ordinary method that returns a Path:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/quickstart/QuickstartBook.java:rule}}
```

## What it returns {#what-it-returns}

`run()` hands over a plain [`Either`](../monads/either_monad.md): a `Right` holding the order, or a `Left` holding the error. Here it is for an order that can be paid, an id nobody has, and an order that has shipped:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/quickstart/QuickstartBook.java:outcomes}}
```

No step checks whether the one before it failed. Once a step fails, the error travels to the end and the steps after it are skipped:

<pre class="hkj-railway-diagram" role="img" aria-label="The method's four steps on a railway. On the success track the order passes find, the not-shipped rule, paid and save, and leaves as a Right. A search that finds nothing drops to the failure track as NotFound, and the rule drops a shipped order there as AlreadyShipped. Either error leaves as a Left, and no later step runs.">
<span class="hkj-rail-ok"><b>Success</b> ═●═══════●═════════●════●═▶ Right</span>
<span class="hkj-rail-ok">        find  notShipped  paid save</span>
          ╲       ╲
<span class="hkj-rail-err"><b>Failure</b> ───●───────●───────────────▶ Left</span>
<span class="hkj-rail-err">       NotFound  AlreadyShipped</span>
</pre>

In words: the method returns the first error a step gave, or the saved order when no step gave one.

Only a refusal the method names becomes a `Left`. If the repository itself throws, say because the database is down, `markPaid` throws that exception too, and no Path comes back. [TryPath](path_try.md) is the Path that holds an exception as a value.

An `EitherPath` does its work as each line is reached, top to bottom, so the order is saved by the time `markPaid` returns. `run()` only hands over the result, however often it is called:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/quickstart/QuickstartBookTest.java:eager}}
```

[The Railway](effect_path_overview.md) says which Paths wait to be run.

~~~admonish tip title="You can ship now"
This is enough to write a service method with a typed error: wrap the search, name the missing case, chain rules with `via` and plain changes with `map`. With the [Spring Boot starter](../spring/spring_boot_integration.md) a controller can return the `EitherPath` as it is; without it, switch over the `Either` from `run()`.
~~~

~~~admonish question title="Checkpoint: the rule moved last" id="check-quickstart-rule-last"
A colleague moves `.via(QuickstartBook::requireNotShipped)` to the end of the chain, after the two `map` steps. The method is called with the id of an order that has shipped. What does `run()` give, and what status is on record afterwards?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-quickstart-rule-last-answer"
**A `Right`, and the shipped order is on record as `PAID`.** The steps run top to bottom, and each is given what the step before it returned. So `paid` and `save` ran first, and the rule was handed an order whose status was already `PAID`, which it does not refuse. A rule guards only the steps after it. `QuickstartBookTest` holds this. Where this lives: [What it returns](#what-it-returns).
~~~

~~~admonish question title="Checkpoint: map or via?" id="check-quickstart-map-or-via"
A colleague calls the rule with `map` where the method uses `via`:

`.map(order -> requireNotShipped(order))`

The result is declared as `EitherPath<OrderError, Order>`. Does it compile?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-quickstart-map-or-via-answer"
**No.** `map` wraps whatever its function returns, and this function returns a Path, so the result is a Path inside a Path. javac reports "incompatible types": the declared type wants an `Order`, and the function gives an `EitherPath`. `via` is the step for a function that returns a Path. Where this lives: [The method](#the-method).

<!-- verify:rejects "incompatible types" -->
```java
EitherPath<OrderError, Order> checked =
    Path.maybe(orders.findById(id))
        .toEitherPath(OrderError.notFound(id))
        .map(order -> requireNotShipped(order));
```
~~~

~~~admonish tip title="See Also"
- [The Railway](effect_path_overview.md): the model behind `map`, `via` and `recover`, on every Path
- [EitherPath](path_either.md): the Path this method returns, in full
- [Coming from try/catch, Optional and CompletableFuture](migration_cookbook.md): the same code you write today, translated
- [Effect API Tutorial](../tutorials/effect/effect_journey.md): exercises with worked solutions
~~~

---

**Previous:** [Effect Path API](ch_intro.md)
**Next:** [The Railway](effect_path_overview.md)
