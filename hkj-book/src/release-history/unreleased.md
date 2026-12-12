# Unreleased: 0.7.0

_Not released yet: these changes are on `main`, and the `latest` book describes them._

To try them, depend on `0.7.0-SNAPSHOT` from the snapshots repository, as [Gradle SNAPSHOT Configuration](../tooling/manual_setup.md#gradle-snapshot-configuration) shows.

<section class="hkj-spotlight hkj-spotlight-snapshot" aria-labelledby="hkj-spotlight-title">
<div class="hkj-spotlight-head">
<p class="hkj-spotlight-eyebrow" id="hkj-spotlight-title">Coming in 0.7.0</p>
</div>
<div class="hkj-spotlight-card hkj-spotlight-lead">
<span class="hkj-spotlight-chip">OpenAPI</span>

**[The OpenAPI document shows what each controller really sends](../spring/openapi.md)**

<!-- verify -->
```java
public Either<DomainError, User> signup(@Valid @RequestBody SignupRequest request);
```

With `hkj-spring-boot-openapi` beside springdoc, this method is documented as a `User` at 200, its errors at 400 and 404, and the 422 a failed `@Valid` body gets, not as an `Either` no client receives.

</div>
<div class="hkj-spotlight-card">
<span class="hkj-spotlight-chip">Thymeleaf</span>

**[A Thymeleaf template reads a `Maybe` with `#maybe`](../spring/thymeleaf_and_htmx.md)**

`#maybe.orNull(page.previous)?.title` reads a value that may not be there, with no controller unwrapping it to `null`. The `hkj-spring/thymeleaf-example` tour shows it in a browser, with htmx.

</div>
<div class="hkj-spotlight-card">
<span class="hkj-spotlight-chip">Optics</span>

**[`Edits.diff` turns two full values into edits that say what changed](../optics/multi_edit.md#from-two-full-values-editsdiff)**

`Edits.diff(stored, submitted, SKU, QUANTITY, PRICE)` gives one `Change` per field that differs. The list is the write-back for a merge after a re-read, and each change's path and two values are its audit row.

</div>
</section>

~~~admonish info title="At a glance"
- **A retry can wait as long as the failure asks**, such as a server's `Retry-After` or an open circuit's time left, where it used to follow its backoff schedule.
- **A generated HTTP client can retry only the calls that are safe to repeat**, so one client repeats its GETs and sends its POSTs once.
- **A list or set that `Monoids` and `Semigroups` combine cannot be changed**, so a change to one no longer shows in every value that shares it.
- **A configured HTTP status outside 100 to 999 stops the application at startup**, where it used to wait for the first response that needed it.
- **The checker's `path-type-mismatch` note no longer suggests a call that does not compile**, where it used to write `()` after a conversion that needs an argument.
- **A failed `@Valid` request gets the located 422 a `Validated` gets**, and a page controller returns its `Either`.
- **The OpenAPI document shows what each controller really sends**, error statuses included, from one module beside springdoc.
- **A Thymeleaf template reads a `Maybe` with `#maybe`**, from one module beside Spring Boot's Thymeleaf starter.
- **`TreeTraversals` reaches every node of a tree**, whether it is nested in a record, flat in a table's rows or behind a lookup.
~~~

---

## Mapping {#mapping}

- **`StandardCodecs.bigDecimal()` refuses a source longer than 1,000 characters** ([#1731](https://github.com/higher-kinded-j/higher-kinded-j/issues/1731)). Parsing a long number and rendering it back cost time that grows faster than its length, so a megabyte of digits kept a thread busy for seconds. A longer source is now a rejection, before it is parsed.
- **A getter-only `List` refusal offers the fix its domain component can take** ([#1319](https://github.com/higher-kinded-j/higher-kinded-j/issues/1319)). For a raw or wildcard getter, one of its two fixes failed once followed. It now names the component's type for the getter to return, such as `List<String>`, or offers a setter where the component has the same raw or wildcard type.
- **A spec naming another spec's `Impl` waits until that `Impl` is written** ([#1775](https://github.com/higher-kinded-j/higher-kinded-j/issues/1775)). A component or leaf of that type then maps as it would with the `Impl` on the classpath, or gets the processor's own message, rather than failing in generated code. Specs naming each other's `Impl` this way [stop the build](#build-changes). See [Mapping over types other processors generate](../tooling/manual_setup.md#mapping-over-types-other-processors-generate).
- **A spec over a type another processor writes says why Gradle's incremental build cannot generate it** ([#1793](https://github.com/higher-kinded-j/higher-kinded-j/issues/1793)). Once an unchanged class file names such a type, javac hides it from every processor, and the `Impl` went missing unreported. The spec is now refused with cause and remedy, which [stops the build](#build-changes). See [Mapping over types other processors generate](../tooling/manual_setup.md#mapping-over-types-other-processors-generate).
- **A spec whose `static` or `private` method names a type another processor writes is generated in Gradle's incremental build** ([#1775](https://github.com/higher-kinded-j/higher-kinded-j/issues/1775)). The generated `Impl` does not inherit such a method, so the spec no longer waits for that type, which an incremental build never supplies to a spec it did not recompile. See [Mapping over types other processors generate](../tooling/manual_setup.md#mapping-over-types-other-processors-generate).
- **A spec another processor writes says why Gradle's incremental build cannot generate it** ([#1823](https://github.com/higher-kinded-j/higher-kinded-j/issues/1823)). Where an unchanged class file named such a spec, javac stopped with an exception. The spec is now refused with cause and remedy. See [Mapping over types other processors generate](../tooling/manual_setup.md#mapping-over-types-other-processors-generate).
- **A spec waits for a type its mix-in is bound to behind a jar's interface** ([#1790](https://github.com/higher-kinded-j/higher-kinded-j/issues/1790)). Where an interface of yours that a jar's interface extends binds a mix-in's type parameter to a type another processor writes, a leaf over that type no longer fails the generated `Impl`. See [Mapping over types other processors generate](../tooling/manual_setup.md#mapping-over-types-other-processors-generate).

---

## Optics {#optics}

- **`Edits.diff` compares two full values into edits that say what changed** ([#815](https://github.com/higher-kinded-j/higher-kinded-j/issues/815)). Each field that differs becomes a `Change`: a pure `Edit` that also records its path and both values. A merge after a re-read can then share a sparse PATCH's write-back, and the changes are the audit history. See [From two full values](../optics/multi_edit.md#from-two-full-values-editsdiff).
- **`TreeTraversals` reaches every node of a tree** ([#811](https://github.com/higher-kinded-j/higher-kinded-j/issues/811), [#1849](https://github.com/higher-kinded-j/higher-kinded-j/issues/1849)). `nested` traverses a record that holds a list of its own type, `rows` a flat list of rows that name their parent, and `reachable` folds over the nodes a lookup reaches. None overflows the stack on a deep tree, and no cycle makes `rows` or `reachable` loop. See [Tree Traversals](../optics/tree_traversals.md).
- **Generated optics leave off type-use annotations the classpath's version cannot take** ([#1749](https://github.com/higher-kinded-j/higher-kinded-j/issues/1749)). One leaving a member of a missing type to its default used to fail the generated file, as did one whose `@Target` leaves out `TYPE_USE` or names an `ElementType` constant this JDK lacks. Each is now left off. See [Production Readiness](../optics/production_readiness.md#build-time-impact).
- **Generated optics leave off a type-use annotation whose class value its member no longer takes** ([#1585](https://github.com/higher-kinded-j/higher-kinded-j/issues/1585)). A record compiled against another version of the annotation, whose `Class` member now has a narrower bound, gave optics that did not compile. The annotation is now left off. A generator plugin gets the same through `GenerationContext`. See [Build-time impact](../optics/production_readiness.md#build-time-impact).
- **`@GeneratePrisms` covers an enum whose constants have bodies** ([#1711](https://github.com/higher-kinded-j/higher-kinded-j/issues/1711)). A constant with a body makes its enum implicitly sealed, so the generated `XPrisms` class had no prisms at all. It now has one for each constant, as `@ImportOptics` already gave. `@GenerateErrorEnvelope` now refuses such an enum variant as an enum, rather than as a sub-hierarchy to flatten.
- **Gradle's incremental build no longer stops on optics for a type another processor writes** ([#1823](https://github.com/higher-kinded-j/higher-kinded-j/issues/1823)). Where an unchanged class file named one, javac stopped. A record's lenses, Focus and other record optics are now generated as in a clean build. A prism, or a record whose type parameters javac hides, is refused with cause and remedy. See [Incremental compilation](../tooling/manual_setup.md#incremental-compilation).
- **An `@ImportOptics` spec finds a getter spelt `geteMail()`** ([#1291](https://github.com/higher-kinded-j/higher-kinded-j/issues/1291)). Lombok writes this JavaBeans spelling under `beanspec`, and it now comes after every spelling found before. `@ViaConstructor` matches a parameter `eMail` to it, and a refusal offers it. A written `parameterOrder` is held to that parameter too: leaving it out warns, and passing it another value is refused.

---

## Effect Paths {#effect-paths}

- **`fromPublisher` keeps its end signal when the queue is full** ([#1574](https://github.com/higher-kinded-j/higher-kinded-j/issues/1574)). A publisher sending more than requested could lose a completion or failure, leaving the stream waiting forever. The stream now drains the buffered elements and delivers the first end. Completion on the reading thread no longer waits for queue space.
- **A retry can wait as long as the failure asks** ([#800](https://github.com/higher-kinded-j/higher-kinded-j/issues/800)). `RetryPolicy.delayFrom(RetryAfterHint::read)` waits for a server's `Retry-After` or an open circuit's time left instead of the backoff, capped at `maxDelay`. A typed `withRetry` reads a wait from a `Left`, and `RetryEvent.delaySource()` tells a listener which set the wait. See [Letting the Failure Choose the Delay](../resilience/retry.md#letting-the-failure-choose-the-delay).
- **A retry stops at an open circuit.** Every retry, a Path's `withRetry`, `ResilienceBuilder`'s or one built with `Retry`, rethrows the first `CircuitOpenException` a breaker inside it throws, rather than asking the open circuit again. A policy that retries the rejection and reads its wait with `delayFrom(RetryAfterHint::read)` waits it out instead. See [Combining with Retry](../resilience/circuit_breaker.md#combining-with-retry).
- **A timeout and a breaker keep the caller's context, and a call that ends in time starts no thread** ([#1862](https://github.com/higher-kinded-j/higher-kinded-j/pull/1862)). A timed task runs on the caller's thread, so it sees the caller's `ScopedValue`s and `ThreadLocal`s, such as a trace id, the logging MDC or Spring Security's `SecurityContextHolder`. See [Which Threads See a Binding](../monads/context_scoped.md#which-threads-see-a-binding).
- **A retry stops when an attempt wrapped an interrupt and cleared it** ([#1776](https://github.com/higher-kinded-j/higher-kinded-j/issues/1776)). An attempt that caught an `InterruptedException`, threw it inside another exception and left the interrupt status cleared used to run again. The retry now finds the `InterruptedException` among the causes, sets the status again and stops, as it does for a thread left interrupted.
- **A timeout keeps the last attempt's failure from a stopped retry** ([#1413](https://github.com/higher-kinded-j/higher-kinded-j/issues/1413)). A permit wait the timeout interrupts counts as part of the cancellation. Real failures from cleanup, such as a failed rollback, are kept. See [When a timeout stops a retry](../resilience/retry.md#timeout-during-back-off).
- **`Par.traverse` no longer calls `toString()` on each item** ([#1729](https://github.com/higher-kinded-j/higher-kinded-j/issues/1729)). It built the message for a null task on every item, even when no task was null. An item whose `toString()` is costly or throws no longer slows or fails a traverse.
- **A `Lazy` keeps no failure of a cancelled run** ([#1677](https://github.com/higher-kinded-j/higher-kinded-j/issues/1677)). If a timeout or a shutdown interrupted the thread working a `Lazy` out, the `Lazy` kept the `InterruptedException`, and gave it to every thread that forced it. Now a waiting thread does the work itself, and the next `force()` runs it again, as `VTask.memoize` does. See [When the work fails](../monads/lazy_monad.md#when-the-work-fails).
- **A long chain of `IO.map`, or of `IOPath`'s `map`, `via` or `then`, runs without overflowing the stack** ([#1737](https://github.com/higher-kinded-j/higher-kinded-j/issues/1737)). Each step nested a call inside the one before, so a chain built in a loop overflowed at about 10,000 steps. A traverse over a long list into `IO` runs too.
- **A long `Reader` or `ReaderPath` chain no longer overflows the stack** ([#1811](https://github.com/higher-kinded-j/higher-kinded-j/issues/1811), [#1834](https://github.com/higher-kinded-j/higher-kinded-j/issues/1834)). `Reader.map`, `flatMap` and `asUnit`, `ReaderApplicative.ap`, and `ReaderPath`'s `map`, `via`, `then`, `peek`, `zipWith` and `zipWith3` run a chain of any length in one loop, as `State` does.
- **Gradle's incremental build handles an effect type another processor writes** ([#1823](https://github.com/higher-kinded-j/higher-kinded-j/issues/1823)). Where an unchanged class file named one, javac stopped, or `@Handles` reported every handler missing. `@ComposeEffects` and `@PathSource` on it now generate as in a clean build, and a `@Handles` interpreter or `@GeneratePathBridge` interface that is one is refused with cause and remedy. See [Incremental compilation](../tooling/manual_setup.md#incremental-compilation).
- **A long `Lazy.map` chain no longer overflows the stack** ([#1813](https://github.com/higher-kinded-j/higher-kinded-j/issues/1813)). `Lazy.map` runs in the same loop as `flatMap`, so `LazyPath`'s `map`, `peek`, `zipWith`, `zipWith3` and `then`, and `EitherT` over `Lazy`, run a chain of any length.
- **Analysing or translating a deep `Free` program no longer overflows the stack** ([#1814](https://github.com/higher-kinded-j/higher-kinded-j/issues/1814)). `ProgramAnalyser.analyse`, `TestBoundary.analyse` and `Free.translate` walk a program of any depth in a loop, as `foldMap` runs it.
- **A long `VTask` chain runs in one loop.** ([#1736](https://github.com/higher-kinded-j/higher-kinded-j/issues/1736)) This covers a long list traversal or a `Free` program interpreted into `VTask`. A successful chain with `recover` keeps its value at any depth.
- **A `ForState` step can change the state's type** ([#1863](https://github.com/higher-kinded-j/higher-kinded-j/issues/1863)). `fromInto(step, next)` builds the next state from the current one and the step's result. A state can then be a record per stage, so a step that reads a value no earlier step produced does not compile. See [ForState](../functional/forstate_comprehension.md).

---

## Spring {#spring}

- **`Either`, `Validated`, `EitherOrBoth` and `NonEmptyList` can be written with a type id** ([#1537](https://github.com/higher-kinded-j/higher-kinded-j/issues/1537)). Under `activateDefaultTyping`, or a `@JsonTypeInfo` field, Jackson threw `InvalidDefinitionException` because the `HkjJacksonModule` serialisers did not implement `serializeWithType`. Each now writes a type id that names its interface, around the fields it already wrote.
- **A base's annotation from another version of a jar is refused or left off, where it failed inside generated code** ([#1585](https://github.com/higher-kinded-j/higher-kinded-j/issues/1585)). This covers a class value its bound refuses and a `@Target` no longer admitting the copy or naming a constant this JDK lacks. So does a default of a missing type, unless it names enum constants. See [Generic Clients](../spring/declarative_http_clients.md#generic-clients).
- **A dependency a jar's base needs is named on the client, not inside generated code** ([#1777](https://github.com/higher-kinded-j/higher-kinded-j/issues/1777)). A base method whose success type, parameter type or bound names a type the classpath lacks now gets one error naming the method and the place. A type another processor writes is waited for behind a jar's interface too ([#1790](https://github.com/higher-kinded-j/higher-kinded-j/issues/1790)). See [Generic Clients](../spring/declarative_http_clients.md#generic-clients).
- **A client that names its own generated class is told why it is never generated** ([#1582](https://github.com/higher-kinded-j/higher-kinded-j/issues/1582)). Naming the client's own `…Client`, `…HttpExchange` or `…ClientConfiguration`, or two clients naming each other's, reported only that no round resolved the name. The report now says which client such a class comes from, and asks for another type in its place.
- **A list or a map held by an `Either`, `Validated`, `EitherOrBoth` or `NonEmptyList` reads back under default typing** ([#1548](https://github.com/higher-kinded-j/higher-kinded-j/issues/1548)). Read raw, or under `NON_FINAL`, it threw `InvalidTypeIdException` or `MismatchedInputException`. Each content value now carries the type id its declared type expects. Under `JAVA_LANG_OBJECT`, a value written raw and read with a generic type now needs `writerFor` with that type.
- **A `ResponseErrorDecodeException` keeps its status through serialisation** ([#1725](https://github.com/higher-kinded-j/higher-kinded-j/issues/1725)). Its `status()` came back null from a serialised copy. It now retains its original value.
- **A generated HTTP client can retry only the calls that are safe to repeat** ([#1720](https://github.com/higher-kinded-j/higher-kinded-j/issues/1720)). `HkjHttpClients.withRetry(client, retryOn, policy)` gives a copy that repeats a GET, PUT or DELETE after a transport failure or a 503, say, and sends a POST once. `@Idempotent` corrects a method whose HTTP method misleads. See [Retrying What Is Safe to Repeat](../spring/declarative_http_clients.md#retrying-what-is-safe-to-repeat).
- **The HTTP client keeps the `Retry-After` of an error body it cannot decode** ([#800](https://github.com/higher-kinded-j/higher-kinded-j/issues/800)). `ResponseErrorDecodeException` carries the header, so `RetryPolicy.delayFrom(RetryAfterHint::read)` waits as long as the server asks, up to the policy's `maxDelay`. A custom decoder keeps it by building the exception with `new ResponseErrorDecodeException(response, cause)`. See [Decoding Errors](../spring/declarative_http_clients.md#decoding-errors).
- **A failed `@Valid` request gets the located 422** ([#801](https://github.com/higher-kinded-j/higher-kinded-j/issues/801)). A failed body, request value or `@Validated` parameter is written as the body and status a returned `Invalid` of `FieldError`s gets, not Spring's 400. `BindingResults.toValidated` keeps the failures as a `Validated` instead. See [Bean Validation and Views](../spring/bean_validation_and_views.md).
- **A page controller returns its `Either`** ([#801](https://github.com/higher-kinded-j/higher-kinded-j/issues/801)). A `@Controller` method returning `Either<E, String>` renders the `Right`'s view. A `Left` gets its mapped status and headers, then the view it names through `ViewCarrier`, or `hkj.web.either.error-view`. See [View-returning controllers](../spring/bean_validation_and_views.md#view-returning-controllers).
- **springdoc documents the responses the handlers write** ([#804](https://github.com/higher-kinded-j/higher-kinded-j/issues/804)). Add `hkj-spring-boot-openapi` beside springdoc. A controller returning `Either` then documents its `Right` value and one response per status its `Left` can take, and a `@Valid` parameter documents its 422. A custom resolver or strategy can answer for a type too, through the new `resolveType` or `statusCodeForType`. See [OpenAPI Documents](../spring/openapi.md).
- **A Thymeleaf template reads a `Maybe` with `#maybe`** ([#814](https://github.com/higher-kinded-j/higher-kinded-j/issues/814)). Add `hkj-spring-boot-thymeleaf` beside `spring-boot-starter-thymeleaf`, and every template can ask `#maybe.isJust(m)`, or read a value through `#maybe.orNull(m)?.title`, with no controller unwrapping it to `null`. The `hkj-spring/thymeleaf-example` showcase, a tour built with htmx, runs in a browser. See [Thymeleaf and htmx](../spring/thymeleaf_and_htmx.md).
- **A Thymeleaf template reads a `Try` with `#try`** ([#1846](https://github.com/higher-kinded-j/higher-kinded-j/issues/1846)). `#try.isSuccess(t)` and `#try.isFailure(t)` test a `Try`, and `#try.value(t)` and `#try.message(t)` read the success's value or the failure's message as a `Maybe`, so a template never calls `get()` on a `Failure`. See [Read a `Try` with `#try`](../spring/thymeleaf_and_htmx.md#read-a-try).
- **A status outside 100 to 999 stops the application at startup** ([#1659](https://github.com/higher-kinded-j/higher-kinded-j/issues/1659)). A typo in `hkj.web.error-status-mappings`, or in a property that holds one status, used to start cleanly and go unreported. The context now fails, naming the key and the value. A custom `ErrorStatusCodeStrategy` outside the range fails the response, naming the error type. See [Error Status Mapping](../spring/spring_boot_integration.md#error-status-mapping).
- **A 4xx failure no longer logs at ERROR** ([#1658](https://github.com/higher-kinded-j/higher-kinded-j/issues/1658)). Every handler used to log it at ERROR with a stack trace. A 4xx failure, declared or configured, is now one WARN line naming its type, message and status, with no stack trace. A 5xx stays at ERROR, and each failure is counted in the metrics. See [Logging a failure](../spring/spring_boot_integration.md#logging-a-failure).
- **A `@WebMvcTest` slice renders an `Either` as the running application does** ([#795](https://github.com/higher-kinded-j/higher-kinded-j/issues/795)). The starter joins Spring Boot's `@WebMvcTest` and `@JsonTest` slices, so a `Left(NotFound)` in a slice test is a 404, not a 200 carrying a serialised `Either`. A `@WebMvcTest`'s `@ImportAutoConfiguration` of the three `Hkj*AutoConfiguration` classes can go. See [Slice Testing with `@WebMvcTest`](../spring/spring_boot_integration.md#slice-testing-with-webmvctest).
- **An `@HkjHttpClient` parameter annotation that can also annotate a type is written once** ([#1560](https://github.com/higher-kinded-j/higher-kinded-j/issues/1560)). One that is not repeatable, such as JetBrains' `@NotNull` or Lombok's `@NonNull`, was written twice on the generated `…HttpExchange` parameter, and the build failed with `is not a repeatable annotation interface`.
- **A handler timeout of 0 means no timeout** ([#1804](https://github.com/higher-kinded-j/higher-kinded-j/issues/1804)). `hkj.virtual-threads.stream-timeout-ms`, `hkj.virtual-threads.default-timeout-ms` and `hkj.async.default-timeout-ms` set to 0 used to fall back to the server's async timeout, 30 seconds in Tomcat, so a stream meant to run until it ended was cut off. Each handler now gives the request its own timeout, 0 included.
- **A `VStreamPath` event stays on its `data:` line when the `JsonMapper` indents** ([#1805](https://github.com/higher-kinded-j/higher-kinded-j/issues/1805)). With `spring.jackson.serialization.indent-output: true`, each event's JSON spread over several lines, and a browser's `EventSource` read only the first. Events are now written without indentation; other JSON responses keep the setting.
- **Circuit breakers and bulkheads report to Micrometer** ([#1748](https://github.com/higher-kinded-j/higher-kinded-j/issues/1748)). Each `CircuitBreaker` bean gets a state gauge, a call counter by outcome and a count of its changes of state. Each `Bulkhead` bean gets gauges of its active calls and free permits. Every meter is tagged with the bean's name. See [Monitoring with Spring Boot Actuator](../spring/spring_boot_integration.md#monitoring-with-spring-boot-actuator).

---

## Testing {#testing}

- **`SelectiveLaws` checks that `ifS` and `whenS` skip the branch the condition does not pick** ([#1403](https://github.com/higher-kinded-j/higher-kinded-j/issues/1403)). The new `assertIfSTrue`, `assertIfSFalse` and `assertWhenSFalse` fail against an instance that runs every branch, as the default `ifS` and `whenS` did before [#1358](https://github.com/higher-kinded-j/higher-kinded-j/pull/1358), so a `Selective` of your own can be tested for the skip. See [Selective](../functional/selective.md#laws).

---

## Build and tooling {#build-and-tooling}

- **The checker's `path-type-mismatch` note writes `(...)` after a conversion that takes an argument** ([#1689](https://github.com/higher-kinded-j/higher-kinded-j/issues/1689)). It told a `MaybePath` step in an `EitherPath` chain to use `toEitherPath()`, which `MaybePath` lacks. It keeps `()` where an overload takes none. See [Compile-Time Checks](../tooling/compile_checks.md).

---

## Documentation {#documentation}

- **The Path Types page lists every Path** ([#1715](https://github.com/higher-kinded-j/higher-kinded-j/issues/1715)). Its Quick Reference, its list by category and its summary gain the eight it left out, from `CompletableFuturePath` to `WriterPath`. The glossary's Effect Path entry links to the Quick Reference, in place of a shorter table.
- **`ConsoleProgram` in the examples gives each instruction a continuation** ([#1295](https://github.com/higher-kinded-j/higher-kinded-j/issues/1295)). Its functor's `map` ignored its function and returned the instruction unchanged, so its interpreters wrapped each result in `Free.pure` to make up for it. Now `map` composes onto the continuation, and the interpreters hand it their result, as for an `@EffectAlgebra` instruction set.
- **The mocking interpreter in `OpticInterpretersExample` uses its stub** ([#1296](https://github.com/higher-kinded-j/higher-kinded-j/issues/1296)). Part 5 printed real balances as mocked, because the program never read through a getter and the stub was keyed by a lens no operation carried. The program now reads the balance first, and a stubbed balance sends it down the branch where the transfer fails.

---

## Upgrading from 0.6.0 {#upgrading}

### Before you upgrade {#before-you-upgrade}

### What a running program can notice {#runtime-changes}

- **A publisher that over-sends no longer loses its completion or failure in a full queue** ([#1574](https://github.com/higher-kinded-j/higher-kinded-j/issues/1574)). `fromPublisher` reads the buffered elements, then delivers the first end signal instead of hanging. Publishers that honour demand keep the same behaviour.
- **`Par.traverse` only renders an item when its task is null** ([#1729](https://github.com/higher-kinded-j/higher-kinded-j/issues/1729)). A successful traversal no longer calls each item's `toString()`. Do not rely on that call for side effects. The null-task error message is unchanged.
- **A list or set that `Monoids.list()`, `Monoids.set()`, `Semigroups.list()` or `Semigroups.set()` combines cannot be changed** ([#1700](https://github.com/higher-kinded-j/higher-kinded-j/issues/1700)). A change to one, such as `path.written().add(...)` after a `via`, showed in every value that shared it. It now throws `UnsupportedOperationException`, as does the set from `SelectiveAnalyzer.collectPossibleEffects`. Copy first, or append with `tell`.
- **`foldMap` combines through `Monoid.combineAll`, so folding with `Monoids.list()`, `set()` or `string()` takes linear time** ([#1693](https://github.com/higher-kinded-j/higher-kinded-j/issues/1693)). Every fold but those over a `VStream` or built from a `Traversal`, generated folds included, calls the new `Monoid.combineMapped`. A `combineAll` of your own now sees each fold, as a view that applies the function as it is read. With `Monoids.update()`, they no longer overflow.
- **A retry round a breaker stops at an open circuit.** It throws the `CircuitOpenException`, where it used to retry and throw a `RetryExhaustedException`, or get through once the circuit half-opened. Catch it, or wait it out with `.delayFrom(RetryAfterHint::read)` in a policy that retries it. `Retry.retryTaskWithFallback` and `retryTaskWithRecovery` recover from it.
- **A `retryIf` that excludes `CircuitOpenException` can go**, unless its policy also has `delayFrom(RetryAfterHint::read)` and should still stop at an open circuit.
- **A timeout shows the last retry failure directly** ([#1413](https://github.com/higher-kinded-j/higher-kinded-j/issues/1413)). Read the last attempt's failure from `TimeoutException.getSuppressed()`. The timeout drops the `RetryExhaustedException` report, including its attempt count and interruption message. A cancelled permit wait counts as part of the timeout. See [When a timeout stops a retry](../resilience/retry.md#timeout-during-back-off).
- **A configured status outside 100 to 999 stops the application at startup** ([#1659](https://github.com/higher-kinded-j/higher-kinded-j/issues/1659)). This covers every entry of `hkj.web.error-status-mappings`, `hkj.web.either.default-error-status` and its legacy alias, and each handler's own status: `hkj.web.maybe-nothing-status`, `hkj.web.try-failure-status`, `hkj.web.validation-invalid-status`, `hkj.web.validation-field-error-status`, `hkj.web.io-failure-status`, `hkj.web.async-failure-status`, `hkj.web.vtask-failure-status`, `hkj.web.vstream-failure-status` and `hkj.web.free-path-failure-status`, even a value no response ever reached. Correct the value, or take it out so the default applies.
- **A failure written with a 4xx status logs at WARN** ([#1658](https://github.com/higher-kinded-j/higher-kinded-j/issues/1658)). It is one line with no stack trace, where it used to be an ERROR with one, so a log alert that counted ERROR lines no longer sees them. Watch WARN, or count the metrics the handlers already record, if such failures must alert. A 5xx is unchanged.
- **A `@WebMvcTest` slice loads the starter's web and Jackson auto-configuration, and a `@JsonTest` slice its Jackson module** ([#795](https://github.com/higher-kinded-j/higher-kinded-j/issues/795)). A test that asserted a `Left` as a 200, or an `Either` in its raw shape, sees the application's rendering, so update the assertion. A slice ignores `@SpringBootApplication(exclude = ...)`, so move a starter class's exclusion to `spring.autoconfigure.exclude`, which slices read.
- **`StandardCodecs.bigDecimal()` rejects a source longer than 1,000 characters** ([#1731](https://github.com/higher-kinded-j/higher-kinded-j/issues/1731)), with its usual message, where it used to parse it. A mapping leaf that took such a number now reports it invalid.
- **`RetryPolicy.fixed` caps a wait at 5 minutes, not at its own delay** ([#800](https://github.com/higher-kinded-j/higher-kinded-j/issues/800)). Its `maxDelay()` is now 5 minutes, or the delay when longer, so a `Retry-After` can ask for more. A `withBackoffMultiplier` over 1 now grows its waits, and a longer `withInitialDelay` now sets every wait, up to that cap. To keep the old cap, add `.withMaxDelay(delay)`.
- **A retry policy now caps its first wait at `maxDelay`** ([#1724](https://github.com/higher-kinded-j/higher-kinded-j/issues/1724)). Before, the first wait used the initial delay even when it exceeded the cap. To keep a longer first wait, set `maxDelay` at least as high as the initial delay.
- **`RetryEvent` has a fifth component, `delaySource`** ([#800](https://github.com/higher-kinded-j/higher-kinded-j/issues/800)). Its `toString` and `equals` include it, and so does a serialiser that writes record components, such as Jackson. An event names `BACKOFF` unless a hint set the wait: the policy's `delayFrom`, or a typed retry's `delayHint`.
- **`CircuitOpenException` and `RetryEvent` refuse a null** ([#800](https://github.com/higher-kinded-j/higher-kinded-j/issues/800)). Building either with a null argument now throws `NullPointerException`, naming the argument. The library never passes one, so only code that builds them itself can notice.
- **A failed `@Valid` request answers 422, not 400** ([#801](https://github.com/higher-kinded-j/higher-kinded-j/issues/801)). With Bean Validation on the classpath, a handler that writes a body answers with the located 422. So does a `@Validated` controller's constrained parameter, which got Spring's 500. Your own `@ExceptionHandler` still wins. Set `hkj.web.bean-validation-bridge-enabled: false` to keep Spring's answer, or expect 422 in a test.
- **A `@Controller` method returning `Either<E, String>` renders a view** ([#801](https://github.com/higher-kinded-j/higher-kinded-j/issues/801)). With no `@ResponseBody`, the string in an `Either` or an `EitherPath` is a view name, as Spring treats a returned `String`, where it used to be written as JSON. Add `@ResponseBody`, or use `@RestController`, to keep the JSON.
- **`IOPath.map` and `IOPath.peek` refuse a null from an `IO` written by hand** ([#1737](https://github.com/higher-kinded-j/higher-kinded-j/issues/1737)). The function used to be given the null. Now the step fails with the message `unsafeRun()` gives, as `via` and `then` already did. Only an `IO` written as a lambda that returns null, wrapped with `Path.ioPath`, can notice.
- **The parallel and race helpers on `IOPath` and `PathOps` report an interrupt as `withTimeout` does** ([#1462](https://github.com/higher-kinded-j/higher-kinded-j/issues/1462)). `parZipWith`, `race`, `parSequenceIO`, `parZip3`, `parZip4` and `raceIO` threw a plain `RuntimeException`. They now throw a `VTaskExecutionException` with the same message, whose cause is the `InterruptedException`, so a `VStream`'s `recover` lets it through. Catching `RuntimeException` still catches it.
- **A `Lazy` whose run was cancelled tries its work again** ([#1677](https://github.com/higher-kinded-j/higher-kinded-j/issues/1677)). An `InterruptedException`, one wrapped in another exception, or any failure while the thread is interrupted is still thrown, but leaves the `Lazy` unevaluated. Before, every later `force()` threw it. Work that always fails this way now runs again on each `force()`. A `LazyPath` does the same.
- **A stream or task with a timeout of 0 runs until it ends** ([#1804](https://github.com/higher-kinded-j/higher-kinded-j/issues/1804)). It used to stop at the server's async timeout, or at `spring.mvc.async.request-timeout` when that was set. To keep a limit, set the timeout to it.
- **A deep `VTask` keeps a successful result through `recover`.** ([#1736](https://github.com/higher-kinded-j/higher-kinded-j/issues/1736)) A recovery function that handled the old stack overflow is skipped when the chain succeeds. Short chains can allocate more during execution.
- **A timed task runs on the caller's thread** ([#1862](https://github.com/higher-kinded-j/higher-kinded-j/pull/1862)). Inside `VTask.timeout`, a circuit breaker or a `withTimeout`, `Thread.currentThread()` is the caller's, and a `ThreadLocal` the task sets and does not clear stays set afterwards. A `@Transactional` method there joins the caller's transaction. Timeouts share one daemon timer thread, `hkj-vtask-timeout`, which sends each interrupt from a short-lived virtual thread, `hkj-vtask-timeout-expiry`.
- **On a platform thread, a timeout cannot cut a blocking socket read** ([#1862](https://github.com/higher-kinded-j/higher-kinded-j/pull/1862)). The timed task runs on the caller's thread, and only a virtual thread's interrupt stops a `java.net.Socket` read. So a JDBC call under a breaker on a servlet worker runs until its read ends. Use virtual threads, a read timeout, or `detachOnCancel()` before the timeout.
- **An interrupt of the caller reaches a timed task directly** ([#1862](https://github.com/higher-kinded-j/higher-kinded-j/pull/1862)). The timeout throws `InterruptedException` when the task throws one or keeps the interrupt status, or the caller arrived interrupted. A task that swallows the interrupt silently passes its outcome through. If the time runs out before the task takes the interrupt, the `InterruptedException` still wins.

### What stops a build that compiled {#build-changes}

| Area | Now fails the build | Do this | Issue |
|---|---|---|---|
| Effect Paths | A record pattern that takes `RetryEvent` apart into four components | Add a fifth, for `delaySource` | [#800](https://github.com/higher-kinded-j/higher-kinded-j/issues/800) |
| Optics | A `@ViaConstructor` `parameterOrder` that passes another value to a constructor parameter `geteMail()` reads, or, with `-Werror`, one that leaves that parameter out | Write the order the message offers; where the constructor derives the value on purpose, annotate the lens `@SuppressWarnings("shorter-constructor")` | [#1291](https://github.com/higher-kinded-j/higher-kinded-j/issues/1291) |
| Mapping | In Gradle's incremental build, a spec whose domain or wire type, merge source or target, or the signature of a method its `Impl` inherits names a type another processor writes, which built before without its `Impl` | Build from clean, declare that type in source, or have its processor write it in a source set of its own | [#1793](https://github.com/higher-kinded-j/higher-kinded-j/issues/1793) |
| Optics | An exhaustive `switch` over an `Edit` or a `FallibleEdit` that names `Edit.Infallible` and has no case for `Change` | Add a case for `Change`, the edit `Edits.diff` makes, or match `Edit` itself | [#815](https://github.com/higher-kinded-j/higher-kinded-j/issues/815) |
| Optics | In Gradle's incremental build, a record with a type parameter, nested in a type another processor writes and carrying the optics annotation of a record that names it, which built before without its optics | Build from clean, or declare the type it is nested in in source | [#1823](https://github.com/higher-kinded-j/higher-kinded-j/issues/1823) |
| Mapping | Specs naming each other's `Impl`, directly or through others, in a default method's signature or a type each maps | Use the spec interface as the type there, or move the name into a `static` method | [#1775](https://github.com/higher-kinded-j/higher-kinded-j/issues/1775) |

### Deprecated for removal in 0.8.0 {#deprecated}

| Deprecated | Replacement | Recipe |
|---|---|---|
| `ProcessorUtils.typeNameOf`, `resolvedTypeNameOf` and `typeVariableOf`, in their forms that take `Elements` and no `Types` ([#1585](https://github.com/higher-kinded-j/higher-kinded-j/issues/1585)) | The same call with the round's `Types` first, which reads a class value against its member's bound. In a generator, `context.typeNameOf(type)`, `context.resolvedTypeNameOf(argument)` and `context.typeVariableOf(parameter)` make those calls | By hand |
| `GenerationContext(targetPackage, elements)` ([#1585](https://github.com/higher-kinded-j/higher-kinded-j/issues/1585)) | `GenerationContext(targetPackage, elements, types)` | By hand |

---

**Previous:** [Upgrading](upgrading.md)
**Next:** [v0.6.0](v0_6_0.md)
