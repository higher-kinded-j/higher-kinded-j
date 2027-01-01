# @HkjHttpClient Example Walkthrough

Condensed walkthrough of calling another service and keeping the typed error, from the
`hkj-spring/client-example` module (`.../spring/clientexample/`), a standalone client application
that calls the `hkj-spring/example` server.

---

## Setup

Add the starter (it bundles `spring-boot-restclient`, which binds `spring.http.serviceclient.*` and
applies the base URL; it is not pulled in by `spring-boot-starter-webmvc` alone) and the processor that
generates the clients. A dependency never adds to the processor path, so the starter alone generates
nothing. The HKJ build plugin's `spring = true` (Maven: `<spring>true</spring>`) adds both:

```gradle
dependencies {
    implementation("io.github.higher-kinded-j:hkj-spring-boot-starter:LATEST_VERSION")
    annotationProcessor("io.github.higher-kinded-j:hkj-spring-boot-client-processor:LATEST_VERSION")
}
```

In Maven, `<annotationProcessorPaths>` is the whole processor path, so add the `<path>` to the
existing list, beside `hkj-processor-plugins`:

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

Configure the base URL and timeouts per group. The group name defaults to the decapitalised
interface name:

```yaml
spring:
  http:
    serviceclient:
      userClientApi:
        base-url: http://users.internal
        connect-timeout: 2s
        read-timeout: 2s
```

---

## The Client Interface

A normal Spring `@HttpExchange` interface, annotated `@HkjHttpClient`, returning Effect Paths over
your own DTO and error types:

<!-- verify -->
```java
public record UserDto(String id, String name) {}
public record ApiError(String code, String message) {}   // concrete error: binds with no annotations

@HttpExchange("/users")
@HkjHttpClient
public interface UserClientApi {

    @GetExchange("/{id}")
    EitherPath<ApiError, UserDto> getUser(@PathVariable String id);

    @PostExchange
    VTaskPath<Either<ApiError, UserDto>> create(@RequestBody UserDto body);
}
```

---

## What Gets Generated

Three siblings in the same package (you never name them; you autowire `UserClientApi`):

- `UserClientApiHttpExchange` : native `@HttpExchange` interface, return type unwrapped to
  `ResponseEntity<T>`, mapping annotations copied through. The piece Spring proxies.
- `UserClientApiClient` : implements `UserClientApi`, folding each outcome into the declared Path.
- `UserClientApiClientConfiguration` : `@Configuration` + `@ImportHttpServices` group + the client
  `@Bean`. Component-scanned with your app (same package as the interface).

---

## Using the Client

```java
@Service
public class ProfileService {

    private final UserClientApi users;
    public ProfileService(UserClientApi users) { this.users = users; }   // autowire the interface

    public Profile load(String id) {
        return users.getUser(id)                 // EitherPath<ApiError, UserDto>
            .run()                               // Either<ApiError, UserDto>
            .fold(this::onError, this::toProfile);
    }
}
```

A 2xx becomes `Right(body)`; a 4xx/5xx becomes `Left(decoded)`, decoded from the server's
`{"success":false,"error":…}` envelope into `ApiError`. Transport failures and undecodable bodies
propagate (they are not typed domain errors), an undecodable body unless the error type's
`@OnUndecodable` method gives an error for it, as SKILL.md shows. A cancelled call, one that fails
with the thread's interrupt status set or with an exception that reports an interrupt, fails a
`VTaskPath` with an `InterruptedException` whose cause is the client's exception, so recoveries let
it through; a timeout stays a failure.

---

## Decoding the Error

A concrete `ApiError` binds directly. For a **sealed** hierarchy, add closed polymorphic type info
so Jackson can pick the subtype (never `Id.CLASS`/default typing on untrusted responses):

```java
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = UserNotFoundError.class, name = "not-found"),
    @JsonSubTypes.Type(value = ConflictError.class, name = "conflict")
})
public sealed interface DomainError permits UserNotFoundError, ConflictError {}
```

