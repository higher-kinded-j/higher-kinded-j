<!-- description: Read a request's trace id in Java with Context and ScopedValue: bind it around the run, register a key so forked tasks see it, and default an unbound key. -->

# Context: Reading Scoped Values

_Read what the request bound, such as its trace id, without passing it through every call._

<!-- source: Matt Hooper (Richard Dreyfuss), Jaws (Universal Pictures, 1975), directed by Steven Spielberg, screenplay by Peter Benchley and Carl Gottlieb; the morgue scene, where Hooper rejects the ruling that Chrissie Watkins died in a boating accident; wording checked against the IMDb quotes page and the clip.cafe transcript of the scene -->
> _"This was no boat accident."_
>
> — Hooper, *Jaws*

Hooper will not accept the coroner's ruling: something did this, and he means to name it. A value read from a `ThreadLocal` was put there by something too, but the method's signature never says what. A method that returns a `Context<String, A>` says in its type that it reads a `String` the caller bound.

~~~admonish abstract title="Context at a glance"
| | |
|---|---|
| **Models** | A computation that reads a value bound to a `ScopedValue` when it runs |
| **Replaces** | A `ThreadLocal`, set at the start of a request and cleared at the end |
| **Effect Path** | None: `toVTask()` gives a [VTask](vtask_monad.md), and `Path.vtaskPath(task)` a [`VTaskPath`](../effect/path_vtask.md) |
{{#include ../../../hkj-examples/src/test/resources/golden/foundations-capabilities.md.golden:context_scoped}}
| **Choose it when** | The value belongs to the request, and the threads forked for it should see it; otherwise [Reader](reader_monad.md), which is given its environment when it runs, or compare every type in [Choosing a Type](supported-types.md#choosing-a-type) |
~~~

~~~admonish info title="What You'll Learn"
- Say what a `ScopedValue` changes about request context kept in a `ThreadLocal`
- Read a trace id with `Context.asks`, and bind it with `ScopedValue.where` around running the task, not building it
- Say which tasks see a binding: a timeout's task sees them all, and the forks of `Par` and `Scope` see those of registered keys
- Register a key of your own, or a `ThreadLocal` such as the logging MDC, so the tasks you fork see it
- Read keys of different types together, and give a default for a key nobody bound
- Use `Context` in generic code through its `Monad` instance
~~~

~~~admonish example title="See Example Code"
**The code on this page is [ContextBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/context/ContextBook.java)**: the page includes it, so the build compiles and runs it. [ContextBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/foundations/context/ContextBookTest.java) holds what the page says each method does, and the page's MDC example.
~~~

---

## From `ThreadLocal` to `ScopedValue` {#from-threadlocal-to-scopedvalue}

A request handler that keeps its trace id in a `ThreadLocal` must set it at the start and remember to clear it at the end. In between, any code it calls can set it to something else. [JEP 506](https://openjdk.org/jeps/506), which made `ScopedValue` final in Java 25, names three flaws of a `ThreadLocal`. The table sets each beside what a `ScopedValue`, bound for the length of one call, does instead:

| | `ThreadLocal` | `ScopedValue` |
|---|---|---|
| Changing the value | Any code that can reach it can `set` it, at any time | A nested call can bind a new value, and the outer value is back once that call returns |
| How long it lasts | Until something calls `remove`, or the thread ends | Until the call that bound it returns |
| Child threads | `InheritableThreadLocal` gives each new thread the values, which costs every one storage of its own | A task forked for the request sees the bindings a library carries to it: [`Par` and `Scope` carry the bindings of registered keys](#which-threads-see-a-binding) |

`Context<R, A>` reads a `ScopedValue<R>` and gives an `A`. Like [Reader](reader_monad.md), it needs a value that no method passes it. Unlike `Reader`, it finds that value in the bindings of the thread that runs it. Calling `get()` on the `ScopedValue` reads the value too. What a `Context` adds is that the read shows in its type, waits until the context runs, and composes with `map`, `flatMap` and `recover`.

## Reading a trace id {#reading-a-trace-id}

The code on this page uses these imports, with `Order` from the order records the [Optics](../optics/ch_intro.md) chapter introduces:

<!-- verify -->
```java
import java.time.Duration;
import java.util.Locale;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.hkt.context.Context;
import org.higherkindedj.hkt.context.RequestContext;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vtask.Par;
import org.higherkindedj.hkt.vtask.VTask;
```

`RequestContext.TRACE_ID` is one of the keys the library defines, listed under [Pre-built keys](#pre-built-keys). It is a `public static final ScopedValue<String>`, made with `ScopedValue.newInstance()`, and you declare a key of your own the same way. `ScopedValue` is in `java.lang`, so it needs no import. `ORDER` is an order Ada has paid for, and an audit line about it reads the trace id:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/context/ContextBook.java:audit}}
```

`ScopedValue.where` binds a value, and the context runs inside the call that follows:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/context/ContextBook.java:bound}}
```

`line` is `"[req-7] payment taken for Ada"`. Building `paid` reads nothing, and the binding lasts only while `call` runs. Inside a nested `where`, the inner value hides the outer one until that call returns. A test binds whatever trace id it needs in the same way, with nothing to mock.

## Bind around the run {#bind-around-the-run}

`toVTask()` turns a context into a [VTask](vtask_monad.md): a task that runs only when something runs it, and that `Par` can fork. `runSafe()` runs a task and holds its outcome in a [Try](try_monad.md), a `Success` with the value or a `Failure` with the exception. A binding made while a task is built has ended before the task reads it:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/context/ContextBook.java:handlers}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/context/ContextBook.java:handlers_outcome}}
```

`boundWhileBuilding` returns a task built inside a binding that has since ended. Running it fails with `NoSuchElementException`, which `ScopedValue.get` throws for a key that is not bound. Inside another binding of `TRACE_ID`, it would read that one instead, and nothing would warn you. Put the `where` at the edge of the application, around the call that runs the task, as `boundWhileRunning` does.

## Which threads see a binding {#which-threads-see-a-binding}

A binding belongs to the thread that runs the task. Whether another thread sees it depends on how that thread was started:

- **A forked task sees each registered key.** [`Par`](vtask_monad.md#parallel-composition-with-par) and [`Scope`](vtask_scope.md) fork their tasks from the running thread, and carry to each fork its binding of every [registered key](#a-key-of-your-own). The library registers its own, such as `TRACE_ID`.
- **A forked task holds each registered thread-local too.** `Par` and `Scope` set its value on the fork's thread, and put back what that thread held afterwards. [A thread-local of your own](#a-thread-local-of-your-own) shows how to register one.
- **A timeout's task sees every binding.** `VTask.timeout` runs its task on the thread that runs the timeout, so a timeout or a circuit breaker keeps a request's context, and the caller's `ThreadLocal`s too.
- **A detached task sees none.** `detachOnCancel` runs its task on a new virtual thread that nothing carries the bindings to, nor the registered thread-locals.

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/context/ContextBook.java:forks}}
```

```mermaid
flowchart TB
    accTitle: Which threads see a ScopedValue binding
    accDescr: A call binds TRACE_ID to req-7 and runs a task. The thread running the task sees req-7, and so does a task VTask.timeout runs, since it runs on that thread. Par, Scope and parEvalMap fork their tasks from that thread and carry the registered key to each, so each fork sees req-7 too. detachOnCancel starts a virtual thread of its own, where TRACE_ID is not bound.
    bind["ScopedValue.where(TRACE_ID, req-7)<br/>.call(task::runSafe)"]
    running["the thread running the task<br/>sees req-7"]
    forking["Par, Scope, parEvalMap<br/>fork and carry registered keys"]
    fork1["fork: sees req-7"]
    fork2["fork: sees req-7"]
    timed["VTask.timeout<br/>runs its task on that thread: sees req-7"]
    own["detachOnCancel<br/>starts a thread of its own"]
    unbound["that thread: TRACE_ID not bound"]
    bind --> running
    running --> forking
    forking --> fork1
    forking --> fork2
    running --> timed
    running --> own
    own --> unbound
    classDef domain fill:#a6d189,stroke:#40a02b,color:#232634
    classDef step fill:#8caaee,stroke:#1e66f5,color:#232634
    classDef error fill:#e78284,stroke:#d20f39,color:#232634
    class bind,forking,own step
    class running,fork1,fork2,timed domain
    class unbound error
```

The diagram shows the binding of a registered key, `TRACE_ID`, reaching every task forked from the running thread. It stops at a thread an operator starts by itself, even one that forks tasks of its own there. [`VStreamPar`](vstream_parallel.md) runs a stream's tasks at the same time, and its operators fall on both sides:

| Operator | Its tasks see the caller's bindings |
|---|---|
| `Par`: `map2`, `map3`, `map4`, `zip`, `zip3`, `all`, `traverse`, `race` | Those of registered keys |
| `Scope`: `allSucceed`, `anySucceed`, `firstComplete`, `accumulating`, then `join`, with or without the scope's own `timeout` | Those of registered keys |
| `VStreamPar.parEvalMap` | Those of registered keys |
| `VTaskPath.zipWith`, `zipWith3`, `parZipWith` and `race`; `IOPath.parZipWith` and `race`; and `ForPath.par` over `VTaskPath`s or `VResultPath`s, wherever it comes in the comprehension | Those of registered keys: each runs through `Par` or `Scope` |
| A `VTaskPath` or `VStreamPath` a Spring controller returns | Those of registered keys: the [Spring Boot starter](../spring/spring_boot_integration.md#the-requests-context) carries them onto the thread it runs the path on |
| A `TraversalPath`'s `traverseWith`; `PathOps.sequenceVTaskPar`, `traverseVTaskPar`, `raceVTask`, `parSequenceIO`, `parZip3`, `parZip4` and `raceIO`; `VResultPath.firstSuccess`, `allSucceed` and `allSucceedAccumulating` | Those of registered keys: each runs through `Par` or `Scope` |
| A `FocusPath`'s or `AffinePath`'s `traverseWith` | Yes: it forks nothing, so the returned task runs on the thread that runs it |
| `VTask.timeout` | Yes: it runs its task on the thread that runs the timeout |
| `VTaskPath.timeout` and `withTimeout`, and `Resilience.builder(task).withTimeout(duration)` | Yes: they run the task through `VTask.timeout` |
| `CircuitBreaker.protect`, and `VTaskPath.withCircuitBreaker` | Yes: each call runs under the breaker's `callTimeout`, through `VTask.timeout` |
| `detachOnCancel` and `runAsync` | No: each runs its task on a thread of its own, which may outlive the caller |
| `VStreamPar.parEvalMapUnordered` | No: it runs its tasks, and reads the source, on threads of its own |
| `VStreamPar.merge` of two or more streams | No: it reads each stream on a thread of its own |
| `CompletableFuturePath.supplyAsync` without an executor | No: it runs on the JVM's common pool. [RequestContext Patterns](../effect/context_request.md#integration-with-vtask-and-scope) lists it with the other Path operators |

A row that carries registered keys carries [registered thread-locals](#a-thread-local-of-your-own) too, and a row marked No carries neither.

### A key of your own {#a-key-of-your-own}

The request and security contexts register their [pre-built keys](#pre-built-keys). Register a key of your own once, in the static initialiser of the class that declares it, so no binding of it can exist before it is registered. `ContextPropagation` is in `org.higherkindedj.hkt.propagation`:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/context/ContextBook.java:own_key}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/context/ContextBook.java:own_key_outcome}}
```

A fork finds an unregistered key unbound, whatever the forking thread has bound. `get()` then throws, as `unregistered` shows, and `orElse` and `isBound()` take the unbound branch with no failure to warn you. So register every key a forked task reads.

Some keys are not yours to register, such as a private one in another library. On JDK 25 the opt-in [`hkj-structured-jdk25` module](../tooling/preview_engine.md) forks through the JDK's own scope, where a fork sees every binding of the thread that forks it. In a path that a Spring controller returns, that thread has the registered keys alone.

### A thread-local of your own {#a-thread-local-of-your-own}

Some context is not in a `ScopedValue` at all. Code written before scoped values keeps it in a `ThreadLocal`, often behind methods of its own, as the logging MDC does. A forked task starts on a new thread, where such a value is empty. Register it with `ContextPropagation.registerThreadLocal`. `Par` and `Scope` then set the forking thread's value on each fork's thread, and put back what that thread held when the task ends:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/context/ContextBook.java:own_thread_local}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/context/ContextBook.java:own_thread_local_outcome}}
```

For a value behind a library's own methods, give the three that read, write and clear it. Register the logging MDC this way when the application starts, and a fork's log lines keep the request's trace id:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/foundations/context/ContextBookTest.java:mdc_in_forks}}
```

The Spring Boot starter registers the MDC for you, as [The Request's Context](../spring/spring_boot_integration.md#the-requests-context) says. In a Spring application without the starter, register it in a bean, so it closes with the application context. Each call registers anew, so register a value once.

- **A value that reads as null is not carried.** The fork's thread keeps whatever it held.
- **Each fork holds the very object `read` gives.** For a `ThreadLocal` given on its own to `registerThreadLocal`, `read` is its `get`, so the forks and the forking thread share one object. Register a value that is immutable, or give a `read` that copies it, as `MDC::getCopyOfContextMap` does.
- **A `read` must not make a value.** The `get` of a `ThreadLocal.withInitial` makes one, so that value is carried every time, and every fork shares the forking thread's object. Register such a thread-local with three functions, whose `read` gives null while the thread holds the initial value, such as an empty map.
- **A function that throws fails the fork.** A `read` or `write` that throws on the fork's thread fails it before the task runs. A value that cannot be put back fails a task that succeeded, or is suppressed in the failure of one that failed. Keep `write` and `clear` from throwing.
- **A registration lasts until it is closed.** One nobody closes lasts as long as the JVM, as a key does, so `AUDIT_USER` needs no closing. A fork already made keeps the value it took.
- **The opt-in engine carries them too.** The [`hkj-structured-jdk25` module](../tooling/preview_engine.md) passes on every binding, and it sets the registered thread-locals as the default engine does.

### Onto a thread that sees none {#onto-a-thread-that-sees-none}

To carry a value onto a thread that does not see it, read it on the thread that runs the task, then bind or set it again inside the task that `detachOnCancel` runs:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/context/ContextBook.java:carry}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/context/ContextBook.java:carry_outcome}}
```

`detachedWithTrace` carries `TRACE_ID` alone. A step that reads another key needs that key read and bound again in the same way. A thread-local such as the MDC is carried like a key. On the thread that runs the task, read `MDC.getCopyOfContextMap()`, which can give null when the MDC is empty, so take `Map.of()` in its place. Inside the detached work, call `MDC.setContextMap` first, and `MDC.clear()` in a `finally`.

## Several keys {#several-keys}

`R` in `Context<R, A>` is the type of the value a chain reads, and every step of a chain reads the same type. `TRACE_ID` and `CORRELATION_ID` are both `String` keys, so they share a chain. A step that reads `LOCALE`, a `Locale` key, does not join a chain that reads `String`, and javac reports that the type variable "has incompatible equality constraints String,Locale":

<!-- verify:rejects "has incompatible equality constraints" -->
```java
import java.util.Locale;
import org.higherkindedj.hkt.context.Context;
import org.higherkindedj.hkt.context.RequestContext;

Context<String, String> both =
    Context.ask(RequestContext.TRACE_ID)
        .flatMap(traceId -> Context.asks(RequestContext.LOCALE, Locale::toLanguageTag));
```

Turn each read into a `VTask` with `toVTask()`, and chain those:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/context/ContextBook.java:two_keys}}
```

`where` calls chain, binding several keys for one call:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/context/ContextBook.java:two_keys_outcome}}
```

## A key nobody bound {#a-key-nobody-bound}

Reading a key that is not bound fails. `run` throws the `NoSuchElementException`, and `runSafe()` on the task from `toVTask()` holds it as a `Failure`. `recover` gives a default in its place:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/context/ContextBook.java:unbound}}
```

`withDefault` is `"no trace"`. `toMaybe()` runs the context at once and gives `Nothing` for any failure but an [interrupt](vtask_monad.md#an-interrupt-is-a-stop), which it throws. A key bound to `null` fails too: `ask` fails with a `NullPointerException` when it runs. Read a key that may hold `null` with `asks(key, Maybe::fromNullable)`, which gives [`Maybe`](maybe_monad.md)'s `Nothing` for it. `RequestContext.getTraceIdOrDefault(fallback)` reads the trace id directly, with a fallback.

## Pre-built keys {#pre-built-keys}

The library defines the keys a request usually carries, in two classes:

| Class | Keys | Helpers |
|---|---|---|
| `RequestContext` | `TRACE_ID`, `CORRELATION_ID`, `LOCALE`, `TENANT_ID`, `REQUEST_TIME`, `DEADLINE` | `generateTraceId()`, `getTraceIdOrDefault(fallback)` and the other defaults, `isDeadlineExceeded()` |
| `SecurityContext` | `PRINCIPAL`, `ROLES`, `PERMISSIONS`, `AUTH_TOKEN`, `SESSION_ID` | `Context` values such as `requireAuthenticated()`, `principalIfPresent()`, `hasRole(role)` and `requireRole(role)` |

[RequestContext Patterns](../effect/context_request.md) shows each request key in use, including [structured logging](../effect/context_request.md#mdc-integration-for-structured-logging) from scoped values. [SecurityContext Patterns](../effect/context_security.md) shows the security checks.

## Creating instances {#creating-instances}

`Context.ask(key)` reads a key, and `Context.asks(key, f)` reads it and applies `f`. `Context.succeed(value)` gives a value without reading anything. `Context.fail(error)` fails when it runs, though an `Error` is thrown at the call. It wraps a checked exception in a `ContextException`, so `run` declares none. `recover` and `recoverWith` are handed the original exception, while `runSafe()` on the task from `toVTask()` holds the `ContextException`. `Context.map2` and `map3` combine two or three contexts over one key type. A `Context` always gives a value, as [Values, never null](../hkts/core-concepts.md#values-never-null) sets out. `succeed(null)` throws at the call, and a step that returns `null` fails the run, with a message naming the function, such as `f must not return null`.

## Methods {#methods}

| Method | What it does |
|---|---|
| `Context.ask(key)`, `asks(key, f)` | Read the value bound to `key`, as it is or through `f` |
| `Context.succeed(value)`, `fail(error)` | Give `value`, or fail with `error`, reading nothing |
| `Context.map2(a, b, f)`, `map3(a, b, c, f)` | Combine contexts over one key type |
| `map(f)`, `flatMap(f)` | Change the result, or run a next step that reads the same key type |
| `recover(f)`, `recoverWith(f)`, `mapError(f)` | Replace a failure with a value or another context, or change the failure; an interrupt passes through |
| `run()` | Reads the bindings of the current thread and gives the result, or throws |
| `toVTask()` | Gives a `VTask` that runs the context on the thread that runs it |
| `toMaybe()` | Runs the context at once, and gives `Nothing` for any failure but an interrupt, which it throws |
| `asUnit()` | Keeps the computation and replaces the result with `Unit` |

## Working with Kind {#working-with-kind}

Generic code, written once for any container, takes `Context` through its `Monad` instance, from `Instances.monad(context())`. The key type is part of the witness, `ContextKind.Witness<R>`, so one instance serves contexts that read one key type. You widen a `Context` to pass it in, run the result with `CONTEXT.runContext` inside the binding, and `CONTEXT.narrow(kind)` gives the `Context` back. These are the extra imports:

<!-- verify -->
```java
import static org.higherkindedj.hkt.context.ContextKindHelper.CONTEXT;
import static org.higherkindedj.hkt.instances.Witnesses.context;

import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.context.ContextKind;
import org.higherkindedj.hkt.instances.Instances;
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/context/ContextBook.java:kind}}
```

`ran` is `"[req-7] payment taken for Ada; [req-7] receipt sent for Ada"`. The instance's `map2` joins the two reads, and nothing reads the trace id until `runContext` runs them. The `Monad` helpers, such as `peek` and `flatMapIfOrElse`, work on it too, as [Helpers built on `flatMap` and `map`](../functional/monad.md#helpers) shows. Widening allocates nothing: `Context` implements `ContextKind` itself, so `widen` checks for `null` and returns the same object.

## When to use `Context` {#when-to-use-context}

| You need | Use |
|---|---|
| A value the request binds, read deep in the call stack and by the threads forked for it | `Context` |
| One read, in code that already runs inside the binding | `RequestContext.TRACE_ID.get()`, or your own key's `get()` |
| One environment, given to the program when it runs | [Reader](reader_monad.md) |
| To choose between `Context` and `ConfigContext`, the Effect chapter's form of `Reader` | [Context vs ConfigContext](../effect/context_vs_config.md) |
| The trace id in a library that reads a `ThreadLocal`, such as a logging MDC | Copy the scoped values into it at the edge, as [Bridging to SLF4J MDC](../effect/context_request.md#bridging-to-slf4j-mdc) shows |
| A library's `ThreadLocal`, such as the logging MDC, in each task `Par` or `Scope` forks | Register it, as [A thread-local of your own](#a-thread-local-of-your-own) shows |

~~~admonish info title="Hands-On Learning"
Practise reading and binding scoped values in [Tutorial 01: Context Basics](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/context/Tutorial01_ContextBasics.java) (11 exercises).
~~~

---

**Previous:** [Reader](reader_monad.md)
**Next:** [State](state_monad.md)
