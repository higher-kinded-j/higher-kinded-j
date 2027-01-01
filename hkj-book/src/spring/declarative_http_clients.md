# Declarative HTTP Clients: Typed Errors Across Services
## _Closing the Loop with `@HkjHttpClient`_

~~~admonish info title="What You'll Learn"
- Why a typed error collapses into a raw status code at the client boundary, and how `@HkjHttpClient` preserves it
- How to declare an HTTP client that returns `EitherPath`, `VTaskPath`, or `MaybePath`
- How to wire a client by configuration (base URL, timeouts) and autowire it by its own interface
- How a response decodes back into a typed error, from its body or its status, and what becomes of one that does not decode
- The three ways to override the mapping: `@OnStatus`, `hkj.client.status-error-mappings`, and a custom decoder
- How to retry only the calls that are safe to repeat, by status or by the decoded error, and wait as long as a server's `Retry-After` asks
- How to add a circuit breaker and a timeout to a deferred call
- How to consume Server-Sent Events into a `VStreamPath`
~~~

~~~admonish note title="Before You Start"
This page builds on the Effect Path API. If `Either`, `EitherPath`, `.run()` / `.fold(...)`, or the
"railway" model are new, read [The Effect Path API](../effect/effect_path_overview.md) first: the
rest assumes your code already returns typed-error results. It also uses Spring's declarative HTTP
client: `@HttpExchange`, and `@ImportHttpServices` from Spring Framework 7. hkj-spring needs
**Spring Boot 4.1.0 or later**.
~~~