Without type info, a status decodes into the variant that alone declares it with `@ErrorStatus`, so a
sealed type shared with the server needs nothing more. SKILL.md gives the rules.

Map specific statuses to subtypes, per method (highest precedence):

```java
@GetExchange("/{id}")
@OnStatus(value = 404, error = UserNotFoundError.class)
@OnStatus(value = 409, error = ConflictError.class)
EitherPath<DomainError, UserDto> getUser(@PathVariable String id);
```

…or globally for every client (the analogue of the server's `hkj.web.error-status-mappings`):

```yaml
hkj:
  client:
    status-error-mappings:
      404: com.example.UserNotFoundError
      429: com.example.RateLimitError
```

Precedence: `@OnStatus` (per method) beats the global mapping beats a variant's `@ErrorStatus` beats the
declared type. In either, a status outside 100 to 999 is refused, and one outside 400 to 599 draws a warning.

---

## Resilience (the VTaskPath variant)

`VTaskPath` defers the call onto a virtual thread, so the resilience combinators compose. To retry a client's GETs, and its POSTs only when they were never sent, give it to `HkjHttpClients.withRetry`, as "Resilience, Retry-After, SSE" in the skill's SKILL.md shows. A POST is not safe to repeat, so this one gets a breaker and a timeout:

<!-- verify -->
```java
Either<ApiError, UserDto> result =
    users.create(body)                  // a POST: breaker and timeout, but no retry
        .withCircuitBreaker(breaker)
        .timeout(Duration.ofSeconds(2))
        .unsafeRun();
```

---

## Testing the Client

Drive the generated client against a `MockRestServiceServer` (no Spring context needed):

<!-- verify -->
```java
RestClient.Builder builder = RestClient.builder().baseUrl("http://users.test");
MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
var factory = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(builder.build())).build();
UserClientApiHttpExchange http = factory.createClient(UserClientApiHttpExchange.class);
UserClientApi client = new UserClientApiClient(http, new JsonResponseErrorDecoderFactory(jsonMapper));

server.expect(requestTo("http://users.test/users/1"))
      .andRespond(withSuccess("{\"id\":\"1\",\"name\":\"Ada\"}", MediaType.APPLICATION_JSON));
assertThatEither(client.getUser("1").run()).isRight().hasRight(new UserDto("1", "Ada"));

server.expect(requestTo("http://users.test/users/2"))
      .andRespond(withStatus(HttpStatus.NOT_FOUND)
          .body("{\"success\":false,\"error\":{\"code\":\"NOT_FOUND\",\"message\":\"no user\"}}")
          .contentType(MediaType.APPLICATION_JSON));
assertThatEither(client.getUser("2").run()).isLeft();
```

To prove the **base-url wiring** end to end, a `@SpringBootTest` can point the group's base URL at a
stub server (e.g. a JDK `HttpServer`) via `@DynamicPropertySource` and assert the autowired client
resolves against it (see `UserClientApiBaseUrlTest` in the `hkj-spring/client-example` module).

---

## Key Takeaways

- `@HkjHttpClient` is the outbound inverse of the server handlers: the typed error survives the hop.
- Autowire your own interface; wiring (base URL, timeouts) is configuration via
  `spring.http.serviceclient.<group>.*`.
- Three return types: `EitherPath` (blocking), `VTaskPath<Either>` (deferred + resilience),
  `MaybePath` (404 → `Nothing`).
- Override status → error mapping per method (`@OnStatus`), globally
  (`hkj.client.status-error-mappings`), or per error type (a `ResponseErrorDecoder<E>` bean).
- A sealed error type shared with the server needs no override: a variant's `@ErrorStatus` picks it.
- Otherwise use `Id.NAME` + `@JsonSubTypes` for sealed errors; never `Id.CLASS` / default typing on untrusted
  responses.
