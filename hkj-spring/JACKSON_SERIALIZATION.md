# Jackson Serialisation for Higher-Kinded-J Types

This document explains how higher-kinded-j types (Either, Validated, EitherOrBoth, NonEmptyList and Unit) are serialised to JSON using Jackson.

## Overview

The `hkj-spring-autoconfigure` module provides custom Jackson serialisers and deserialisers for:
- `Either<L, R>` - Sum type for error handling
- `Validated<E, A>` - Validation with error accumulation
- `EitherOrBoth<W, A>` - Inclusive-or (success that may carry warnings)
- `NonEmptyList<A>` - Non-empty list (serialised as a plain JSON array)
- `Unit` - The value that carries no information (serialised as JSON `null`)

These serialisers are **automatically registered** when using Spring Boot auto-configuration. The shapes below are fixed — there are no format-toggle properties. `Maybe` and `Try` have **no** Jackson support: return them at the top level (where the return-value handlers apply) rather than nesting them in DTOs.

## JSON Format

### Either Serialisation

**Either.Right (success):**
```json
{
  "isRight": true,
  "right": <value>
}
```

**Either.Left (error):**
```json
{
  "isRight": false,
  "left": <error>
}
```

**Example:**
```java
Either<String, User> success = Either.right(new User("1", "alice@example.com"));
// JSON: {"isRight": true, "right": {"id": "1", "email": "alice@example.com"}}

Either<String, User> error = Either.left("User not found");
// JSON: {"isRight": false, "left": "User not found"}
```

### Validated Serialisation

**Validated.Valid (success):**
```json
{
  "valid": true,
  "value": <value>
}
```

**Validated.Invalid (errors):**
```json
{
  "valid": false,
  "errors": <errors>
}
```

**Example:**
```java
Validated<List<String>, User> success = Validated.valid(new User("1", "alice@example.com"));
// JSON: {"valid": true, "value": {"id": "1", "email": "alice@example.com"}}

Validated<List<String>, User> errors = Validated.invalid(List.of("Invalid email", "Name required"));
// JSON: {"valid": false, "errors": ["Invalid email", "Name required"]}
```

### EitherOrBoth Serialisation

`EitherOrBoth` has three cases, so it uses a `kind` discriminator:

```json
{"kind": "left",  "left":  <warnings>}
{"kind": "right", "right": <value>}
{"kind": "both",  "left":  <warnings>, "right": <value>}
```

