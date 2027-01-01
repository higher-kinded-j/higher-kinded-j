# HTTP Client: `@HkjHttpClient` for Spring Boot

## Table of Contents

- [Overview](#overview)
- [Quick Start](#quick-start)
- [Generated Artifacts](#generated-artifacts)
- [Supported Return Types](#supported-return-types)
- [Error Decoding](#error-decoding)
- [Undecodable Bodies (`@OnUndecodable`)](#undecodable-bodies-onundecodable)
- [Shared Error Statuses (`@ErrorStatus`)](#shared-error-statuses-errorstatus)
- [Per-Status Error Types (`@OnStatus`)](#per-status-error-types-onstatus)
- [Global Status Mapping (config)](#global-status-mapping-config)
- [Connection Configuration](#connection-configuration)
- [Retrying What Is Safe to Repeat](#retrying-what-is-safe-to-repeat)
- [Resilience and Retry-After](#resilience-and-retry-after)
- [Streaming (SSE)](#streaming-sse)
- [Generic Clients](#generic-clients)
- [Security](#security)
- [Related Documentation](#related-documentation)

## Overview

The Effect Path return-value handlers are the **server** side: a controller returns an `EitherPath`
and a typed error becomes a 4xx/5xx response carrying `{"success": false, "error": <E>}`.
`@HkjHttpClient` is the **client** side. When this service calls another over HTTP, the response is
folded back into an Effect Path with the typed error decoded, so the typed error channel is
preserved end-to-end across services rather than collapsing into a status code that the caller has
to reverse-engineer.

You write a Path-typed `@HttpExchange` interface; the annotation processor generates the Spring
proxy, the decoding facade, and the configuration that wires them. You autowire the interface and
call it; failures arrive as a `Left` of your declared error type.

> This page is the reference. For a guided, narrative walkthrough see the hkj-book chapter
> [Declarative HTTP Clients](https://higher-kinded-j.github.io/spring/declarative_http_clients.html)
> (`hkj-book/src/spring/declarative_http_clients.md`).

## Quick Start

Add the starter, which carries the client runtime, and the processor that generates the clients. A
dependency never adds to the processor path, so the starter cannot bring the processor. The HKJ build
plugin's `spring = true` (Maven: `<spring>true</spring>`) adds both, and the book's
[Step 1](https://higher-kinded-j.github.io/latest/spring/declarative_http_clients.html#step-1-add-the-starter)
shows the Maven form:

```gradle
dependencies {
    implementation("io.github.higher-kinded-j:hkj-spring-boot-starter:LATEST_VERSION")
    annotationProcessor("io.github.higher-kinded-j:hkj-spring-boot-client-processor:LATEST_VERSION")
}
```

Then annotate a Path-typed `@HttpExchange` interface:

```java
@HttpExchange("/users")
@HkjHttpClient
public interface UserClientApi {

  @GetExchange("/{id}")
  EitherPath<ApiError, UserDto> getUser(@PathVariable String id);

  @PostExchange                                                  // deferred on a virtual thread →
  VTaskPath<Either<ApiError, UserDto>> create(@RequestBody UserDto body);   // breaker/timeout/…
}
```

Autowire the **interface itself** and use it. The generated `UserClientApiClient` is registered as a
bean of your interface type, so you never reference the generated class names:

```java
@Autowired UserClientApi userClientApi;          // the generated UserClientApiClient is injected

EitherPath<ApiError, UserDto> path = userClientApi.getUser("42");
path.run().fold(this::handleError, this::renderUser);   // typed error, no status-code archaeology
```

Point it at the target service with configuration (no `base-url` in the annotation):

```yaml
spring:
  http:
    serviceclient:
      userClientApi:                 # group = decapitalised interface name
        base-url: http://users.internal
        read-timeout: 2s
```

## Generated Artifacts

For an interface `Foo`, the processor emits three siblings:

| Generated type | Role |
| -------------- | ---- |
| `FooHttpExchange` | A native `@HttpExchange` interface with the Path return types unwrapped to `ResponseEntity<T>`, and the mapping/parameter annotations (`@GetExchange`, `@PathVariable`, …) copied through. Spring's `HttpServiceProxyFactory` proxies this. |
| `FooClient` | Implements your `Foo` interface. Each method dispatches to the matching `FooHttpExchange` method via `HkjClientExchange` and decodes a `Left` from the response envelope. Registered as the `Foo` bean. |
| `FooClientConfiguration` | A `@Configuration` that registers the group with Spring 7 `@ImportHttpServices` and exposes the `FooClient` bean. |

The codegen is deterministic (methods are collected via `getAllMembers`, de-duplicated by erased
signature, and sorted), so repeated builds produce byte-identical sources.

## Supported Return Types

| Declared return type | Folded into | Notes |
| -------------------- | ----------- | ----- |
| `EitherPath<E, T>` | `Right(body)` on 2xx, `Left(decoded)` on a 4xx/5xx envelope | Eager: the call runs when the method is invoked. |
| `VTaskPath<Either<E, T>>` | the same `Either`, deferred on a virtual thread | Lazy: layer `timeout` / `withCircuitBreaker` on the returned path before running it. For retry, see [Retrying What Is Safe to Repeat](#retrying-what-is-safe-to-repeat). |
| `MaybePath<T>` | `Just(body)` on 2xx, `Nothing` on 404 or empty body | Other failures propagate as the original exception. |
| `EitherPath<E, Maybe<T>>`, `VTaskPath<Either<E, Maybe<T>>>` | `Right(Just(body))` on 2xx, `Right(Nothing)` on 404 or empty body, `Left(decoded)` on any other 4xx/5xx | For a lookup that can also fail with a typed error. The 404 is not decoded, unless the method has an `@OnStatus(404)`, which makes it a `Left`. A `Maybe<Unit>` holds `Unit.INSTANCE` on 2xx, whatever the body. |
| `EitherPath<E, Unit>`, `VTaskPath<Either<E, Unit>>` | `Right(Unit.INSTANCE)` on 2xx, whatever the body | For an endpoint that sends no body. The native method returns `ResponseEntity<Void>`; declaring `Void`, or a wildcard or type variable bounded by `Void`, is a compile error. |
| `MaybePath<Unit>` | `Just(Unit.INSTANCE)` on 2xx, whatever the body, `Nothing` on 404 | For an endpoint that sends no body and may answer 404. |
| `EitherPath<Unit, T>`, `VTaskPath<Either<Unit, T>>` | `Left(Unit.INSTANCE)` on a 4xx/5xx, whatever the body | For an endpoint whose errors carry nothing, with the default decoder. Declaring `Void` as the error type, or in an `@OnStatus`, is a compile error. |

A `Right` always holds a value, so where `T` is not a `Maybe`, `EitherPath<E, T>` and
`VTaskPath<Either<E, T>>` refuse a 2xx response with no body: it propagates as an `EmptyResponseBodyException`, a `RestClientException`
that carries the response's status and headers. The request has already been made by then, so
exclude that type from a retry policy that retries every throwable.

Changing a method's `T` to `Maybe<T>` turns its 404 from a `Left` into `Nothing`, even where a
variant of the error type declares 404 with `@ErrorStatus`, or `hkj.client.status-error-mappings`
maps it. Only an `@OnStatus(404)` on the method keeps the `Left`.

A cancelled call is not a typed error either: a `VTaskPath` method fails with an
`InterruptedException` whose cause is the client's exception, so `handleError` and the other
recoveries let it through. A call counts as cancelled when it fails with the thread's interrupt
status set, whatever the request factory threw, or with an exception that reports an interrupt. A
`withRetry` copy's retry that an interrupt stops counts too, and its `RetryExhaustedException` is
then the cause. `unsafeRun()` wraps the interrupt in a `VTaskExecutionException`; `runSafe()` holds
the `InterruptedException` itself. A timeout's `InterruptedIOException` subclass stays an ordinary
failure.

The runtime translators live in `HkjClientExchange`:

```java
HkjClientExchange.either(Supplier<ResponseEntity<T>>, ResponseErrorDecoder<E>) → EitherPath<E, T>
HkjClientExchange.eitherVTask(Supplier<ResponseEntity<T>>, ResponseErrorDecoder<E>) → VTaskPath<Either<E, T>>
HkjClientExchange.maybe(Supplier<ResponseEntity<T>>) → MaybePath<T>
HkjClientExchange.eitherUnit(Supplier<? extends ResponseEntity<?>>, ResponseErrorDecoder<E>) → EitherPath<E, Unit>
HkjClientExchange.eitherVTaskUnit(Supplier<? extends ResponseEntity<?>>, ResponseErrorDecoder<E>) → VTaskPath<Either<E, Unit>>
HkjClientExchange.maybeUnit(Supplier<? extends ResponseEntity<?>>) → MaybePath<Unit>
HkjClientExchange.maybeBody(Supplier<ResponseEntity<T>>) → Supplier<ResponseEntity<Maybe<T>>>
HkjClientExchange.maybeUnitBody(Supplier<? extends ResponseEntity<?>>) → Supplier<ResponseEntity<Maybe<Unit>>>
HkjClientExchange.nothingOn404(Supplier<ResponseEntity<Maybe<T>>>) → Supplier<ResponseEntity<Maybe<T>>>
HkjClientExchange.vstream(Supplier<InputStream>, Class<T>, JsonMapper) → VStreamPath<T>
```

The generated facade calls these for you; they are also usable directly when you want a translator
without codegen. The three that return a `Supplier` read a lookup's response as a `Maybe`, for
`either` or `eitherVTask` to fold.

## Error Decoding

A failed response (`RestClientResponseException`) is turned into your declared error type by a
`ResponseErrorDecoder<E>`. Rather than wiring one decoder bean per error type, the generated client
autowires a single `ResponseErrorDecoderFactory` and builds a per-method decoder for whatever error
type that method declares. Each per-method decoder is created **once**, in the generated client's
constructor, and reused for every call — a custom `ResponseErrorDecoderFactory` therefore sees only
construction-time state, not per-call state:

```java
@FunctionalInterface
public interface ResponseErrorDecoderFactory {
  <E> ResponseErrorDecoder<E> create(Class<E> errorType);
  default <E> ResponseErrorDecoder<E> plain(Class<E> errorType) { return create(errorType); }
}
```

The default bean is `JsonResponseErrorDecoderFactory`, backed by the application's Jackson
`JsonMapper`. It expects the server envelope `{"success": false, "error": <E>}` and deserialises
`<E>`. A concrete error type decodes with no annotations; a sealed `DomainError` hierarchy needs a
closed `@JsonTypeInfo`/`@JsonSubTypes` discriminator (see
[Jackson Serialisation](JACKSON_SERIALIZATION.md#client-side-deserialisation-hkjhttpclient)), or
variants that [declare their status](#shared-error-statuses-errorstatus) with `@ErrorStatus`.
A `Unit` error type reads no body: every error response decodes to `Unit.INSTANCE`, whatever its
body, just as a `Unit` success ignores its body. A `Void` error type cannot hold a value: the
processor refuses it, and so does the decoder when it is built, with `IllegalArgumentException`.
Declare `Unit` instead.

The decoder offers the response's status to the binding, as a Jackson injectable value under the id
`ClientErrorResponse.STATUS`, beside any the mapper has of its own. A record that asks for it is
given it, and any other binds from the body alone:

```java
public record NotFound(@JacksonInject(ClientErrorResponse.STATUS) int status, String message) {}
```

The component can be an `int`, an `Integer`, a `long` or an `HttpStatusCode`. An `HttpStatus` is
given only a status that enum names. A component of any other type fails the decode.

- **A body with a `status` of its own.** The response's status is used either way. Jackson still
  reads the body's property, so one that is not a number, as in `{"status":"error"}`, fails the
  decode. Add `useInput = OptBoolean.FALSE` so that Jackson does not read it.
- **A record another mapper reads.** Only this decoder offers the status, so a mapper that binds the
  record anywhere else, as a `@JsonTest` or a cache does, fails for want of it. Add
  `optional = OptBoolean.TRUE`, and that mapper reads the status from the JSON the record wrote.
  Type the component `Integer`, which is null where the JSON has none. Or give that mapper a value
  for the id, with `new InjectableValues.Std().addValue(ClientErrorResponse.STATUS, 404)`.

It offers the response's `Retry-After` the same way, under the id `ClientErrorResponse.RETRY_AFTER`.
A record that implements `RetryAfterHint` too gives the wait to a retry:

```java
public record Busy(
    String message,
    @JacksonInject(ClientErrorResponse.RETRY_AFTER) @Nullable Duration retryAfter)
    implements RetryAfterHint {

  @Override
  public Optional<Duration> retryAfterHint() {
    return Optional.ofNullable(retryAfter);
  }
}
```

The component is a `Duration` or an `Optional<Duration>`. Any other type fails the decode of every
response, with the header or without it.

- **With no header,** a `Duration` is null and an `Optional<Duration>` is empty. Where the body has a
  property with the component's name, a `Duration` takes its value, and an `Optional<Duration>` stays
  empty. With a header, both take the header's.
- **The wait is worked out once, as the error is decoded.** Where the header holds a date, the
  component is the time that was left then, and it does not count down.
- **`useInput` and `optional` do here what they do for the status.** A body property that is not a
  duration fails the decode unless `useInput` is `FALSE`. Put `optional` on a `Duration`: an
  `Optional<Duration>` is null where another mapper finds no value.
- **An error type shared with the server is better left alone.** To ask, it would need Jackson's
  annotation and this module. Copy `retryAfter()` in a custom decoder instead.

**Talking to non-HKJ servers.** The default decoder binds a body with no `error` node whole. For an
empty body, or one that does not bind, it raises `ResponseErrorDecodeException`, for any error type
but `Unit`. Where only some responses are like that, an
[`@OnUndecodable`](#undecodable-bodies-onundecodable) method is enough. Otherwise register a custom
`ResponseErrorDecoder` (or a whole `ResponseErrorDecoderFactory` bean, replacing the default) that
maps the status and body to your error type. Each failure is presented to the decoder as a
`ClientErrorResponse` record exposing the status (`statusValue()`), headers, body, and a parsed
`retryAfter()`. A custom decoder that throws for a body it cannot read keeps the `Retry-After` by
building the exception from the response, `new ResponseErrorDecodeException(response, cause)`.

## Undecodable Bodies (`@OnUndecodable`)

An HKJ service has things in front of it that send no envelope: Spring Security refuses a token with
an empty 401, a load balancer answers a 502 with an HTML page, and Spring Boot answers an unknown
route with JSON of its own, whose `error` is a string. The error type can say what such a response
becomes, in a static method:

```java
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes(@JsonSubTypes.Type(value = AppError.NotFound.class, name = "NotFound"))
public sealed interface AppError {
  record NotFound(String message) implements AppError {}
  record Unread(int status) implements AppError {}

  @OnUndecodable
  static Maybe<AppError> unread(ClientErrorResponse response) {
    return response.status().is4xxClientError()
        ? Maybe.just(new Unread(response.statusValue()))
        : Maybe.nothing();   // throws ResponseErrorDecodeException, as without the method
  }
}
```

- **It returns the error type, or a `Maybe` of it.** `Nothing` throws the exception the decoder
  threw, `Retry-After` included. Return `AppError` where every such response should be a `Left`. It
  must not return null, and what it throws takes the place of the decoder's exception.
- **A `Left` is never a circuit breaker's failure.** A `CircuitBreaker` counts a returned value as a
  success, so a run of 502 pages each made a `Left` never opens the circuit. Return `Nothing` for a
  response that stands for an outage.
- **A thrown refusal is retried and counted.** In a path's own retry, such as
  `EitherPath.withRetry(() -> call, retryOn, policy)`, `retryOn` sees only a `Left`. The policy's
  predicate decides on a thrown failure, and by default it repeats every one.
  `HkjHttpClients.withRetry` never repeats a failure to decode an error response. A breaker counts it
  too. As a `Left`, an empty 401 is no longer a thrown failure: the breaker counts a success, and a
  path's retry repeats it only if its `retryOn` selects that error. `HkjHttpClients.withRetry`
  repeats a 401 only if its own `retryOn` selects one.
- **An unreadable 429 is a 4xx too.** As a `Left` it no longer tells a path's own retry how long to
  wait. Return `Nothing` for it, and a policy given `delayFrom(RetryAfterHint::read)` reads the wait
  from the exception. Or copy `response.retryAfter()` into the error, and read it with the typed
  `withRetry(retryOn, delayHint, policy)`. `HkjHttpClients.withRetry` reads the header from
  the response itself, so the same policy waits there either way.
- **It covers every decoder of the client's method.** That is the default one, each `@OnStatus` type's, one
  from `hkj.client.status-error-mappings`, and a custom decoder that throws
  `ResponseErrorDecodeException`. Any other exception propagates.
- **A body that binds never reaches it.** That includes one bound to the variant its status picks. A gateway's JSON object, such as `{"message":"…"}`, usually
  binds to a record or to a type with a `defaultImpl`, with nulls for what it lacks. That is a
  `Left`, even on a 502. A stricter type, with a `@JsonProperty(required = true)`
  component that body lacks, does not bind it, so the method is asked.
- **Only the error type the client's method declares is asked.** One on a supertype, on a subtype,
  or on the class an `@OnStatus` names, has no effect.
- **The processor checks its shape.** It must be static and not private, take one
  `ClientErrorResponse` and throw no checked exception, and the generated client must be able to see
  it. An error type marks at most
  one. A method of another shape is reported where it is declared, with each rule it breaks, in a
  module that holds no client too.
- **It may take the decoder's exception too**, as a second parameter:
  `static Maybe<AppError> unread(ClientErrorResponse response, ResponseErrorDecodeException why)`.
  Its cause says why the body did not decode.
- **It hides a mistake in the type's own annotations**, which reads as an undecodable body
  too. Test that each error the server sends still decodes, and log the exception to see why one
  did not.

A hand-written client or factory gets the same with `ResponseErrorDecoder.onUndecodable`:

```java
ResponseErrorDecoder<AppError> decoder =
    factory.create(AppError.class).onUndecodable(AppError::unread);
```

## Shared Error Statuses (`@ErrorStatus`)

Where the client and the server share a sealed error type, the client reads the `@ErrorStatus` that
each variant carries, so it does not name the statuses again:

```java
public sealed interface AccountError {
  @ErrorStatus(409)
  record EmailTaken(String email) implements AccountError {}

  @ErrorStatus(404)
  record NoSuchAccount(String id) implements AccountError {}
}
```

On a method that declares `AccountError`, a 409 decodes into `EmailTaken` and a 404 into
`NoSuchAccount`, unless an `@OnStatus` or a global mapping names another type for it.

- **The client finds the status the server finds:** on the variant, then its interfaces, then its
  superclass, and through meta-annotations. Variants are found at any depth of the hierarchy.
- **A status picks a variant only if no other variant declares it.** A shared status, such as one
  `@ErrorStatus` on a sealed sub-interface that permits two records, decodes into the declared type.
- **A `non-sealed` abstract variant is never picked**, since Jackson cannot build it. It still
  counts as declaring its status, so a record with the same one shares it.
- **A variant that implements `HttpStatusCarrier` is left out**, annotated or not: the server reads
  its status from the value.
- **It applies only where Jackson cannot read the declared type itself.** Type information, a
  registered deserialiser or a concrete declared class means the body decides, as it would without
  `@ErrorStatus`.

`JsonResponseErrorDecoderFactory` does this in `create`. Its `plain`, and a factory of your own, do
not. The annotation is in `hkj-spring-boot-http`, which `hkj-spring-boot-client` brings at run time.

## Per-Status Error Types (`@OnStatus`)

Map individual statuses to distinct error subtypes on a single method with the repeatable `@OnStatus`
annotation. Each subtype must be assignable to the method's declared error type:

```java
@GetExchange("/{id}")
@OnStatus(value = 404, error = UserNotFoundError.class)
@OnStatus(value = 409, error = ConflictError.class)
EitherPath<DomainError, UserDto> getUser(@PathVariable String id);
```

A method's `@OnStatus` is built with the factory's `plain(...)` path, so it bypasses the global
configuration map below and a variant's `@ErrorStatus`, and always wins.

A status outside 100 to 999 is a compile error, since no response carries it. One from 100 to 399 or
from 600 to 999 is a warning: Spring's `RestClient` treats only 400 to 599 as errors, so the override
has no effect unless the application adds its own status handler.

## Global Status Mapping (config)

The client-side analogue of the server's `hkj.web.error-status-mappings`: map a status to an error
type once, for every client, with no annotations.

```yaml
hkj:
  client:
    status-error-mappings:
      404: com.example.UserNotFoundError
      429: com.example.RateLimitError
```

For each method, a configured status whose type is **assignable** to that method's declared error
type decodes into the subtype; a non-assignable mapping or an unmapped status decodes as it would
with no mapping. A mapping of 404 does not reach a method that returns a `Maybe` inside an `Either`,
which reads a 404 as `Nothing`. A class that cannot be resolved, `java.lang.Void` or a primitive such as `int` fails fast at startup, as does
a status outside 100 to 999. A status from 100 to 399 or from 600 to 999 is logged as a warning, by the
rule for `@OnStatus`. Full key reference:
[CONFIGURATION.md](CONFIGURATION.md#hkjclientstatus-error-mappings).

**Precedence (highest first):** `@OnStatus` (per-method) → `hkj.client.status-error-mappings`
(global) → the one variant whose [`@ErrorStatus`](#shared-error-statuses-errorstatus) declares the
status → the method's declared error type. The global map only ever narrows to a subtype of what
the method already declares; it never changes the declared error channel.

## Connection Configuration

Base URL, timeouts, default headers and API versioning are standard Spring Boot
`spring.http.serviceclient.<group>.*` properties, bound by the `spring-boot-restclient` module that
the starter pulls in. `@HkjHttpClient` only generates the `@ImportHttpServices` group those keys
target. The group key is the decapitalised interface name (`UserClientApi` → `userClientApi`) unless
you set `@HkjHttpClient(group = "...")`. See
[CONFIGURATION.md](CONFIGURATION.md#springhttpserviceclientgroup) for the key reference.

## Retrying What Is Safe to Repeat

`HkjHttpClients.withRetry` gives a copy of a generated client that repeats only the methods that
are safe to repeat, and sends every other method once:

```java
UserClientApi users =
    HkjHttpClients.withRetry(
        userClientApi,
        response -> response.statusValue() == 429 || response.statusValue() == 503,
        RetryPolicy.exponentialBackoffWithJitter(3, Duration.ofMillis(100))
            .retryIf(HkjHttpClients::isTransportFailure)  // a dropped connection, say
            .delayFrom(RetryAfterHint::read)              // as long as the server asks
            .withMaxDelay(Duration.ofSeconds(30)));       // but never more than 30 seconds

users.getUser("42");   // a GET: may be repeated
users.create(body);    // a POST: sent once
```

- **The processor reads each method's HTTP method.** It reads the method's mapping annotation, or
  else the type-level `@HttpExchange`. GET, HEAD, OPTIONS, TRACE, PUT and DELETE, idempotent by
  RFC 9110, are repeated; any other method is sent once, unless
  [it was never sent](#repeating-a-post-that-was-never-sent) and you ask for that.
- **`@Idempotent` and `@Idempotent(false)` correct the HTTP method.** Use them for a POST that only
  reads, or a PUT that appends.
- **A method whose HTTP method the processor cannot read is sent once.** It may name none, take
  Spring's `HttpMethod` (or an `Optional` of one), or redefine it in its own composed annotation.
- **An HTTP method changed on each call is invisible to the processor.** Your own
  `HttpServiceArgumentResolver` or `HttpRequestValues.Processor` can change it, and the copy still
  goes by the annotation. Mark such a method `@Idempotent(false)`.
- **A `retryOn` predicate decides an error response, before it is decoded.** Once the attempts run
  out, the last one is decoded as usual. A policy given `.delayFrom(RetryAfterHint::read)` waits as its
  `Retry-After` asks, whatever its body.
- **The policy's predicate decides every failure the exchange throws.** With no `retryIf` it
  selects every one, a success body that is not valid JSON included.
  `HkjHttpClients::isTransportFailure` selects a failure to reach the server or to read its answer,
  and passes over that body.
- **A failure to decode an error response's body is thrown as it would be without the copy.** It is
  not itself a reason to repeat.
- **A failure that reports an interrupt is never repeated.** That is one with an
  `InterruptedException` in its chain, or a bare `InterruptedIOException`, as Jetty reports one
  after clearing the interrupt status. A subclass reports a timeout, and is a transport failure.
  Jetty also clears the status while it reads an error response's body, and Spring keeps no trace
  of it, so an interrupt there leaves a selected response to be repeated.
- **A thrown failure comes back wrapped once the attempts run out.** Catch
  `RetryExhaustedException`, whose `getCause()` is the last failure.
- **An `EitherPath` or `MaybePath` method waits on the calling thread.** Cap the wait with
  `withMaxDelay`: the policy's maximum delay is five minutes by default.
- **Each attempt sends the same arguments.** A body that can be read only once, such as an
  `InputStreamResource`, needs `@Idempotent(false)`.
- **The copy's retry sits inside the path's combinators.** A breaker on the result counts a call
  once its attempts run out. A `withRetry` on a copy's `VTaskPath` multiplies the attempts.
- **Make the copy once, where it is used.** It is as thread-safe as the client. A second bean of
  the client's type needs a qualifier.
- **The callbacks run on the thread that runs the exchange.** Make `retryOn` and the policy's
  predicate, listener and hint safe to run on many threads at once.
- **A client `withRetry` cannot copy comes back as it is.** That is a mock of the client's
  interface, a fake, a decorator, or a proxy such as an aspect's. Give `withRetry` the generated
  client, then decorate the copy. For a `@Lazy` injection point, inject an `ObjectProvider` of the
  client, and make the copy from its `getObject()` on first use. A client generated by 0.6.0 or
  earlier comes back as it is too, until it is compiled again.

### Retrying by the Decoded Error

Where the error type says which of its errors are transient, give `withRetry` a `RetryOn` in place of
the predicate:

```java
PayApi payments =
    HkjHttpClients.withRetry(
        payApi,
        RetryOn.error(PaymentError.class, PaymentError::isTransient)
            .otherwise(response -> response.statusValue() == 503),
        policy);
```

- **The error rule reads every error of its type**, one of a subtype included, whatever the status.
- **The `otherwise` rule reads the raw response where there is no such error to read.** That is a body
  that does not decode, a method with another error type, a `MaybePath` method, or a 404 that means
  `Nothing` to a method that returns a `Maybe` inside an `Either`. With no `otherwise`, such a
  response is never repeated.
- **The error an `@OnUndecodable` method gives is read like any other.**
- **Allow for null components.** JSON of another shape can bind to a record, with nulls for what it
  lacks.
- **What a rule throws reaches the caller, after one request.**

### Repeating a POST that was never sent

Some failures show that no server read the request, such as a refused connection. Give `withRetry` a
fourth argument, `unsentPolicy`, to repeat a call that is not safe to repeat after those alone:

```java
UserClientApi users =
    HkjHttpClients.withRetry(
        userClientApi,
        response -> response.statusValue() == 503,
        RetryPolicy.fixed(3, Duration.ofMillis(100)),   // the GET
        RetryPolicy.fixed(3, Duration.ofMillis(100)));  // the POST, when it was never sent
```

- **It repeats a call whose connection never opened.** The connection was refused, the host did not
  resolve, the connect timed out, or no pooled connection came free in time. A connect timeout from
  Jetty or Spring's simple request factory, and Jetty's wait for a connection, look like a read
  timeout, so they are not repeated.
- **Any other failure, and any error response, still sends it once.** `unsentPolicy`'s own predicate
  can narrow what is repeated, and never widen it.
- **One call must send one request.** Anything that sends a second request inside one call can hide
  that a server read the first, and the copy then sends an order twice.
  - Set `spring.http.clients.redirects=dont-follow`, since Spring Boot's clients follow redirects by
    default.
  - Build HttpClient 5 with `disableAutomaticRetries()`, or it sends a POST again by itself after a
    503.
  - Add no interceptor that sends again, such as one that refreshes a token.
- **A method that is safe to repeat goes by `retryOn` and `policy` alone.** `retryOn` can be a
  `RetryOn` here too.
- **`@Idempotent(false)` always means once.** Mark a POST with it when its body can be read only once.

## Resilience and Retry-After

A `VTaskPath<Either<E, T>>` method is deferred, so you can compose resilience before running it. A
POST is not safe to repeat, so this one gets a breaker and a timeout, and no retry:

```java
Either<ApiError, UserDto> result =
    userClientApi.create(body)          // VTaskPath<Either<ApiError, UserDto>>
        .withCircuitBreaker(breaker)
        .timeout(Duration.ofSeconds(2))
        .unsafeRun();
```

A copy from `withRetry` whose policy is given `.delayFrom(RetryAfterHint::read)` waits as any
response it repeats asks, whatever its body.
Write a retry around one call yourself only where the copy's does not fit, such as one with a breaker
inside it, and only around a call that is safe to repeat. Give its policy
`delayFrom(HkjHttpClients::retryAfter)`, which reads a thrown failure and a decoded error alike:

| The error response | Reaches your retry as | `HkjHttpClients::retryAfter` reads |
|---|---|---|
| To a `MaybePath` method, except a 404, or as a stream opens | Spring's own exception | Its `Retry-After`, where `RetryAfterHint::read` finds no wait |
| With a body that cannot be decoded | `ResponseErrorDecodeException` | Its `Retry-After` |
| Decoded into an error that asks for `ClientErrorResponse.RETRY_AFTER` | A `Left` | The wait it was given |
| Decoded into any other error | A `Left` | The wait its own `RetryAfterHint` gives; with none, the backoff decides |

It works a date out when the retry asks. A decoded error, and a `ResponseErrorDecodeException`, hold
the time that was left when the response was decoded.

- **A decoded error carries whatever the server sent.** An error such as
  `MfaThrottledError(int retryAfterSeconds)` brings its wait back as a field. Read it with the typed
  `withRetry(retryOn, delayHint, policy)`.
- **An `EitherPath` method's call goes in the static form.** Write
  `EitherPath.withRetry(() -> call, retryOn, delayHint, policy)`.
- **A `VTaskPath<Either<E, T>>` method's result becomes a `VResultPath` first.** Write
  `Path.vresult(path.run()).withRetry(retryOn, delayHint, policy)`.
- **A JSON object body usually decodes.** So a gateway's JSON 429 is a `Left` too, with no wait
  unless its type asks for one. Where the type cannot ask, a custom decoder copies
  `ClientErrorResponse.retryAfter()`, which parses the header (delta-seconds or HTTP-date), into it.
  For a body that cannot be decoded, an `@OnUndecodable` method can copy it.

## Streaming (SSE)

A streaming endpoint that the server renders with a `VStreamPath` (its `VStreamPathReturnValueHandler`
SSE format) is consumed with the runtime translator. Decoding is lazy and resource-safe: the response
stream is opened when the path is pulled and closed when it is drained to completion, fails, or is
stopped early by `take(n)`, `headOption()` or `find(...)` (bracket semantics over `VStream.unfold`):

```java
VStreamPath<Tick> ticks =
    HkjClientExchange.vstream(
        () -> restClient.get().uri("/ticks").retrieve().body(InputStream.class),
        Tick.class, jsonMapper);

List<Tick> all = ticks.run().toList();   // draining terminal
```

Each `data:` frame decodes into the element type; an `event: complete` frame ends the stream; an
`event: error` frame fails it with `SseStreamException`. Each line is capped at 1 MiB to bound memory
against a hostile or buggy upstream.

## Generic Clients

A client may extend a generic base interface with concrete type arguments, such as
`interface UserCrudApi extends CrudApi<ApiError, UserDto, String>`. The processor generates it as if
it redeclared each inherited method with those arguments in place of the base's type variables,
bean wiring included. A client with no type-level `@HttpExchange` of its own takes those Spring
would read from its bases. A client with its own uses only its own, so a base's prefix is not
joined to it. To find a composed one, the processor looks into the annotations the client and its
bases carry. Where one of them sets a value naming an enum or class the compile classpath lacks,
javac may warn of it; writing `@HttpExchange` on the client avoids that. The error type must be a concrete class, and the
processor refuses a client that passes one of its own type variables on as the error type.

The generated `…HttpExchange` is written into the client's package, so each annotation the
processor copies from a base, at type level, on a method or on a parameter, must be one that package
can write. The processor refuses the client, with one error naming the base and the annotation,
where the annotation, or a class or enum it names, is not public, or where a base's class file
names a type the compile classpath lacks, or leaves to its default a member typed as one, unless that
default names enum constants, or was written against another version of one, such as a `Class`
member whose bound no longer takes the class it names, or an annotation whose `@Target` no longer
admits where it is copied. It refuses one whose `@Target` names an `ElementType` constant the
compiling JDK lacks too. It refuses a method whose error type a base's class file names and the
compile classpath lacks, or whose success type, a parameter's type or a bound names such a type at
any depth; only the dependency mends that one.
Redeclare the method on the client where a method or parameter annotation is refused, or declare
`@HttpExchange` on it where a type-level one is, or add the missing dependency, at the version the
base was compiled with. For an `ElementType` constant, build against a version of the annotation
made for this JDK. A value javac would take as written against the version
here, such as an `int` where a member is now a `long`, is copied.

An annotation retained for the compiler alone, which Spring never reads, is left off instead. At
type level, a missing annotation retained at run time, on a base with no `@HttpExchange` the
processor can see, is refused too, since Spring may read one through it; a bare `@HttpExchange` on
the client will do where it needs nothing at type level. A deprecated annotation, such as Spring 7's
`org.springframework.lang.Nullable`, is copied with its warning suppressed on the generated
declaration, as javac reports it where it is written.

The facade and the native interface restate each method the client declares or inherits. Where the
method is deprecated, or its signature names a deprecated type, each generated declaration that
would draw the warning suppresses `deprecation`, or `removal`: the facade's method, which overrides
the method and names its types; the native method, which carries the copied `@Deprecated` and
suppresses the types it names; the decoder's field, for a deprecated error type; and the facade's
constructor, for a deprecated error or `@OnStatus` error type. The facade and the native interface
suppress a deprecated bound of a generic client's type parameter. For a deprecated client, or one
nested in a deprecated class, the facade and its configuration class suppress the warning that
naming it draws. A type-use annotation deprecated by `@Deprecated` or by a javadoc `@deprecated` tag
alone is left off the restated types, as is one written against another version of its jar that
javac would not take as written.

A varargs parameter is restated as varargs on both, as the client declares it. Where the client
inherits one method from two bases, one varargs and one taking an array, both take varargs, which
accepts an array too. A raw type is suppressed as `rawtypes` on each declaration that writes it out:
the facade's method for one anywhere in its signature, and the native method for one in a parameter,
the success type or a bound; the facade and the native interface for one in a bound of a generic
client's type parameter; and the decoder's field for a raw error type, as well as the constructor
where the method has an `@OnStatus` override. A varargs parameter
of a type javac does not reify, such as `List<String>...`, is suppressed as `unchecked` on both
methods, for the heap pollution javac reports where it is declared. Where the facade's method takes
varargs and a method it overrides takes an array, or the other way round, the facade suppresses
`overrides` on the class, which is the only place javac reads that suppression for an interface's
method. A client that redeclares a base's method with or without `...` draws the same warning in its
own source, so suppress `overrides` on the interface, not on the method.

A base read from a class file, a jar's or one that Gradle's incremental build did not recompile,
must have been compiled with `-parameters` where it has a bare `@PathVariable`, `@RequestParam`,
`@RequestHeader` or `@CookieValue`, which the processor names after its parameter. Without it
javac reads the names as `arg0`, `arg1`, and the processor refuses the binding (`cannot name the
binding of`) rather than bind that name. Compile the base with the flag, write the
name, as `@PathVariable("id")`, or redeclare the method on the client.

A client waits for the round that brings a type another processor writes, wherever it names one:
in an annotation, its `@HkjHttpClient` and each `@OnStatus` included, in a method's signature, in
a type parameter's bound, or in an interface it extends or that clause's type arguments. If no
round brings it, the processor reports that it generated nothing for the client, beside javac's own
error, and code that uses the generated types reports them missing too. A client also waits for a
type that only a base read from a class file names. If no round brings that one, the processor
refuses the client, saying the type `is not on this compilation's classpath`. javac itself refuses a
repeated `@OnStatus` whose status is a constant another processor writes (`expression not allowed
as annotation value`); write the repeats inside `@OnStatuses({...})`.

A class this processor generates is waited for like any other: another client's arrives the round
after that client is generated. A client's own `…Client`, `…HttpExchange` or `…ClientConfiguration`
never arrives while that client waits for it, nor does the class of a client that, in turn, waits for
one of the first client's. The processor then reports that it generated nothing for the client. Where
the client names such a class from its own package, or by its qualified name, the report says which
client the class would come from and asks for another type in its place. A class set as an
annotation's value reaches the processor with no name, so there the report lists the client's own
generated classes the value might name.

A generic `@HkjHttpClient` interface is supported **codegen-only**: the native interface and the
facade carry the type parameters, but the `@ImportHttpServices`/`@Bean` wiring is skipped, because a
generic client cannot be registered as a singleton bean. Instantiate the generated facade for a
concrete type rather than autowiring it, or declare a non-generic `@HkjHttpClient` interface that
extends the generic client with concrete type arguments; that interface gets a bean.

## Security

The client deserialises error bodies from another service, so treat them as untrusted input. Pin a
**closed** discriminator (`@JsonTypeInfo(use = Id.NAME)`) on sealed error types and never enable
`Id.CLASS` / default typing for a type decoded from a remote response. SSE frames are length-bounded.
Scope any outbound credentials to the trust boundary you are crossing. See
[SECURITY.md](SECURITY.md#outbound-calls-hkjhttpclient) for the full rationale.

## Related Documentation

- [Declarative HTTP Clients (hkj-book guide)](https://higher-kinded-j.github.io/spring/declarative_http_clients.html) - narrative walkthrough
- [Configuration Reference](CONFIGURATION.md#client-http-configuration) - `hkj.client.*` and `spring.http.serviceclient.*` keys
- [Jackson Serialisation](JACKSON_SERIALIZATION.md#client-side-deserialisation-hkjhttpclient) - decoding error bodies
- [Security Integration](SECURITY.md#outbound-calls-hkjhttpclient) - trust boundaries for outbound calls
- [hkj-spring README](README.md) - module overview