~~~admonish example title="See Example Code"
A complete, runnable client application that calls the server example lives in the [hkj-spring client-example module](https://github.com/higher-kinded-j/higher-kinded-j/tree/main/hkj-spring/client-example/src/main/java/org/higherkindedj/spring/clientexample).
~~~

## Overview

The [Spring Boot Integration](spring_boot_integration.md) chapter is about the **inbound** edge: a controller returns `Either<DomainError, User>` and the framework encodes it as an HTTP response. `@HkjHttpClient` is the **outbound** inverse. When one service calls another, it decodes that response back into the same typed error, so the error channel survives the network hop.

This completes the loop. Both sides of a service-to-service call now speak the same language: errors are data, visible in the type signature, on the wire and back again.

---

## The Problem

You built a service that speaks typed errors. Now a second service calls it. With a plain Spring HTTP client, B's carefully typed `Left(UserNotFoundError)` arrives as an exception, and A is back to reading status codes:

<!-- verify -->
```java
// Service A, calling service B with a raw RestClient
Either<DomainError, UserDto> getUser(String id) {
    try {
        UserDto user = restClient.get().uri("/users/{id}", id).retrieve().body(UserDto.class);
        return Either.right(user);
    } catch (RestClientResponseException ex) {
        // The typed error is gone. Reconstruct it from the status code.
        if (ex.getStatusCode().value() == 404) return Either.left(new UserNotFoundError(id));
        if (ex.getStatusCode().value() == 409) return Either.left(new ConflictError(id));
        throw ex; // ...and hope you covered every case
    }
}
```

The typed error channel that the whole library is built around stops at the boundary. Every caller re-derives the same error from the same status code, by hand, forever.

---

## The Solution

Declare a single interface. Annotate it with `@HkjHttpClient` alongside the standard Spring `@HttpExchange` declarative-client annotations, and return an Effect Path:

<!-- verify -->
```java
@HttpExchange("/users")
@HkjHttpClient
public interface UserClientApi {

  @GetExchange("/{id}")
  EitherPath<ApiError, UserDto> getUser(@PathVariable String id);

  @PostExchange
  VTaskPath<Either<ApiError, UserDto>> create(@RequestBody UserDto body);
}
```

Here `UserDto` is your own response record and `ApiError` your own error type. The caller then stays on the rails, on the success or failure track rather than a thrown status code:

<!-- verify -->
```java
Profile show(String id) {
    EitherPath<ApiError, UserDto> path = userClientApi.getUser(id);

    // .run() performs the call and yields Either<ApiError, UserDto>;
    // .fold collapses the two arms into one value: Left -> handleError, Right -> renderUser.
    return path.run().fold(this::handleError, this::renderUser);
}
```

---

## The Railway View

`@HkjHttpClient` is a mirror of the server-side return-value handlers. The server **encodes** a typed error into a status code plus a JSON envelope; the client **decodes** it back:

```
   SERVER (hkj-spring)                                 CLIENT (@HkjHttpClient)

   EitherPath<ApiError, UserDto>                       EitherPath<ApiError, UserDto>
        │                                                     ▲
        │  status: @ErrorStatus, resolvers,                   │  ResponseErrorDecoder
        │  or ErrorStatusCodeStrategy                         │  reads the envelope
        │  + {"success":false,"error":…}                      │
        ▼                                                     │
   404  {"success":false,"error":{…}}  ────── HTTP ─────▶  404  {"success":false,"error":{…}}
```

---

## Quickstart

### Step 1: Add the Starter

The client runtime lives in `hkj-spring-boot-starter`, and the code generator in `hkj-spring-boot-client-processor`. A dependency never adds to the processor path, so a starter you already have for the server side brings the runtime but not the generator. Add both:

```gradle
// build.gradle.kts
dependencies {
    implementation("io.github.higher-kinded-j:hkj-spring-boot-starter:LATEST_VERSION")
    annotationProcessor("io.github.higher-kinded-j:hkj-spring-boot-client-processor:LATEST_VERSION")
}
```

In Maven, the processor goes on the compiler plugin's processor path. `<annotationProcessorPaths>` is the whole path, so add the `<path>` to the list you already have, beside `hkj-processor-plugins`, rather than as a second list:

```xml
<!-- maven-compiler-plugin <configuration>: one list, holding every processor -->
<annotationProcessorPaths>
    <path>
        <groupId>io.github.higher-kinded-j</groupId>
        <artifactId>hkj-processor-plugins</artifactId>
        <version>LATEST_VERSION</version>
    </path>
    <path>
        <groupId>io.github.higher-kinded-j</groupId>
        <artifactId>hkj-spring-boot-client-processor</artifactId>
        <version>LATEST_VERSION</version>
    </path>
</annotationProcessorPaths>
```

With the [HKJ build plugin](../tooling/gradle_plugin.md#spring-boot-mode), `spring = true` (Maven: `<spring>true</spring>`) adds both.

### Step 2: Declare and Configure

Annotate the interface (as above), then set the base URL and timeouts in configuration. The group name defaults to the decapitalised interface name (`userClientApi`), or set it explicitly with `@HkjHttpClient(group = "...")`:

```yaml
spring:
  http:
    serviceclient:
      userClientApi:
        base-url: http://users.internal
        connect-timeout: 2s
        read-timeout: 2s
```

That is all the wiring. The generated `…ClientConfiguration` (see [What Gets Generated](#what-gets-generated)) declares the `@ImportHttpServices` group and is component-scanned along with the rest of your application, because it sits in the same package as your interface. Only if your client interfaces live outside your `@SpringBootApplication`'s scanned packages do you add an explicit `@ImportHttpServices(basePackages = "...")`.

### Step 3: Inject by Interface

<!-- verify -->
```java
@Service
public class UserProfiles {

  // The generated UserClientApiClient is the only implementation, so it injects by interface.
  private final UserClientApi userClientApi;

  UserProfiles(UserClientApi userClientApi) {
    this.userClientApi = userClientApi;
  }

  EitherPath<ApiError, UserDto> lookup(String id) {
    return userClientApi.getUser(id);
  }
}
```

That is the whole happy path: annotate, configure, autowire.

---

## What Gets Generated

For an interface `UserClientApi`, the annotation processor generates three siblings in the same package:

~~~admonish note title="Generated artifacts"
- **`UserClientApiHttpExchange`** : a native Spring `@HttpExchange` interface with the same methods, the return type unwrapped to `ResponseEntity<T>` (where `T` is the success type of your Path), and every mapping annotation copied through. This is the piece Spring proxies.
- **`UserClientApiClient`** : implements `UserClientApi`, calling the proxied native interface and folding each outcome into the declared Path (a 2xx body to the success arm, a `RestClientResponseException` to a decoded typed error).
- **`UserClientApiClientConfiguration`** : a `@Configuration` that registers the native interface as an `@ImportHttpServices` group and exposes the client as a bean.
~~~

Every supported return type maps to the same native method shape, `ResponseEntity<T>`, where `T` is the Path's success type. The one exception is `Unit`, which says the endpoint sends no body:

| Your method returns | Generated native method |
|---|---|
| `EitherPath<E, T>` | `ResponseEntity<T>` |
| `VTaskPath<Either<E, T>>` | `ResponseEntity<T>` |
| `MaybePath<T>` | `ResponseEntity<T>` |
| `EitherPath<E, Maybe<T>>` or `VTaskPath<Either<E, Maybe<T>>>` | `ResponseEntity<T>` |
| `EitherPath<E, Unit>`, `VTaskPath<Either<E, Unit>>` or `MaybePath<Unit>` | `ResponseEntity<Void>` |
| `EitherPath<E, Maybe<Unit>>` or `VTaskPath<Either<E, Maybe<Unit>>>` | `ResponseEntity<Void>` |

You never reference the generated names. You autowire your own interface. Nor can a class HKJ did not generate take one, bar a hand-written class added after the client, as [Incremental compilation](../tooling/manual_setup.md#incremental-compilation) says. Where such a class already has one of the names, the processor writes none of the client's files and reports `has the name of a class no HKJ generator wrote`. That class may be compiled beside the client, a dependency's, or a hand-written class Gradle's incremental build did not recompile. Rename that class, or rename the client.

The generated files restate each method the client declares or inherits: the facade, `UserClientApiClient`, implements it, and the native interface, `UserClientApiHttpExchange`, declares it again. Your own `@SuppressWarnings` cannot reach them. So where a method is deprecated, or its signature names a deprecated type, each generated declaration that would draw the warning suppresses `deprecation`, or `removal`, itself. The facade's method overrides the deprecated method and names its types, so it suppresses both; the native method carries the method's copied `@Deprecated`, and suppresses only the types it names. A deprecated error type is suppressed on the facade's decoder field and constructor as well, and a deprecated `@OnStatus` error type on the constructor. A deprecated bound of a generic client's type parameter is suppressed on the facade and the native interface. A deprecated client, or one nested in a deprecated class, is suppressed on the facade and its configuration class. A type-use annotation deprecated by a javadoc `@deprecated` tag alone is left off the restated types, as one marked `@Deprecated` is.

The shape of a signature is restated as your interface writes it, with what it draws suppressed:

| Your interface has | The generated files |
|---|---|
| A varargs parameter | Restate it as varargs |
| One method from two bases, one varargs and one taking an array | Take varargs, which accepts an array too |
| A raw type, in a signature, a bound or an error type | Suppress `rawtypes` on each declaration that writes it out |
| A varargs parameter of a type javac does not reify, such as `List<String>...` | Suppress `unchecked`, for the heap pollution javac reports there |
| A method that differs in varargs from one the facade overrides | Suppress `overrides` on the facade class, the only place javac reads it for an interface's method |

A client that redeclares a base's method with or without `...` draws that `overrides` warning in its own source, so suppress it on your interface, not on the method. javac reports the rest where your own source writes them. So the client builds under `-Werror` wherever that source does.

---

## Choosing a Return Type

Each method picks how the call is run and what shape the result takes. (`Right`/`Left` are the success and typed-error arms of `Either`; `Just`/`Nothing` are present/absent for `Maybe`.)

| Return type | Evaluation | 2xx | non-2xx | Use when |
|---|---|---|---|---|
| `EitherPath<E, T>` | Eager, blocks the calling thread | `Right(body)` | `Left(decoded error)` | A straightforward request/response call |
| `VTaskPath<Either<E, T>>` | Deferred onto a virtual thread | `Right(body)` | `Left(decoded error)` | You want a circuit breaker or a timeout, or to run the call later |
| `MaybePath<T>` | Eager, blocks the calling thread | `Just(body)` | 404 → `Nothing` | Absence is normal and untyped (a lookup that may miss) |
| `EitherPath<E, Maybe<T>>` or `VTaskPath<Either<E, Maybe<T>>>` | As `EitherPath<E, T>` or `VTaskPath<Either<E, T>>` | `Right(Just(body))`, or `Right(Nothing)` with no body | 404 → `Right(Nothing)`, any other → `Left(decoded error)` | [A lookup that may miss, and may fail with a typed error](#lookups-that-can-fail) |
| `EitherPath<E, Unit>` | Eager, blocks the calling thread | `Right(Unit.INSTANCE)`, body ignored | `Left(decoded error)` | The endpoint sends no body, such as a `DELETE` answered with 204 |
| `VTaskPath<Either<E, Unit>>` | Deferred onto a virtual thread | `Right(Unit.INSTANCE)`, body ignored | `Left(decoded error)` | As above, with a circuit breaker or a timeout |
| `MaybePath<Unit>` | Eager, blocks the calling thread | `Just(Unit.INSTANCE)`, body ignored | 404 → `Nothing` | The endpoint sends no body and may answer 404 |
| `EitherPath<Unit, T>` or `VTaskPath<Either<Unit, T>>` | As `EitherPath<E, T>` or `VTaskPath<Either<E, T>>` | `Right(body)` | `Left(Unit.INSTANCE)`, body ignored | The caller needs to know only that the call failed |

~~~admonish note title="Semantics worth pinning"
- **Empty 2xx body.** A `Right` always holds a value, so `EitherPath` throws an `EmptyResponseBodyException` for an empty body, and `VTaskPath` fails its task with one. The request has been made by then, so exclude that type from retries. `MaybePath`, or a `Maybe` in the `Either`, yields `Nothing`. For an endpoint that sends none, declare `Unit`; the processor refuses `Void`.
- **`MaybePath` only treats 404 as absence.** Other non-2xx statuses propagate as the original exception. `MaybePath` models "might be missing", not "might fail". For both, see [Lookups that can fail](#lookups-that-can-fail).
- **Thread-safety.** The generated client is a stateless singleton, safe for concurrent use; the eager variants block the caller, the deferred `VTaskPath` runs on a virtual thread when the task is run.
~~~

~~~admonish note title="Exception boundary"
Only an HTTP **error response** (`RestClientResponseException`) is folded into the typed error arm. Transport failures (connection refused, timeout) and undecodable bodies are not typed domain errors, so they propagate: synchronously from the eager `EitherPath`/`MaybePath` translators, and as a failed task from the deferred `VTaskPath`/`VStreamPath` translators. An error type can [say what an undecodable body becomes](#undecodable-bodies) instead.

A cancelled call is a stop rather than a failure. A `VTaskPath` method then fails with an `InterruptedException` whose cause is the client's exception, so `handleError` and the other recoveries let it through, as [An interrupt is a stop](../monads/vtask_monad.md#an-interrupt-is-a-stop) describes. A call counts as cancelled when it fails with the thread's interrupt status set, whatever the client threw, or with an exception that reports an interrupt. A `withRetry` copy's interrupted retry counts too, with its `RetryExhaustedException` as the cause. `unsafeRun()` wraps that in a `VTaskExecutionException`; `runSafe()` holds the `InterruptedException` itself. A timeout's `InterruptedIOException` subclass reports no interrupt and stays an ordinary failure.
~~~

### Lookups that can fail {#lookups-that-can-fail}

**The problem:** a lookup can find nothing, and it can fail with a typed error. A `MaybePath` has no typed error, and an `EitherPath<E, T>` gives a user who is not there as a `Left`, beside the real failures.

**The solution:** put a `Maybe` in the success type:

<!-- verify -->
```java
@GetExchange("/{id}")
EitherPath<ApiError, Maybe<UserDto>> findUser(@PathVariable String id);
```

| The response | The call gives |
|---|---|
| 2xx with a body | `Right(Just(body))` |
| 2xx with no body | `Right(Nothing)` |
| 404 | `Right(Nothing)`, and the body is not decoded |
| Any other error response | `Left(decoded error)` |

`VTaskPath<Either<ApiError, Maybe<UserDto>>>` gives the same outcomes once its task runs. A `Maybe<Unit>` asks only whether something is there: any 2xx gives `Right(Just(Unit.INSTANCE))`, whatever the body.

- **An `@OnStatus(404)` on the method wins.** A 404 is then a `Left` of the type it names, and only a 2xx with no body gives `Nothing`.
- **No other mapping of 404 does.** One in `hkj.client.status-error-mappings`, or a variant's `@ErrorStatus(404)`, says nothing about this method, so its 404 still gives `Nothing`.
- **Changing a method's `T` to `Maybe<T>` changes its 404.** What was a `Left` becomes `Nothing`, even where a variant of the error type declares 404. Code that handles the missing case in the `Left` has to move it, or the method keeps it with an `@OnStatus(404)`.
- **Name the type the `Maybe` holds.** The processor refuses a raw `Maybe` and a `Maybe<?>`, as neither says what to read the body as.

---

## Decoding Errors {#decoding-errors}

The default decoder reads the server's `{"success":false,"error":…}` envelope and binds the `error` node to your method's declared error type. It binds a body with no `error` node whole.

A `Unit` error type reads no body. Every error response decodes to `Unit.INSTANCE`, whatever its body, just as a `Unit` success ignores its body. Declare it where the caller needs to know only that the call failed. The processor refuses `Void` as a method's error type, and as an `@OnStatus` error type, because no `Left` can hold one; `Unit` is the type to declare.

A **concrete** error type binds with no extra annotations. For a **sealed** `DomainError` hierarchy, something has to pick the subtype. The body can name it, with Jackson polymorphic type information on the hierarchy:

<!-- verify -->
```java
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = UserNotFoundError.class, name = "not-found"),
    @JsonSubTypes.Type(value = ConflictError.class, name = "conflict"),
    @JsonSubTypes.Type(value = ValidationError.class, name = "validation")
})
public sealed interface DomainError
    permits UserNotFoundError, ConflictError, ValidationError { }
```

~~~admonish warning title="Use a closed discriminator"
The error body comes from another service, so it is not fully trusted, and the discriminator
decides which class Jackson instantiates. With `Id.NAME` (above) the discriminator is a **logical
name** you registered, e.g. `{"type":"not-found"}`: Jackson resolves it against your `@JsonSubTypes`
list, so a response can only select one of your declared error subtypes. With `Id.CLASS` /
`Id.MINIMAL_CLASS` (or `ObjectMapper` default typing) the discriminator is instead a **fully
qualified class name** on the wire, e.g. `{"@class":"com.evil.Gadget"}`, which Jackson loads and
constructs: a malicious server could then have you instantiate any class on your classpath, the
classic Jackson deserialisation-gadget vector. Always use `Id.NAME` with explicit `@JsonSubTypes`
here; never `Id.CLASS`/`Id.MINIMAL_CLASS` or default typing.
~~~

The JSON body rarely says which HTTP status it came with. An error record that needs it asks Jackson for it, with `@JacksonInject(ClientErrorResponse.STATUS) int status`, and the default decoder supplies it. The component can be an `int`, an `Integer`, a `long` or an `HttpStatusCode`.

Two settings of the annotation matter:

- **`useInput = OptBoolean.FALSE` where the body has a `status` of its own.** The response's status is used either way. Jackson still reads the body's property, though, so one that is not a number, as in `{"status":"error"}`, fails the decode. With this setting Jackson does not read it.
- **`optional = OptBoolean.TRUE` where anything but the client reads the record.** Only the client's decoder supplies the status, so any other mapper, such as a test's or a cache's, fails for want of it. With this setting that mapper reads the status from the JSON the record wrote. Type the component `Integer`, which is null where the JSON has none.

### Asking for the `Retry-After` {#asking-for-the-retry-after}

**The problem:** a 429 or a 503 can say how long to wait in its `Retry-After` header, and its JSON body rarely repeats it. The decoded error then has no wait to give a retry, or to show a user.

**The solution:** the error record asks for it, as it asks for the status. Let the record implement `RetryAfterHint` too, and a retry can read it:

<!-- verify -->
```java
record Busy(
    String message,
    @JacksonInject(ClientErrorResponse.RETRY_AFTER) @Nullable Duration retryAfter)
    implements RetryAfterHint {

  @Override
  public Optional<Duration> retryAfterHint() {
    return Optional.ofNullable(retryAfter);
  }
}
```

The component is a `Duration` or an `Optional<Duration>`. Any other type fails the decode of every response, with the header or without it, so your first test shows the mistake. The two differ where the response has no header:

| The response | A `Duration` is | An `Optional<Duration>` holds |
|---|---|---|
| Has the header | The header's wait | The header's wait |
| Has no header | null | Nothing |
| Has no header, but a body property with the component's name | The body's value | Nothing |

- **The wait is worked out once, as the error is decoded.** A header can hold a date. The component is then the time that was left at that moment, and it does not count down.
- **`useInput` and `optional` do here what they do for the status.** A body property that is not a duration, as in `{"retryAfter":"soon"}`, fails the decode unless `useInput` is `FALSE`. Put `optional` on a `Duration`: an `Optional<Duration>` is null where another mapper finds no value.
- **An error type shared with the server is better left alone.** To ask, it would need Jackson's annotation and the client module. Copy the wait in a [custom decoder](#3-wholesale-a-custom-decoder-bean) instead.

Without type information, the response's status can pick the subtype, as the next section shows.

### When the status picks the variant {#status-picks-the-variant}

**The problem:** the server declares each error's status once, with [`@ErrorStatus`](spring_boot_integration.md#error-status-mapping) on the variant. A client that shares the type would have to say every status again, in an `@OnStatus`, and the two copies drift apart.

**The solution:** nothing more than the shared type. Where Jackson cannot read the declared type itself, the default decoder reads `@ErrorStatus` too:

<!-- verify -->
```java
public sealed interface AccountError {

  @ErrorStatus(409)
  record EmailTaken(String email) implements AccountError {}

  @ErrorStatus(404)
  record NoSuchAccount(String id) implements AccountError {}
}

@HttpExchange("/accounts")
@HkjHttpClient
interface AccountClientApi {

  @GetExchange("/{id}")
  EitherPath<AccountError, UserDto> account(@PathVariable String id);
}
```

A 404 from `account` decodes into `NoSuchAccount`, and a 409 into `EmailTaken`. A 500, which no variant declares, decodes into `AccountError` itself. Jackson cannot build an interface, so that call throws `ResponseErrorDecodeException`, or asks the type's [`@OnUndecodable`](#undecodable-bodies) method.

A few rules decide which variant a status picks:

- **The client finds the status the server finds.** It looks on the variant, then its interfaces, then its superclass, and through meta-annotations.
- **One variant per status.** Where two variants declare the same one, or inherit it from one annotation on a sealed sub-interface, the status decodes into the declared type. Name a variant with [`@OnStatus`](#1-per-method-onstatus), or add type information.
- **A `non-sealed` abstract variant is never picked**, since Jackson cannot build it. It still declares its status, so a record with the same one shares it.
- **A variant that implements `HttpStatusCarrier` is left out.** The server reads its status from the value, not from the annotation. Use `@OnStatus` for it.
- **A body that Jackson can read is left to Jackson.** That is so where the declared type carries type information, has a deserialiser of its own, or is a concrete class.

### When a body cannot be decoded {#undecodable-bodies}

**The problem:** an error response does not always come from the service you called. Spring Security refuses a token with a 401 and no body, and a load balancer answers a 502 with an HTML page. Spring Boot answers an unknown route with JSON of its own, whose `error` is a string such as `"Not Found"`. None of these binds to your error type, so the call throws `ResponseErrorDecodeException` where you expect a `Left`.

**The solution:** let the error type say what such a response becomes, in a static method marked `@OnUndecodable`:

<!-- verify -->
```java
@JsonTypeInfo(
    use = JsonTypeInfo.Id.NAME,
    property = "type",
    visible = true,
    defaultImpl = AppError.Other.class)
@JsonSubTypes(@JsonSubTypes.Type(value = AppError.NotFound.class, name = "NotFound"))
public sealed interface AppError {

  record NotFound(@JacksonInject(ClientErrorResponse.STATUS) int status, String message)
      implements AppError {}

  record Other(@JacksonInject(ClientErrorResponse.STATUS) int status, String type, String message)
      implements AppError {}

  record Unread(int status) implements AppError {}

  @OnUndecodable
  static Maybe<AppError> unread(ClientErrorResponse response) {
    return response.status().is4xxClientError()
        ? Maybe.just(new Unread(response.statusValue()))
        : Maybe.nothing();   // throws, as without the method
  }
}
```

The type information is the discriminator from [Decoding Errors](#decoding-errors), with two additions. `defaultImpl` names the record for a type this client does not know, and `visible = true` lets that record keep the type's name. `Unread` is not registered, because it never comes over the wire.

For each method whose error type is `AppError`, the generated client asks `unread` about a body that does not decode, and about no other:

| Response | Without the method | With it |
|---|---|---|
| 404, `{"error":{"type":"NotFound",…}}` | `Left(NotFound(404, "…"))` | the same: the body decodes |
| 410, `{"error":{"type":"Archived",…}}`, a type this client does not know | `Left(Other(410, "Archived", "…"))` | the same: `defaultImpl` takes it |
| 401, no body | throws `ResponseErrorDecodeException` | `Left(Unread(401))` |
| 404, Spring Boot's own error body | throws `ResponseErrorDecodeException` | `Left(Unread(404))` |
| 502, an HTML page | throws `ResponseErrorDecodeException` | the same: the method declines it |

A few rules shape the method:

- **It returns the error type, or a `Maybe` of it.** `Nothing` throws the exception the decoder threw, its `Retry-After` included. Return `AppError` itself where every such response should be a `Left`.
- **It takes one `ClientErrorResponse`.** That holds the status, the headers and the raw body.
- **It belongs on the error type the client's method declares.** One on a supertype, on a subtype, or on the class an [`@OnStatus`](#1-per-method-onstatus) names, is not asked.
- **It is asked only where the body does not bind.** A gateway's `{"message":"…"}` usually binds, to a record or to a type with a `defaultImpl`, with nulls for what it lacks. That is a `Left`, even on a 502. A stricter type, with a `@JsonProperty(required = true)` component that body lacks, does not bind it, so the method is asked.
- **An unreadable 429 is a 4xx too.** As a `Left` it no longer tells a path's own retry how long to wait. Return `Nothing` for it, with a policy given `delayFrom(RetryAfterHint::read)`, or copy `response.retryAfter()` into the error and read it with the typed `withRetry(retryOn, delayHint, policy)`. [`HkjHttpClients.withRetry`](#retrying-what-is-safe-to-repeat) reads the header from the response itself, so it waits either way.
- **The processor refuses any other shape.** It reports the method where it is declared, in a module with no client too, and names each rule it breaks. It also refuses a second marked method, and one that `is not visible to the generated client`.
- **It can hide a mistake in the type's own annotations.** A sealed type with no `@JsonTypeInfo` decodes only a status that [picks a variant](#status-picks-the-variant), so the method answers for every other error. Test that each error the service sends still decodes.

To see why a body did not decode, let the method take the decoder's exception after the response. Its cause is what Jackson reported:

<!-- verify -->
```java
public sealed interface AppError {

  record Unread(int status, String why) implements AppError {}

  @OnUndecodable
  static Maybe<AppError> unread(ClientErrorResponse response, ResponseErrorDecodeException why) {
    return response.status().is4xxClientError()
        ? Maybe.just(new Unread(response.statusValue(), String.valueOf(why.getCause())))
        : Maybe.nothing();
  }
}
```

~~~admonish warning title="A Left never opens a circuit breaker"
A `CircuitBreaker` counts a call that returned a value as a success, a `Left` included, as [A Breaker on a Path](../resilience/circuit_breaker.md#path-native-circuit-breakers) says. If every 502 page became a `Left`, an outage would never open the circuit, and one that answered an open circuit's trial call would help to close it. Return `Nothing` for a response that stands for an outage, as `unread` does for a 5xx. An empty 401 is the opposite case: the server has decided, so a `Left` is right.
~~~

### Overriding the status → error mapping

There are three ways to override how a status maps to an error type. They apply **in precedence order: a per-method `@OnStatus` beats the global `hkj.client.status-error-mappings`. That beats a variant's own [`@ErrorStatus`](#status-picks-the-variant), which beats the method's declared type.**

A method that returns a [`Maybe` inside an `Either`](#lookups-that-can-fail) decodes a 404 only under its own `@OnStatus(404)`.

The first two choose the type a body decodes into, so an empty 401 still throws under an `@OnStatus` for 401. An [`@OnUndecodable`](#undecodable-bodies) method on the error type the client's method declares covers it, with an `@OnStatus` or without.

| You want | Use |
|---|---|
| One endpoint's 404 as its own subtype | `@OnStatus` on that method |
| The same subtype for a status in every client | `hkj.client.status-error-mappings` |
| A `Left` for the odd response that does not decode, such as an empty 401 | `@OnUndecodable` on the error type |
| Typed errors from a server whose errors never fit your type | A custom decoder |

#### 1. Per method: `@OnStatus`

**The problem:** a single endpoint returns different error subtypes for different statuses.

**The solution:** annotate the method. Each `error()` must be assignable to the method's error type (the processor checks this at compile time):

<!-- verify -->
```java
@GetExchange("/{id}")
@OnStatus(value = 404, error = UserNotFoundError.class)
@OnStatus(value = 409, error = ConflictError.class)
EitherPath<DomainError, UserDto> getUser(@PathVariable String id);
```

An `@OnStatus` on a method your client inherits from a base interface applies as well, whether the base is compiled alongside the client or comes from a dependency jar. A problem with an inherited override is reported on your client interface, naming the method and the interface it came from.

The processor also checks the status itself, since one that no error response has would leave the override unused:

| The status | The processor |
|---|---|
| Outside 100 to 999, such as `4004` for `404` | Refuses it: `@OnStatus(4004) can never match` |
| 100 to 399, or 600 to 999 | Warns. Spring's `RestClient` treats only 400 to 599 as errors, so the override has no effect unless your application adds its own status handler |
| 400 to 599 | Accepts it |

javac refuses a repeated `@OnStatus` whose status is a constant another annotation processor writes, saying `expression not allowed as annotation value`. It also reports the constant missing, though that processor ran. Write the repeats inside `@OnStatuses({...})` instead, which javac accepts.

#### 2. Global: `hkj.client.status-error-mappings`

**The problem:** the same status maps to the same error type across every client, and repeating `@OnStatus` everywhere is noise.

**The solution:** the client-side analogue of the server's `hkj.web.error-status-mappings`. Map a status to an error type once:

```yaml
hkj:
  client:
    status-error-mappings:
      404: com.example.UserNotFoundError
      429: com.example.RateLimitError
```

For each method, a configured status whose type is **assignable** to that method's declared error type decodes into the subtype; a non-assignable or unmapped status decodes as it would with no mapping. A mapping of 404 does not reach a [lookup that can fail](#lookups-that-can-fail). An unresolvable class name, `java.lang.Void` or a primitive such as `int` fails fast at startup.

A key follows the same rule as an [`@OnStatus`](#1-per-method-onstatus) status. One outside 100 to 999 fails the context, with a message naming the key, and one from 100 to 399 or from 600 to 999 is logged as a warning.

#### 3. Wholesale: a custom decoder bean

**The problem:** you call a non-HKJ server that does not emit the envelope.

**The solution:** supply a `ResponseErrorDecoder` (or replace the `ResponseErrorDecoderFactory` bean) that maps the status and body to your error type however you like. A factory of your own takes over the global mappings and `@ErrorStatus` as well: the default one is what reads them. Without a custom decoder, a body that does not bind raises `ResponseErrorDecodeException`, unless the error type is `Unit` or its [`@OnUndecodable`](#undecodable-bodies) method gives an error for it. A custom decoder that throws for a body it cannot read keeps the `Retry-After` by building the exception from the response, `new ResponseErrorDecodeException(response, cause)`.

---

## Retrying What Is Safe to Repeat {#retrying-what-is-safe-to-repeat}

A retry sends a request again. That is safe for a GET and wrong for a POST: the first attempt can create an order and still time out on the way back, and the second creates another. `HkjHttpClients.withRetry` gives a copy of a generated client that repeats only the methods that are safe to repeat, and sends every other method once:

<!-- verify -->
```java
UserClientApi users =
    HkjHttpClients.withRetry(
        userClientApi,
        response -> response.statusValue() == 429 || response.statusValue() == 503,
        RetryPolicy.exponentialBackoffWithJitter(3, Duration.ofMillis(100))
            .retryIf(HkjHttpClients::isTransportFailure)  // a dropped connection, say
            .delayFrom(RetryAfterHint::read)              // as long as the server asks
            .withMaxDelay(Duration.ofSeconds(30)));       // but never more than 30 seconds

EitherPath<ApiError, UserDto> user = users.getUser("42");           // a GET: may be repeated
VTaskPath<Either<ApiError, UserDto>> created = users.create(body);  // a POST: sent once
```

One client then serves both kinds of call, and the client you autowired is left as it is. The processor decides which methods the copy repeats, from the HTTP method Spring sends each one with. It reads that from the method's `@GetExchange`, `@HttpExchange(method = ...)` or the like, or from the type-level `@HttpExchange` where the method's own annotation names none. Following RFC 9110's idempotent methods, the copy treats each method so:

| The method | The copy |
|---|---|
| Sends `GET`, `HEAD`, `OPTIONS`, `TRACE`, `PUT` or `DELETE` | Repeats it |
| Sends `POST`, `PATCH`, or any other | Sends it once, unless [it was never sent](#repeating-a-call-never-sent) and you ask for that |
| Names no HTTP method, at either level | Sends it once |
| Takes Spring's `HttpMethod` as a parameter, or an `Optional` of one, which picks the method on each call | Sends it once |
| Carries an annotation of your own that declares an attribute for the HTTP method | Sends it once, as only Spring can read that attribute |
| Has its HTTP method changed on each call by your own `HttpServiceArgumentResolver` or `HttpRequestValues.Processor` | Goes by its annotation, as the processor cannot see the change. Mark it `@Idempotent(false)` |
| Carries `@Idempotent` | Repeats it, whatever its HTTP method |
| Carries `@Idempotent(false)` | Sends it once, whatever its HTTP method |

`@Idempotent` corrects a method whose HTTP method gives the wrong answer:

<!-- verify -->
```java
@HttpExchange("/users")
@HkjHttpClient
interface UserSearchApi {

  @PostExchange("/search")        // a query too large for a GET: safe to repeat
  @Idempotent
  EitherPath<ApiError, UserDto> search(@RequestBody UserDto example);

  @PutExchange("/{id}/visits")    // counts a visit on every call: not safe to repeat
  @Idempotent(false)
  EitherPath<ApiError, Unit> visit(@PathVariable String id);
}
```

The copy repeats the exchange, not the path the method returns. What it repeats, and what the call gives once the attempts run out, depends on how an attempt failed:

| An attempt | The copy repeats it when | Once the attempts run out, the call gives |
|---|---|---|
| Answers with an error response, such as a 503 | `retryOn` selects it, whatever the policy's predicate says, unless it reports an interrupt | The last response, decoded as the client decodes any, into a `Left`, say |
| Throws, such as a dropped connection | The policy's predicate selects it, unless the failure reports an interrupt | `RetryExhaustedException`, whose cause is the last failure |
| Answers with a success that has no body | Never | What the client gives without the copy |

A `retryOn` predicate reads the raw response before the body is decoded. So it selects a 503 whether the body is your error type, a gateway's JSON or a proxy's HTML page. A policy given `delayFrom(RetryAfterHint::read)` waits as a selected response's `Retry-After` asks, capped by its `maxDelay`. The policy's own predicate decides every failure the exchange throws, and with no `retryIf` it selects every one, a success body that is not valid JSON included. `HkjHttpClients::isTransportFailure` selects a failure to reach the server or to read its answer, and passes over that body. A failure to decode an error response's body is thrown as it would be without the copy, and is not itself a reason to repeat. A failure that reports an interrupt is never repeated, since some clients clear the interrupt status as they report one.

- **Make the copy once, where it is used.** It is as thread-safe as the client, and cheap to make. A second bean of the client's type makes every injection of that type ambiguous, unless you qualify it.
- **An `EitherPath` or `MaybePath` method waits on the calling thread.** Cap the wait with `withMaxDelay`, or a server's `Retry-After` can hold a request thread for the policy's whole maximum, five minutes by default.
- **A thrown failure comes back wrapped once the attempts run out.** Catch `RetryExhaustedException`, not the failure inside it, which its `getCause()` gives.
- **Each attempt sends the same arguments.** A body that can be read only once, such as an `InputStreamResource`, cannot be sent again, so mark its method `@Idempotent(false)`.
- **The copy's retry sits inside the path's own combinators.** A `withCircuitBreaker` on the result counts a call once its attempts run out, and a `timeout` stops them all.
- **A `withRetry` on a copy's `VTaskPath` multiplies the attempts.** Three attempts of three each send up to nine requests.
- **The callbacks run on the thread that runs the exchange.** That is `retryOn` and the policy's predicate, listener and hint, so make them safe to run on many threads at once.

`withRetry` copies only a client the processor generated, and gives back anything else as it is:

| You give `withRetry` | It gives back |
|---|---|
| The generated client | A copy that repeats what is safe to repeat |
| A mock of the client's interface, or a fake | The double, so a test can hand it to code that makes the copy |
| A hand-written decorator, or a proxy such as an aspect's | The client, with no retry. Give `withRetry` the generated client, then decorate the copy |
| A proxy for a `@Lazy` injection point | The proxy, with no retry. Inject an `ObjectProvider` of the client instead, and make the copy from its `getObject()` on first use |
| A client generated by 0.6.0 or earlier, as in a library's jar | The client, with no retry. Compile it again with this release's processor |

### Retrying by the Decoded Error {#retrying-by-the-decoded-error}

A status is a weaker rule than the one an error type may already hold. A 503 whose body says a payment was declined is repeated for nothing, and a 429 the rule forgot is not repeated at all. Where the error type says which of its errors are transient, give `withRetry` a `RetryOn` in place of the predicate:

<!-- verify -->
```java
PayApi payments =
    HkjHttpClients.withRetry(
        payApi,
        RetryOn.error(PaymentError.class, PaymentError::isTransient)
            .otherwise(response -> response.statusValue() == 503),
        policy);
```

The error rule reads every error of its type, one of a subtype included, whichever method gives it. The `otherwise` rule reads the raw response, and is asked only where there is no such error to read:

| The error response | The copy repeats it when |
|---|---|
| Decodes into a `PaymentError` | The error rule selects the error, whatever the status |
| Does not decode, such as a proxy's HTML page | The `otherwise` rule selects it. With no `otherwise`, never |
| Does not decode, but the type has an [`@OnUndecodable`](#undecodable-bodies) method | The error rule selects the error that method gives |
| Answers a method that declares another error type, or a `MaybePath` | The `otherwise` rule selects it. With no `otherwise`, never |
| Is a 404 that means `Nothing` to a [lookup that can fail](#lookups-that-can-fail) | The `otherwise` rule selects it. With no `otherwise`, never |

- **Allow for null components in the error rule.** JSON of another shape can bind to a record, with nulls for what it lacks, and the rule then reads that record.
- **What a rule throws reaches the caller, after one request.** That is so for the error rule and for the `otherwise` rule.
- **Each error response is decoded once.** The call gives the error that the last one decoded into.

### Repeating a POST that was never sent {#repeating-a-call-never-sent}

Some failures show that no server read the request, such as a refused connection. After one, a POST is as safe to send again as a GET. Give `withRetry` a fourth argument, `unsentPolicy`, to repeat a call that is not safe to repeat after those failures alone:

<!-- verify -->
```java
UserClientApi users =
    HkjHttpClients.withRetry(
        userClientApi,
        response -> response.statusValue() == 503,
        RetryPolicy.fixed(3, Duration.ofMillis(100)),   // the GET
        RetryPolicy.fixed(3, Duration.ofMillis(100)));  // the POST, when it was never sent

VTaskPath<Either<ApiError, UserDto>> created = users.create(body);
```

| A POST's attempt | The copy |
|---|---|
| Is refused a connection, or cannot resolve the host | Repeats it |
| Times out as it connects | Repeats it, except with Jetty or Spring's simple request factory |
| Gets no pooled connection in time | Repeats it, except with Jetty |
| Fails in any other way, such as a read timeout | Sends it once |
| Answers with an error response | Sends it once, whatever `retryOn` selects |

The exceptions are failures the client reports just as it reports a read timeout, so the copy cannot tell that the request never left.

~~~admonish warning title="One call must send one request"
Anything that sends a second request inside one call can hide that a server read the first. The first server takes the order and redirects, the second refuses the connection, and the failure looks like that of an order never sent. The copy then sends the order again. Before you pass an `unsentPolicy`:

- **Turn redirects off.** Set `spring.http.clients.redirects=dont-follow`, since Spring Boot's clients follow them by default.
- **Turn off HttpClient 5's own retries.** Build it with `disableAutomaticRetries()`, or it sends a POST again by itself after a 503.
- **Add no interceptor that sends again.** One that refreshes a token and repeats the request is an example.
~~~

- **`unsentPolicy`'s own predicate can narrow this, never widen it.** A `retryIf` that selects every failure still leaves a read timeout alone.
- **A method that is safe to repeat goes by `retryOn` and `policy` alone.** The `unsentPolicy` is never asked about it, and `retryOn` can be a [`RetryOn`](#retrying-by-the-decoded-error) here too.
- **`@Idempotent(false)` always means once.** Mark a POST with it when its body can be read only once, as a client can open the body before it connects.

---

## Resilience with `VTaskPath`

Because the `VTaskPath` variant defers the call onto a virtual thread, the standard resilience combinators compose directly on the result. A POST is not safe to repeat, so this one gets a breaker and a timeout, and no retry:

<!-- verify -->
```java
Either<ApiError, UserDto> result =
    userClientApi.create(body)                 // VTaskPath<Either<ApiError, UserDto>>
        .withCircuitBreaker(breaker)
        .timeout(Duration.ofSeconds(2))
        .unsafeRun();
```

A copy from [`withRetry`](#retrying-what-is-safe-to-repeat) whose policy is given `delayFrom(RetryAfterHint::read)` waits as any response it repeats asks, whatever its body. Write a retry around one call yourself only where the copy's does not fit, such as one with a breaker inside it, and only around a call that is safe to repeat. Give its policy `HkjHttpClients::retryAfter`, which reads a thrown failure and a decoded error alike:

<!-- verify -->
```java
RetryPolicy asTheServerAsks = policy.delayFrom(HkjHttpClients::retryAfter);

MaybePath<UserDto> found =
    Retry.execute(asTheServerAsks, () -> directoryApi.find("42"));

EitherPath<Busy, UserDto> looked =
    EitherPath.withRetry(() -> directoryApi.look("42"), _ -> true, asTheServerAsks);
```

Your retry sees a response after the client has read it. So where the wait is depends on how the response reaches you:

| The error response | Reaches your retry as | `HkjHttpClients::retryAfter` reads |
|---|---|---|
| To a `MaybePath` method, except a 404, or as a [stream](#streaming-with-vstreampath) opens | Spring's own exception | Its `Retry-After`, where `RetryAfterHint::read` finds no wait |
| With a body that cannot be decoded | `ResponseErrorDecodeException` | Its `Retry-After` |
| Decoded into an error that [asks for the `Retry-After`](#asking-for-the-retry-after) | A `Left` | The wait it was given |
| Decoded into any other error | A `Left` | The wait its own `RetryAfterHint` gives; with none, the backoff decides |

The function works a date out when the retry asks. A decoded error, and a `ResponseErrorDecodeException`, hold the time that was left when the response was decoded. Around one call, the two are moments apart.

An error can also carry the wait in its body. A server error such as [`MfaThrottledError(int retryAfterSeconds)`](spring_boot_integration.md#response-header-injection) sends it there, beside the header. The typed retry takes any function from the error to its wait, as [A Wait the Typed Error Carries](../resilience/retry.md#a-wait-the-typed-error-carries) shows:

- **An `EitherPath` method's call goes in the static form.** Write `EitherPath.withRetry(() -> call, retryOn, delayHint, policy)`.
- **A `VTaskPath<Either<E, T>>` method's result becomes a `VResultPath` first.** Write `Path.vresult(path.run()).withRetry(retryOn, delayHint, policy)`.

Where the body leaves the wait out and the error type cannot ask for it, a custom decoder copies `ClientErrorResponse.retryAfter()` into the error. For a body that cannot be decoded, an [`@OnUndecodable`](#undecodable-bodies) method can copy it.

~~~admonish info title="Hands-On Learning"
The runnable [end-to-end test](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-spring/client-example/src/test/java/org/higherkindedj/spring/clientexample/UserClientApiEndToEndTest.java) drives the generated client against a `MockRestServiceServer`: a 200 becomes `Right`, a 404 envelope becomes `Left(ApiError)`, and the deferred `create` posts a body and yields `Right` when run. An empty 401 becomes a `Left` too, and a 502 page still throws. The [retry test](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-spring/client-example/src/test/java/org/higherkindedj/spring/clientexample/UserClientApiWithRetryTest.java) gives the same client to `HkjHttpClients.withRetry`, and counts the requests: its GET is repeated after a 503, and its POST is sent once.
~~~

---

## Streaming with `VStreamPath`

A streaming endpoint that the server renders with a `VStreamPath` ([SSE on virtual threads](spring_boot_integration.md#vstreampath-sse-streaming)) is consumed with the runtime translator, which decodes each SSE `data:` frame, ends on `event: complete`, and is deferred and resource-safe:

<!-- verify -->
```java
VStreamPath<Tick> ticks =
    HkjClientExchange.vstream(
        () -> restClient.get().uri("/ticks").retrieve().body(InputStream.class),
        Tick.class,
        jsonMapper);
```

The streaming case is consumed through this translator rather than through a generated `@HttpExchange` method, so wire the source stream yourself.

---

## Generic Clients {#generic-clients}

A shared base interface is the natural home for endpoints that several clients have in common. What the processor generates for a client of a generic base depends on the type arguments the client passes:

| Your client | What the processor generates |
|---|---|
| `UserCrudApi extends CrudApi<ApiError, UserDto, String>` | The client and its bean, as if `UserCrudApi` redeclared each inherited method with `ApiError`, `UserDto` and `String` in place of `E`, `T` and `ID` |
| `AnyUserApi<T> extends CrudApi<ApiError, T, String>` | The client without a bean, as for any generic client |
| `AnyErrorApi<E> extends CrudApi<E, UserDto, String>` | Nothing: it reports `@HkjHttpClient error type cannot be a type variable` |

<!-- verify -->
```java
interface CrudApi<E, T, ID> {

  @GetExchange("/{id}")
  EitherPath<E, T> get(@PathVariable ID id);

  @PostExchange
  EitherPath<E, T> create(@RequestBody T body);
}

@HttpExchange("/users")
@HkjHttpClient
interface UserCrudApi extends CrudApi<ApiError, UserDto, String> {}
```

A client with no type-level `@HttpExchange` of its own takes its base's, as a Spring HTTP interface would, whether the base is generic or not. With several bases, the processor searches each one, and the interfaces it extends, before the next, and stops at the first interface that carries one. An annotation composed from `@HttpExchange` counts as one when it is retained at run time, where Spring reads it. Every such annotation on that interface is copied, so two that differ stop the application at startup, as Spring refuses them. A client with its own uses only its own, as Spring does, so `@HttpExchange("/users")` on the client over `@HttpExchange("/api")` on the base sends to `/users`, not `/api/users`.

The processor writes the generated `…HttpExchange` into the client's package. A base in another package can carry an annotation the client's package cannot write, so the processor checks each annotation it copies from a base: the type-level `@HttpExchange`, a method's and a parameter's. It checks each type a base method's signature names, too.

| The base carries | What the processor does | What to do |
|---|---|---|
| An annotation, or a class or enum it names, that is not public and is in the base's own package | Refuses the client, saying it `is not public` | Redeclare the method on the client, or, for a type-level one, declare `@HttpExchange` there |
| An annotation, read from a jar, naming a type the compile classpath lacks, or leaving to its default a member typed as one, unless that default names enum constants | Refuses the client, saying it `is not on this compilation's classpath` | Add the dependency that declares it, or redeclare as for one that is not public |
| A method, read from a jar, whose error type is a type the compile classpath lacks, or whose success type, a parameter's type or a bound names one at any depth | Refuses the client, saying it `cannot restate` that place, or that the error type `is not on this compilation's classpath` | Add the dependency that declares it: a method redeclared on the client could not name the type either |
| An annotation, read from a jar, written against another version of a type than the classpath has, where javac would not take it as written, such as through a narrowed `Class` bound or `@Target` | Refuses the client, saying how the type `on this compilation's classpath` differs | Build against the version the base was compiled with, or redeclare as for one that is not public |
| An annotation, read from a jar, whose `@Target` names an `ElementType` constant the compiling JDK lacks, as a later JDK may write it | Refuses the client, naming the constant `in its @Target` | Build against a version of it made for this JDK, or redeclare as for one that is not public |
| A deprecated annotation, such as Spring 7's `org.springframework.lang.Nullable` | Copies it, and suppresses `deprecation`, or `removal`, on the generated declaration | Nothing: javac reports the deprecation where the annotation is written |

Each refusal is one error on the client interface, naming the base, the method, if any, and the annotation. In two cases it leaves an annotation off instead of refusing the client:

- **One Spring never reads is left off where it cannot be written.** That is one retained for the compiler alone.
- **A type-use annotation is left off where it cannot be written cleanly.** That includes a deprecated one, on the types the client restates; jspecify's `@Nullable`, public and current, is kept.

The processor refuses a client-written annotation only where it names a type the generated interfaces cannot name, such as one nested privately beside the client.

At type level, a base can carry no `@HttpExchange` the processor can see, but a missing run-time annotation that a class file names, on the base or underneath an annotation it carries. Spring may read one through it, so the processor refuses the client, saying it `cannot tell whether` the client inherits one. Add the dependency that declares it, or declare `@HttpExchange` on the client; a bare one will do where the client needs nothing at type level. The client's own annotations are copied as they stand. If Spring would then read two `@HttpExchange` annotations, it still refuses them at startup.

~~~admonish info title="A client that names what another processor writes"
A client waits for the round that brings a type another processor writes, wherever it or a compiled base names one, its `@HkjHttpClient` and each `@OnStatus` included. If no round does, what the processor does depends on where the type is named:

| Named | What the processor does |
|---|---|
| In your source | Reports that it `generated nothing` for the client, and why, beside javac's error |
| In a compiled base | Refuses the client, saying the type `is not on this compilation's classpath` |

A type named in both places gets both messages.

In Gradle's [incremental build](../tooling/manual_setup.md#incremental-compilation) the processor may refuse the client instead: `cannot generate the client for`.
~~~

Give each generic interface its type arguments where the client extends it. Named raw, as in `extends CrudApi`, a base's methods lose their types, and the processor refuses each one that needs them, saying it `reads this method through the raw type CrudApi`.

The client implements a method once, even when it inherits several declarations. Two bases can each declare `get(String)`, and type arguments can make two methods of one base the same. The processor refuses a method whose declarations it would write differently, as it can follow only one. A different path, binding, override, type or type parameter counts. A `@SuppressWarnings` on the method or a parameter does not, as a base read from a jar has lost it.

A parameter's name counts only where it names the binding: an unnamed `@PathVariable String id` binds `id`. Attribute order does not count. Here the processor reports `which the generated client would write differently: the method's @GetExchange differs`:

<!-- verify:rejects "which the generated client would write differently" -->
```java
interface UserLookup {

  @GetExchange("/lookup/{id}")
  EitherPath<ApiError, UserDto> get(@PathVariable String id);
}

@HttpExchange("/users")
@HkjHttpClient
interface UserDirectoryApi extends CrudApi<ApiError, UserDto, String>, UserLookup {}
```

Redeclare the method on the client as it should be, and the processor generates that one. Two declarations that differ only by an `@Idempotent` that changes whether a [retrying copy](#retrying-what-is-safe-to-repeat) repeats the method are refused too.

A generic `@HkjHttpClient` interface is supported **codegen-only**: the native interface and facade carry the type parameters, but the `@ImportHttpServices`/`@Bean` wiring is skipped, because a generic client cannot be a singleton bean. Instantiate the facade for a concrete type argument yourself, or declare a non-generic `@HkjHttpClient` interface that extends the generic client with concrete type arguments; that interface gets a bean.

The error type must be a concrete class wherever the client gets it from, because the decoder binds it with `E.class`. The processor refuses a client that passes one of its own type variables on as the error type, with `@HkjHttpClient error type cannot be a type variable`:

<!-- verify:rejects "error type cannot be a type variable" -->
```java
@HttpExchange("/users")
@HkjHttpClient
interface AnyErrorApi<E> extends CrudApi<E, UserDto, String> {}
```

~~~admonish warning title="Common Mistakes"
- **The starter without the processor.** The interface compiles, nothing is generated, and startup fails with `required a bean of type 'com.example.UserClientApi' that could not be found`. Add `hkj-spring-boot-client-processor` to the processor path, as [Step 1](#step-1-add-the-starter) shows.
- **A sealed error type with no `@JsonTypeInfo`.** Jackson cannot pick the subtype, so decoding fails, unless [the status picks a variant](#status-picks-the-variant). Add the type info.
- **Client interfaces outside the component scan.** If your `@HkjHttpClient` interfaces are not under your `@SpringBootApplication`'s scanned packages, the generated configuration is not picked up and Spring never creates the proxy. Add `@ImportHttpServices(basePackages = "...")`.
- **Expecting a transport failure to become a `Left`.** Connection-refused and timeout are not domain errors; they propagate. Use the `VTaskPath` variant and `runSafe()` to capture them as the failure arm of `Try<Either<E, T>>`.
- **A base read from a class file needs `-parameters`.** The processor names a bare `@PathVariable` after its parameter. Without the flag it refuses the binding: `cannot name the binding of`. Compile the base with it, write the name, as `@PathVariable("id")`, or redeclare the method. That covers a jar's interface, and a base your [incremental build](../tooling/manual_setup.md#incremental-compilation) did not recompile.
- **Inheriting methods from a precompiled base.** A jar built against 0.4.10 or earlier carries none of its `@OnStatus` overrides, discarded when it was compiled, so its methods ignore them until it is rebuilt. Wherever the base is compiled, a module declaring `@OnStatus` should expose `hkj-spring-boot-client` to the modules that use it (Gradle's `api`): its class files name the annotation, and a module compiling against them without it warns under `-Xlint:all`, which fails a `-Werror` build.
- **An `@OnStatus` error type that is not assignable to the method's error type.** This is a compile error, by design.
~~~

---

~~~admonish info title="Key Takeaways"
* **`@HkjHttpClient` is the client-side inverse of the server handlers.** Server encodes a typed error to a status plus envelope; client decodes it back, preserving the error channel across services.
* **Three return types, one annotation.** `EitherPath` for blocking calls, `VTaskPath<Either>` for deferred calls with resilience, `MaybePath` for untyped absence.
* **Wiring is configuration, not code.** Base URL and timeouts come from `spring.http.serviceclient.<group>.*`; you autowire your own interface.
* **Three levels of error-mapping override.** Per-method `@OnStatus`, global `hkj.client.status-error-mappings`, or a custom decoder, in that precedence.
~~~

~~~admonish tip title="See Also"
- [Spring Boot Integration](spring_boot_integration.md#error-status-mapping) : the inbound side this mirrors, including how the server picks a status
- [The Effect Path API](../effect/effect_path_overview.md) : the railway model, `Either`, and `.run()`/`.fold(...)` that the client results plug into
- [Resilience Patterns](../resilience/ch_intro.md) : `RetryPolicy`, `CircuitBreaker`, and `Bulkhead` used by the `VTaskPath` variant
~~~

---

**Previous:** [OpenAPI Documents](openapi.md)
**Next:** [Migrating to Functional Errors](migrating_to_functional_errors.md)