This applies to **nested** `EitherOrBoth` values. A top-level `EitherOrBoth` / `EitherOrBothPath` controller return value is shaped by `EitherOrBothPathReturnValueHandler` instead: the success body is the bare value, `Both` warnings travel JSON-encoded in the `X-Hkj-Warnings` response header, and a `Left` produces the `{"success": false, "error": ...}` envelope (see [CONFIGURATION.md](CONFIGURATION.md#hkjwebeither-or-both-path-enabled)).

### Unit Serialisation

A `Unit` writes as JSON `null` wherever it sits: the `right` of an `Either<E, Unit>`, a list element, or a record component. Without the module, Jackson writes it as an enum: `"()"`, its `toString()`, under Jackson 3's defaults, or `"INSTANCE"`, its name, under Jackson 2's (`spring.jackson.use-jackson2-defaults=true`). `null` is also what a `Void` success wrote, so moving an `Either<E, Void>` or a `Validated<E, Void>` to `Unit` leaves its JSON as it was.

A record component typed `Unit` writes `null` even under `@JsonInclude(NON_NULL)` or `spring.jackson.default-property-inclusion=non_null`, which left out a `null` `Void`: its Java value is `Unit.INSTANCE`, not `null`.

Two shapes meet that `null` in a way to know about:

- **An `Optional<Unit>` cannot tell its values apart.** `Optional.empty()` and `Optional.of(Unit.INSTANCE)` both write `null`, and both read back as `Optional.of(Unit.INSTANCE)`. Use a `boolean` where presence is the information.
- **A null-handling setting applies before the module.** Under `@JsonSetter(nulls = Nulls.FAIL)`, or a mapper-wide `Nulls.SKIP`, a record component typed `Unit` refuses, or skips, the `null` it was written as.

```java
record Outcome(String id, Either<String, Unit> result) {}

new Outcome("a1", Either.right(Unit.INSTANCE));
// JSON: {"id": "a1", "result": {"isRight": true, "right": null}}
```

A value typed `Unit` reads `null`, `"()"` and `"INSTANCE"` as `Unit.INSTANCE`, so a service reads what a `Void` success, or a mapper without the module, wrote. Any other value is refused with a `MismatchedInputException`, such as `Unit JSON must be null, "()" or "INSTANCE", not ...`, which names what it found. A mapper that unwraps single-element arrays, or reads an empty array as null, reads those as a `Unit` too. A record component typed `Unit` that the JSON leaves out reads as `Unit.INSTANCE`, but an `Either`, `Validated` or `EitherOrBoth` still needs its field: `{"isRight": true}` is refused with `Either with isRight=true must have 'right' field`.

A `null` reads as `Unit` only where the declared type says `Unit`. A raw `Either.class` read does not know the type, so it refuses `{"isRight": true, "right": null}` with `Either 'right' must not be null`, as does a slot typed `Either<String, String>`.

A service without this module's `Unit` support, such as one on 0.5.x, refuses the `null` in an `Either`, `Validated` or `EitherOrBoth`, and reads a bare `Unit` field or list element as a Java `null`. Upgrade the services that read a `Unit` before those that write one.

A controller's own `Unit` success is not written by the module: its return-value handler sends no body.

## When Jackson Serialisers Are Used

Jackson serialisers are used in the following scenarios:

### 1. Nested Either/Validated in Response DTOs

When Either or Validated appear **inside** other objects:

```java
public record BatchResult(
    String batchId,
    List<Either<String, User>> results  // Each Either will be serialized
) {}

@GetMapping("/batch/{id}")
public BatchResult getBatchResult(@PathVariable String id) {
    return new BatchResult(
        id,
        List.of(
            Either.right(user1),
            Either.left("User 2 not found"),
            Either.right(user3)
        )
    );
}
```

**Response:**
```json
{
  "batchId": "batch-123",
  "results": [
    {
      "isRight": true,
      "right": {"id": "1", "email": "user1@example.com"}
    },
    {
      "isRight": false,
      "left": "User 2 not found"
    },
    {
      "isRight": true,
      "right": {"id": "3", "email": "user3@example.com"}
    }
  ]
}
```

### 2. Manual ObjectMapper Usage

When you use ObjectMapper directly:

```java
@Service
public class ReportService {

    @Autowired
    private ObjectMapper objectMapper;

    public String generateReport(Either<Error, Report> reportResult) {
        try {
            // Jackson serializer is used here
            return objectMapper.writeValueAsString(reportResult);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to serialize report", e);
        }
    }
}
```

### 3. Testing

When writing tests that serialise/deserialise:

```java
@Test
void shouldSerializeEither() throws Exception {
    Either<String, User> either = Either.right(new User("1", "alice@example.com"));

    String json = objectMapper.writeValueAsString(either);

    assertThat(json).contains("\"isRight\":true");
    assertThat(json).contains("\"right\"");
}
```

## When Jackson Serialisers Are NOT Used

Jackson serialisers are **NOT** used for top-level controller return values because the return value handlers take precedence:

```java
@GetMapping("/users/{id}")
public Either<DomainError, User> getUser(@PathVariable String id) {
    return userService.findById(id);
    // Handled by EitherPathReturnValueHandler, NOT Jackson serializer
}
```

In this case, `EitherPathReturnValueHandler` produces a cleaner unwrapped response:

**Success (Right):**
```json
{
  "id": "1",
  "email": "alice@example.com"
}
```

**Error (Left):**
```json
{
  "success": false,
  "error": "User with id '999' not found"
}
```

This is intentional - the unwrapped format is cleaner for API consumers.

## Comparison: Return Value Handlers vs Jackson Serialisers

| Scenario | Handler Used | JSON Format |
|----------|--------------|-------------|
| Top-level Either in controller | EitherPathReturnValueHandler | Unwrapped (clean API) |
| Top-level Validated in controller | ValidationPathReturnValueHandler | Wrapped with valid/errors |
| Nested Either in DTO | Jackson EitherSerializer | Wrapped with isRight/left/right |
| Nested Validated in DTO | Jackson ValidatedSerializer | Wrapped with valid/value/errors |
| Manual ObjectMapper.writeValue() | Jackson serialisers | Wrapped format |

## Client-Side Deserialisation (`@HkjHttpClient`)

The serialisers above are about *producing* JSON. The `@HkjHttpClient` client does the reverse: it
*reads* a failed HTTP response and decodes the body back into your declared error type. The default
decoder expects the server envelope `{"success": false, "error": <E>}` and deserialises `<E>` with
the same `JsonMapper`, reusing `HkjJacksonModule` so a nested `Either`/`Validated` inside the error
round-trips.

**A concrete error type needs no annotations:**

```java
public record ApiError(String code, String message) {}     // decodes directly
```

**A sealed error hierarchy needs a closed discriminator** so the decoder knows which subtype to
build (the deserialisation counterpart of the wrapped formats above). Without one, a status picks the
variant that alone declares it with `@ErrorStatus` (see
[Shared Error Statuses](HTTP_CLIENT.md#shared-error-statuses-errorstatus)):

```java
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = UserNotFoundError.class, name = "not_found"),
    @JsonSubTypes.Type(value = RateLimitError.class, name = "rate_limited")
})
public sealed interface ApiError permits UserNotFoundError, RateLimitError {}
```

Use `Id.NAME`, never `Id.CLASS` / default typing, because the body comes from a remote service: see
[SECURITY.md](SECURITY.md#outbound-calls-hkjhttpclient).

**A client-only application** (one that calls services but does not itself return Path types) does
not get the server-side auto-configuration, so it must register `HkjJacksonModule` on its
`JsonMapper` for nested `Either`/`Validated` errors to deserialise:

```java
JsonMapper mapper = JsonMapper.builder().addModule(new HkjJacksonModule()).build();
```

A `Unit` error type needs nothing, since the default decoder reads no body for it.

**An error that needs its HTTP status** asks Jackson for it, since the body rarely says. The decoder
offers it as an injectable value: `@JacksonInject(ClientErrorResponse.STATUS) int status`. Add
`optional = OptBoolean.TRUE`, with an `Integer` component, where another mapper reads the record
too: only the client's decoder has the value. It offers the response's `Retry-After` the same way,
as `ClientErrorResponse.RETRY_AFTER`, to a `Duration` or an `Optional<Duration>`. See the
[HTTP Client Reference](HTTP_CLIENT.md#error-decoding).

Which type the body decodes into is the method's declared error type, narrowed by any `@OnStatus`
override, `hkj.client.status-error-mappings` entry or variant's `@ErrorStatus`. See the
[HTTP Client Reference](HTTP_CLIENT.md#error-decoding) for the decoding pipeline.

## Configuration

### Automatic Configuration (Default)

Jackson serialisers are automatically registered when using Spring Boot:

```java
@SpringBootApplication
public class MyApplication {
    public static void main(String[] args) {
        SpringApplication.run(MyApplication.class, args);
    }
}
// HkjJacksonModule is automatically registered via auto-configuration
```

### Manual Configuration (Advanced)

If you need to manually configure the ObjectMapper:

```java
@Configuration
public class JacksonConfig {

    @Bean
    public ObjectMapper objectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new HkjJacksonModule());
        return mapper;
    }
}
```

### Disabling Auto-Configuration

To disable the Jackson auto-configuration, name it in `spring.autoconfigure.exclude`. The application and its `@WebMvcTest` and `@JsonTest` slices all read this property:

```yaml
spring:
  autoconfigure:
    exclude:
      - org.higherkindedj.spring.autoconfigure.HkjJacksonAutoConfiguration
```

An exclusion on the application class works for the running application, but a test slice does not read it, so the slice carries the module regardless:

```java
@SpringBootApplication(exclude = {HkjJacksonAutoConfiguration.class})
public class MyApplication {
    // ...
}
```

## Advanced Usage

### Nested Complex Scenarios

You can nest Either and Validated arbitrarily deep:

```java
public record ValidationResult(
    String processId,
    Either<String, Map<String, Validated<List<String>, User>>> results
) {}

@PostMapping("/validate-batch")
public ValidationResult validateBatch(@RequestBody List<UserRequest> requests) {
    // Complex nesting - all serialized correctly
    return new ValidationResult(
        UUID.randomUUID().toString(),
        Either.right(
            Map.of(
                "user1", Validated.valid(user1),
                "user2", Validated.invalid(List.of("Invalid email", "Name too short"))
            )
        )
    );
}
```

### Type Safety Considerations

Due to Java's type erasure, deserialised Either and Validated have `Object` types:

```java
String json = "{\"isRight\":true,\"right\":42}";
Either<?, ?> either = objectMapper.readValue(json, Either.class);

// Type is lost - either.getRight() returns Object, not Integer
Object value = either.getRight();  // Returns 42 as Object
```

For type-safe deserialisation, use DTOs:

```java
public record UserResult(Either<String, User> result) {}

UserResult result = objectMapper.readValue(json, UserResult.class);
// Now the Either is properly typed through the DTO
```

## Testing Examples

### Unit Test Example

```java
@Test
void shouldSerializeNestedEither() throws Exception {
    record Response(String id, Either<String, User> data) {}

    Response response = new Response(
        "123",
        Either.right(new User("1", "alice@example.com"))
    );

    String json = objectMapper.writeValueAsString(response);

    assertThat(json).contains("\"id\":\"123\"");
    assertThat(json).contains("\"isRight\":true");
    assertThat(json).contains("\"email\":\"alice@example.com\"");
}
```

### Integration Test Example

```java
@SpringBootTest
@AutoConfigureMockMvc
class BatchControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void shouldSerializeBatchResultWithNestedEither() throws Exception {
        mockMvc.perform(get("/api/batch/123"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.batchId").value("123"))
            .andExpect(jsonPath("$.results[0].isRight").value(true))
            .andExpect(jsonPath("$.results[1].isRight").value(false))
            .andExpect(jsonPath("$.results[1].left").value("Error message"));
    }
}
```

## Troubleshooting

### Serialisers Not Applied

**Problem:** Either/Validated not serialising with custom format

**Solution:** Verify HkjJacksonModule is registered by probing real serialisation behaviour (Jackson 3.x does not expose registered module IDs directly). The example module's `/api/users/debug/jackson-modules` endpoint serialises a sample `Either` with the injected `JsonMapper` and reports whether the tagged shape came back:

```java
@GetMapping("/debug/jackson-modules")
public Map<String, Object> getJacksonInfo() {
    String probe = jsonMapper.writeValueAsString(Either.<String, String>right("probe"));
    boolean hkjModulePresent = probe.contains("\"isRight\"");
    return Map.of("hkjModulePresent", hkjModulePresent, "eitherProbe", probe);
}
```

Or verify programmatically that the module is configured correctly by checking that serialisation works as expected:
```java
@Test
void verifyModuleRegistered() throws Exception {
    Either<String, User> either = Either.right(new User("1", "test@example.com"));
    String json = objectMapper.writeValueAsString(either);

    // HkjJacksonModule produces this format
    assertThat(json).contains("\"isRight\":true");
    assertThat(json).contains("\"right\"");
}
```

### Conflicting JSON Format

**Problem:** Getting unwrapped format for nested Either

**Possible Causes:**
1. Return value handler is being used instead of Jackson
2. Custom ObjectMapper not configured with HkjJacksonModule

**Solution:** Ensure you're testing nested scenario, not top-level return value

### Type Erasure Issues

**Problem:** Deserialised values have wrong types

**Solution:** Use DTOs with specific types instead of raw Either/Validated deserialisation

## See Also

- [Return Value Handlers Documentation](./README.md#return-value-handlers)
- [Testing Guide](./example/TESTING.md)
- [Configuration Reference](./CONFIGURATION.md)
- [HTTP Client Reference](./HTTP_CLIENT.md) - Decoding error bodies in `@HkjHttpClient` clients
