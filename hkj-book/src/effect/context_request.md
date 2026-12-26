<!-- description: Carry a trace id, a tenant or a deadline through a Java request without passing parameters, using RequestContext's ScopedValue keys, and know which forked work sees them. -->

# RequestContext: Request-Scoped Patterns

<!-- source: Captain Willard (Martin Sheen), Apocalypse Now (1979), directed by Francis Ford Coppola, screenplay by John Milius and Coppola, narration by Michael Herr -->
> *"Never get out of the boat. Absolutely goddamn right. Unless you were goin' all the way."*
>
> — Captain Willard, *Apocalypse Now*

A request passes through services, queues and databases. At each step, you need to know where it came from, where it is going, and how to find it again when something goes wrong. The trace ID is the boat: once a step leaves it behind, nothing ties that step's work to the request.

<!-- source: Cormac McCarthy, The Road (2006), the father to the boy; wording checked in three books that quote the passage -->
> *"You have to carry the fire."*
>
> — Cormac McCarthy, *The Road*

The fire is the context you propagate: trace IDs, correlation identifiers, locale preferences, timing information. It looks like overhead until an incident at 3 AM, when it is how you find the one request that failed.

`RequestContext` provides pre-built patterns for the most common request-scoped values. [`Par`](../monads/vtask_monad.md#parallel-composition-with-par) and [`Scope`](../monads/vtask_scope.md) run tasks at the same time on virtual threads, and the tasks they fork see these values too. [Integration with VTask and Scope](#integration-with-vtask-and-scope) says which threads do not.

~~~admonish note title="Two things are called context"
This page is about request data bound to the running thread in a `ScopedValue`: a trace id, a tenant, a deadline. `ErrorContext`, `ConfigContext` and their siblings are another thing, most of them a wrapper over a monad transformer, and the [Transformers chapter](../transformers/ch_intro.md) lists them. [Context vs ConfigContext](context_vs_config.md) sets the two side by side.
~~~

~~~admonish tip title="Coming from the logging MDC or Spring Security?"
- **The MDC is a `ThreadLocal`, and a `ScopedValue` is not.** `MDC.get("traceId")` does not see `TRACE_ID`. [Bridging to SLF4J MDC](#bridging-to-slf4j-mdc) copies one to the other, and says when the MDC reaches a forked task.
- **Spring Security's `SecurityContextHolder` is a separate store, and this library's `SecurityContext` does not read it.** [Establishing Security Context](context_security.md#establishing-security-context) shows the servlet filter where you bind the signed-in user.
- **Does a forked task see it?** [Integration with VTask and Scope](#integration-with-vtask-and-scope) lists, operator by operator, which work sees the request and which does not.
~~~

~~~admonish info title="What You'll Learn"
- Defining and using standard request context values
- Propagating trace IDs through concurrent operations
- Integrating with MDC for structured logging
- Building request pipelines with automatic context flow
- Timing and audit patterns with REQUEST_TIME
- Multi-tenant context with TENANT_ID
~~~

~~~admonish example title="Example Code"
- [RequestContextExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/context/RequestContextExample.java) - Complete request tracing examples
~~~

---

## The RequestContext Utility Class

`RequestContext`, in `org.higherkindedj.hkt.context`, is a utility class providing pre-defined `ScopedValue` instances for common request metadata:

| Key | Type | Holds |
|---|---|---|
| `TRACE_ID` | `String` | The request's unique id, made at the edge and passed to every service it reaches |
| `CORRELATION_ID` | `String` | An id shared by the requests of one user action or business transaction |
| `LOCALE` | `Locale` | The user's locale, for dates, numbers and messages |
| `TENANT_ID` | `String` | The tenant whose data and configuration to use |
| `REQUEST_TIME` | `Instant` | When the request was received |
| `DEADLINE` | `Instant` | When the request must be done, so an operation can check it and fail fast |

It has helpers too. `generateTraceId()` and `generateTimestampedTraceId()` make a trace id, and `isDeadlineExceeded()` checks the deadline. `getTraceIdOrDefault(fallback)`, `getLocaleOrDefault(fallback)` and `getTenantIdOrDefault(fallback)` read a key that may be unbound.

~~~admonish tip title="Design Rationale: Utility Class"
`RequestContext` uses static `ScopedValue` fields rather than bundling values in a record. This design provides:

- **Flexibility**: Bind only the values you need; others remain unbound
- **Granularity**: Different parts of your system can read different values
- **Composition**: Easily add custom scoped values alongside standard ones. [Register a custom key](../monads/context_scoped.md#a-key-of-your-own), so forked tasks see it as they see these
- **Compatibility**: Works naturally with `ScopedValue.where().where()` chaining
~~~

---

## Trace ID: The Foundation of Observability

The trace ID is the most critical piece of request context. It's a unique identifier that follows a request through every service, database query, and message queue interaction.

### Generating Trace IDs

<!-- verify -->
```java
public final class TraceIdGenerator {
    private TraceIdGenerator() {}

    /**
     * Generate a trace ID using UUID.
     * Simple and guaranteed unique, but verbose (36 characters).
     */
    public static String uuid() {
        return UUID.randomUUID().toString();
    }

    /**
     * Generate a compact trace ID.
     * 16 characters, URL-safe, suitable for headers.
     */
    public static String compact() {
        byte[] bytes = new byte[12];
        ThreadLocalRandom.current().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * Generate a trace ID with timestamp prefix.
     * Format: {timestamp-hex}-{random-hex}
     * Enables rough time-based sorting of traces.
     */
    public static String timestamped() {
        long timestamp = System.currentTimeMillis();
        long random = ThreadLocalRandom.current().nextLong();
        return String.format("%012x-%08x", timestamp, random & 0xFFFFFFFFL);
    }
}
```

### Establishing Trace Context at the Edge

At your application's entry point (HTTP handler, message consumer, scheduled job), establish the trace context:

<!-- verify -->
```java
public class RequestHandler {
    private final Router router = new Router();

    public Response handle(HttpRequest request) {
        // Extract or generate trace ID
        String traceId = request.header("X-Trace-ID")
            .orElseGet(TraceIdGenerator::compact);

        String correlationId = request.header("X-Correlation-ID")
            .orElse(traceId);  // Default correlation to trace if not provided

        Locale locale = request.header("Accept-Language")
            .map(Locale::forLanguageTag)
            .orElse(Locale.UK);

        // Bind context and process
        return ScopedValue
            .where(RequestContext.TRACE_ID, traceId)
            .where(RequestContext.CORRELATION_ID, correlationId)
            .where(RequestContext.LOCALE, locale)
            .where(RequestContext.REQUEST_TIME, Instant.now())
            .call(() -> processRequest(request));
    }

    private Response processRequest(HttpRequest request) {
        // All code on this thread has access to request context,
        // and so do the tasks that Par and Scope fork from it
        return router.route(request);
    }
}
```

### Reading Trace ID Deep in the Stack

Anywhere in your call stack, read the trace ID without parameter passing:

<!-- verify -->
```java
public class OrderCreator {
    private static final ContextLogger log = new ContextLogger(OrderCreator.class);

    private final OrderRepository orderRepository = new OrderRepository();

    public Order createOrder(OrderRequest request) {
        // Trace ID is available implicitly
        String traceId = RequestContext.TRACE_ID.get();
        log.info("Creating order for customer: {}", request.customerId());

        Order order = Fixture.buildOrder(request);
        orderRepository.save(order);

        log.info("Order created: {}", order.id());
        return order;
    }
}
```

### Propagating to Downstream Services

When calling external services, include the trace ID in headers:

<!-- verify -->
```java
public class ExternalServiceClient {
    private final java.net.http.HttpClient httpClient = java.net.http.HttpClient.newHttpClient();

    public <T> T call(String url, Class<T> responseType) throws Exception {
        // The JDK's HttpRequest, not the inbound one this page reads context out of.
        java.net.http.HttpRequest.Builder builder = java.net.http.HttpRequest.newBuilder()
            .uri(URI.create(url))
            .GET();

        // Propagate trace context to downstream service
        if (RequestContext.TRACE_ID.isBound()) {
            builder.header("X-Trace-ID", RequestContext.TRACE_ID.get());
        }
        if (RequestContext.CORRELATION_ID.isBound()) {
            builder.header("X-Correlation-ID", RequestContext.CORRELATION_ID.get());
        }

        java.net.http.HttpResponse<String> response = httpClient.send(
            builder.build(),
            java.net.http.HttpResponse.BodyHandlers.ofString());

        return Fixture.parseResponse(response, responseType);
    }
}
```

```
┌──────────────────────────────────────────────────────────────────────┐
│                     Trace Propagation Flow                           │
│                                                                      │
│   API Gateway                                                        │
│   ┌─────────────────────────────────────────────────────────────┐    │
│   │ X-Trace-ID: abc123                                          │    │
│   │ Generates or extracts trace ID from incoming request        │    │
│   └─────────────────────┬───────────────────────────────────────┘    │
│                         │                                            │
│                         ▼                                            │
│   Order Service         │                                            │
│   ┌─────────────────────┴───────────────────────────────────────┐    │
│   │ ScopedValue.where(TRACE_ID, "abc123")                       │    │
│   │                                                             │    │
│   │   ┌──────────────┐    ┌──────────────┐                      │    │
│   │   │ Validate     │    │ Calculate    │   (forked tasks      │    │
│   │   │ TRACE_ID=abc │    │ TRACE_ID=abc │    see these keys)   │    │
│   │   └──────────────┘    └──────────────┘                      │    │
│   │                                                             │    │
│   └─────────────────────┬───────────────────────────────────────┘    │
│                         │ HTTP call with X-Trace-ID: abc123          │
│                         ▼                                            │
│   Payment Service                                                    │
│   ┌─────────────────────────────────────────────────────────────┐    │
│   │ Extracts X-Trace-ID header                                  │    │
│   │ ScopedValue.where(TRACE_ID, "abc123")                       │    │
│   │ → Same trace ID continues through downstream service        │    │
│   └─────────────────────────────────────────────────────────────┘    │
│                                                                      │
└──────────────────────────────────────────────────────────────────────┘
```

---

## Correlation ID: Linking Related Requests

While trace ID identifies a single request, correlation ID groups related requests that form a logical unit of work.

### Use Cases for Correlation ID

<!-- verify -->
```java
// Scenario: User clicks "Submit Order" which triggers multiple API calls
// All share the same correlation ID but have different trace IDs

// Frontend generates correlation ID for the user action
String correlationId = "user-action-" + UUID.randomUUID();

// Request 1: Validate cart
// Trace: t1, Correlation: user-action-xyz
validateCart(cartId);

// Request 2: Process payment
// Trace: t2, Correlation: user-action-xyz
processPayment(paymentDetails);

// Request 3: Create order
// Trace: t3, Correlation: user-action-xyz
createOrder(orderDetails);

// All three requests can be found by searching for correlation ID
```

### Correlation in Async Workflows

<!-- verify -->
```java
public class OrderWorkflow {
    private final EventPublisher eventPublisher = new EventPublisher();

    public void submitOrder(OrderRequest request, String correlationId) {
        ScopedValue
            .where(RequestContext.CORRELATION_ID, correlationId)
            .where(RequestContext.TRACE_ID, TraceIdGenerator.compact())
            .run(() -> {
                // Publish event with correlation ID
                OrderSubmittedEvent event = new OrderSubmittedEvent(
                    request,
                    RequestContext.TRACE_ID.get(),
                    RequestContext.CORRELATION_ID.get()
                );
                eventPublisher.publish(event);
            });
    }

    // Later, when processing the event (possibly in a different service)
    public void handleOrderSubmitted(OrderSubmittedEvent event) {
        ScopedValue
            .where(RequestContext.CORRELATION_ID, event.correlationId())
            .where(RequestContext.TRACE_ID, TraceIdGenerator.compact())  // New trace
            .run(() -> {
                // New trace ID, but same correlation links it to original action
                Fixture.processOrder(event.orderRequest());
            });
    }
}
```

---

## Locale: Internationalisation Context

The locale determines how dates, numbers, and messages are formatted in responses.

### Reading Locale for Formatting

<!-- verify -->
```java
public class ResponseFormatter {

    public String formatCurrency(BigDecimal amount) {
        Locale locale = RequestContext.LOCALE.orElse(Locale.UK);
        NumberFormat formatter = NumberFormat.getCurrencyInstance(locale);
        return formatter.format(amount);
    }

    public String formatDate(LocalDate date) {
        Locale locale = RequestContext.LOCALE.orElse(Locale.UK);
        DateTimeFormatter formatter = DateTimeFormatter
            .ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(locale);
        return date.format(formatter);
    }

    public String getMessage(String key, Object... args) {
        Locale locale = RequestContext.LOCALE.orElse(Locale.UK);
        ResourceBundle bundle = ResourceBundle.getBundle("messages", locale);
        String pattern = bundle.getString(key);
        return MessageFormat.format(pattern, args);
    }
}
```

### Locale-Aware Response Building

<!-- verify -->
```java
public class OrderResponseBuilder {

    private final ResponseFormatter formatter = new ResponseFormatter();

    public OrderResponse build(Order order) {
        return new OrderResponse(
            order.id(),
            formatter.formatCurrency(order.total()),
            formatter.formatDate(order.createdDate()),
            formatter.getMessage("order.status." + order.status().name())
        );
    }
}
```

---

## Request Timing and Deadlines

### REQUEST_TIME: When Did This Start?

Track when the request was received for latency measurement and audit:

<!-- verify -->
```java
public class LatencyTracker {
    private static final ContextLogger log = new ContextLogger(LatencyTracker.class);

    public void logOperationLatency(String operation) {
        if (RequestContext.REQUEST_TIME.isBound()) {
            Instant start = RequestContext.REQUEST_TIME.get();
            Duration elapsed = Duration.between(start, Instant.now());
            log.info("Operation '{}' at {}ms into request",
                operation, elapsed.toMillis());
        }
    }

    public Duration requestAge() {
        if (RequestContext.REQUEST_TIME.isBound()) {
            return Duration.between(RequestContext.REQUEST_TIME.get(), Instant.now());
        }
        return Duration.ZERO;
    }
}
```

### DEADLINE: Timeout Propagation

Propagate deadlines to ensure operations fail fast when time runs out:

<!-- verify -->
```java
public class DeadlineAwareService {

    public <T> T executeWithDeadline(Callable<T> operation) throws Exception {
        // Check if we've already exceeded the deadline
        if (RequestContext.DEADLINE.isBound()) {
            Instant deadline = RequestContext.DEADLINE.get();
            if (Instant.now().isAfter(deadline)) {
                throw new DeadlineExceededException(
                    "Request deadline exceeded before operation started");
            }
        }

        return operation.call();
    }

    public Duration remainingTime() {
        if (RequestContext.DEADLINE.isBound()) {
            Duration remaining = Duration.between(
                Instant.now(),
                RequestContext.DEADLINE.get());
            return remaining.isNegative() ? Duration.ZERO : remaining;
        }
        return Duration.ofDays(1);  // No deadline = effectively infinite
    }
}

// Usage at edge
Response handleWithDeadline(HttpRequest request) {
    Instant deadline = Instant.now().plus(Duration.ofSeconds(30));

    return ScopedValue
        .where(RequestContext.REQUEST_TIME, Instant.now())
        .where(RequestContext.DEADLINE, deadline)
        .call(() -> processWithTimeout(request));
}
```

---

## Tenant ID: Multi-Tenant Applications

For SaaS applications serving multiple tenants from a single deployment:

### Tenant Resolution

<!-- verify -->
```java
public class TenantResolver {

    /**
     * Resolve tenant from various sources in priority order.
     */
    public String resolve(HttpRequest request) {
        // 1. Explicit header
        Optional<String> headerTenant = request.header("X-Tenant-ID");
        if (headerTenant.isPresent()) {
            return headerTenant.get();
        }

        // 2. Subdomain (tenant.example.com)
        String host = request.host();
        if (host.contains(".")) {
            String subdomain = host.substring(0, host.indexOf('.'));
            if (!subdomain.equals("www") && !subdomain.equals("api")) {
                return subdomain;
            }
        }

        // 3. Path prefix (/tenant/{tenantId}/...)
        String path = request.path();
        if (path.startsWith("/tenant/")) {
            String[] parts = path.split("/");
            if (parts.length >= 3) {
                return parts[2];
            }
        }

        // 4. Default tenant
        return "default";
    }
}
```

### Tenant-Aware Data Access

<!-- verify -->
```java
public class TenantAwareRepository<T> {

    private final JdbcTemplate jdbcTemplate = new JdbcTemplate();

    public T findById(String id) {
        String tenantId = RequestContext.TENANT_ID.get();
        String sql = "SELECT * FROM " + tableName() +
            " WHERE id = ? AND tenant_id = ?";

        return jdbcTemplate.queryForObject(sql, rowMapper(), id, tenantId);
    }

    public void save(T entity) {
        String tenantId = RequestContext.TENANT_ID.get();
        // Automatically tag entity with current tenant
        setTenantId(entity, tenantId);
        jdbcTemplate.save(entity);
    }

    private String tableName() {
        return "orders";
    }

    private RowMapper rowMapper() {
        return row -> row;
    }

    private void setTenantId(T entity, String tenantId) {}
}
```

### Tenant-Specific Configuration

<!-- verify -->
```java
public class TenantConfigService {

    private final Map<String, TenantConfig> configCache = new HashMap<>();

    public TenantConfig currentConfig() {
        String tenantId = RequestContext.TENANT_ID.get();
        return configCache.computeIfAbsent(tenantId, this::loadConfig);
    }

    public String getConnectionString() {
        TenantConfig config = currentConfig();
        return config.databaseUrl();
    }

    public Set<String> getEnabledFeatures() {
        TenantConfig config = currentConfig();
        return config.featureFlags();
    }

    private TenantConfig loadConfig(String tenantId) {
        return new TenantConfig("jdbc:h2:mem:" + tenantId, Set.of());
    }
}
```

---

## MDC Integration for Structured Logging

### The ContextLogger Pattern

Build a logger that automatically includes request context:

<!-- verify -->
```java
public class ContextLogger {
    private final Logger delegate;

    public ContextLogger(Class<?> clazz) {
        this.delegate = LoggerFactory.getLogger(clazz);
    }

    public void info(String message, Object... args) {
        delegate.info(formatWithContext(message), args);
    }

    public void warn(String message, Object... args) {
        delegate.warn(formatWithContext(message), args);
    }

    public void error(String message, Throwable t) {
        delegate.error(formatWithContext(message), t);
    }

    public void error(String message, Object... args) {
        delegate.error(formatWithContext(message), args);
    }

    private String formatWithContext(String message) {
        StringBuilder prefix = new StringBuilder();

        if (RequestContext.TRACE_ID.isBound()) {
            prefix.append("[trace=").append(RequestContext.TRACE_ID.get()).append("] ");
        }
        if (RequestContext.TENANT_ID.isBound()) {
            prefix.append("[tenant=").append(RequestContext.TENANT_ID.get()).append("] ");
        }

        return prefix.toString() + message;
    }
}
```

### JSON Structured Logging

For log aggregation systems (ELK, Splunk, CloudWatch):

<!-- verify -->
```java
public class StructuredLogger {
    private final Logger delegate = LoggerFactory.getLogger(StructuredLogger.class);

    private final JsonMapper mapper = JsonMapper.shared();

    public void info(String message, Object... args) {
        LogEntry entry = buildEntry("INFO", message, args);
        delegate.info(toJson(entry));
    }

    private LogEntry buildEntry(String level, String message, Object[] args) {
        return new LogEntry(
            level,
            String.format(message.replace("{}", "%s"), args),
            Instant.now(),
            contextMap()
        );
    }

    private Map<String, String> contextMap() {
        Map<String, String> context = new HashMap<>();

        if (RequestContext.TRACE_ID.isBound()) {
            context.put("traceId", RequestContext.TRACE_ID.get());
        }
        if (RequestContext.CORRELATION_ID.isBound()) {
            context.put("correlationId", RequestContext.CORRELATION_ID.get());
        }
        if (RequestContext.TENANT_ID.isBound()) {
            context.put("tenantId", RequestContext.TENANT_ID.get());
        }
        if (RequestContext.REQUEST_TIME.isBound()) {
            context.put("requestAge",
                Duration.between(RequestContext.REQUEST_TIME.get(), Instant.now())
                    .toMillis() + "ms");
        }

        return context;
    }

    private String toJson(LogEntry entry) {
        try {
            return mapper.writeValueAsString(entry);
        } catch (JacksonException e) {
            return entry.message();
        }
    }

    record LogEntry(
        String level,
        String message,
        Instant timestamp,
        Map<String, String> context
    ) {}
}
```

Sample output:
```json
{
  "level": "INFO",
  "message": "Order created: ORD-123",
  "timestamp": "2025-01-15T10:30:45.123Z",
  "context": {
    "traceId": "abc-123-def",
    "correlationId": "user-action-xyz",
    "tenantId": "acme-corp",
    "requestAge": "45ms"
  }
}
```

### Bridging to SLF4J MDC

If you have existing code using SLF4J MDC, bridge at scope boundaries:

<!-- verify -->
```java
public class MdcBridge {

    /**
     * Execute a task with ScopedValue context copied to MDC.
     * Use this when calling legacy code that reads from MDC.
     */
    public static <T> T withMdc(Callable<T> task) throws Exception {
        try {
            // Copy ScopedValues to MDC
            if (RequestContext.TRACE_ID.isBound()) {
                MDC.put("traceId", RequestContext.TRACE_ID.get());
            }
            if (RequestContext.CORRELATION_ID.isBound()) {
                MDC.put("correlationId", RequestContext.CORRELATION_ID.get());
            }
            if (RequestContext.TENANT_ID.isBound()) {
                MDC.put("tenantId", RequestContext.TENANT_ID.get());
            }

            return task.call();
        } finally {
            MDC.clear();
        }
    }
}

// Usage with legacy logging code
void callLegacyService() throws Exception {
    MdcBridge.withMdc(() -> {
        // Legacy code that uses MDC.get("traceId") will work here
        Fixture.legacyService.process();
        return null;
    });
}
```

~~~admonish warning title="MDC Bridge Limitations"
The MDC bridge only works within the thread where it's called. A task that `Par` or `Scope` forks inside the bridge call holds the bridge's MDC values only if the MDC is registered, as [A thread-local of your own](../monads/context_scoped.md#a-thread-local-of-your-own) shows. Any other thread needs its own bridge call. For new code, prefer `ContextLogger` which reads directly from `ScopedValue`.
~~~

---

## Complete Request Pipeline Example

Putting it all together:

<!-- verify -->
```java
public class OrderController {
    private static final ContextLogger log = new ContextLogger(OrderController.class);

    private final OrderService orderService = new OrderService();

    private final TenantResolver tenantResolver = new TenantResolver();

    public Response createOrder(HttpRequest request) {
        // Resolve all context values
        String traceId = request.header("X-Trace-ID")
            .orElseGet(TraceIdGenerator::compact);
        String correlationId = request.header("X-Correlation-ID")
            .orElse(traceId);
        Locale locale = request.header("Accept-Language")
            .map(Locale::forLanguageTag)
            .orElse(Locale.UK);
        String tenantId = tenantResolver.resolve(request);
        Instant now = Instant.now();
        Instant deadline = now.plus(Duration.ofSeconds(30));

        // Bind context and process
        return ScopedValue
            .where(RequestContext.TRACE_ID, traceId)
            .where(RequestContext.CORRELATION_ID, correlationId)
            .where(RequestContext.LOCALE, locale)
            .where(RequestContext.TENANT_ID, tenantId)
            .where(RequestContext.REQUEST_TIME, now)
            .where(RequestContext.DEADLINE, deadline)
            .call(() -> {
                log.info("Processing order request");

                try {
                    OrderRequest orderRequest = Fixture.parseBody(request, OrderRequest.class);
                    Order order = orderService.create(orderRequest);

                    log.info("Order created successfully: {}", order.id());
                    return Response.ok(order);

                } catch (ValidationException e) {
                    log.warn("Validation failed: {}", e.getMessage());
                    return Response.badRequest(e.getMessage());

                } catch (DeadlineExceededException e) {
                    log.error("Request deadline exceeded", e);
                    return Response.timeout();

                } catch (Exception e) {
                    log.error("Order creation failed", e);
                    return Response.serverError();
                }
            });
    }
}
```

---

## Integration with VTask and Scope {#integration-with-vtask-and-scope}

`RequestContext` registers its keys, so each task a `Scope` forks sees the request's trace id:

<!-- verify -->
```java
public class ForkingOrderService {
    private static final ContextLogger log = new ContextLogger(ForkingOrderService.class);

    public Order create(OrderRequest request) {
        log.info("Starting order creation");

        // Each forked task sees the keys bound on this thread
        return Scope.<OrderComponent>allSucceed()
            .fork(() -> {
                log.info("Validating inventory");  // Has trace ID
                return Fixture.validateInventory(request);
            })
            .fork(() -> {
                log.info("Calculating pricing");   // Has trace ID
                return Fixture.calculatePricing(request);
            })
            .fork(() -> {
                log.info("Checking fraud score");  // Has trace ID
                return Fixture.checkFraudScore(request);
            })
            .join()
            .map(parts -> {
                log.info("Assembling order");      // Has trace ID
                return Fixture.assembleOrder(request, parts);
            })
            .run();
    }
}
```

What an operator's work sees of the request depends on the thread the work runs on. An `IOPath`, a `VTaskPath` or a `VResultPath` does nothing until it runs, so what matters is the thread that runs it, not the one that builds it:

| The work runs on | Operators | It sees |
|---|---|---|
| The thread that runs the path | `withRetry`, `withBulkhead`, `withTimeout` and `withCircuitBreaker`, on an `IOPath`, a `VTaskPath` or a `VResultPath` | Every binding on that thread, and its `ThreadLocal`s, such as the logging MDC |
| A virtual thread that `Par` or `Scope` forks from it | `zipWith`, `zipWith3`, `parZipWith` and `race` on a `VTaskPath`; `parZipWith` and `race` on an `IOPath`; `ForPath.par` over `VTaskPath`s or `VResultPath`s, at the start of a comprehension or later in it; `VResultPath.allSucceed`, `allSucceedAccumulating` and `firstSuccess`; `PathOps.sequenceVTaskPar`, `traverseVTaskPar`, `raceVTask`, `parSequenceIO`, `parZip3`, `parZip4` and `raceIO` | That thread's bindings of [registered keys](../monads/context_scoped.md#a-key-of-your-own), and its values of [registered thread-locals](../monads/context_scoped.md#a-thread-local-of-your-own) |
| A thread that nothing carries the request to | `runAsync`; `detachOnCancel`; `CompletableFuturePath.supplyAsync` without an executor, and `supplyAsyncWithRetry` | No binding, and no plain `ThreadLocal`, registered or not |

Three cases differ from the table:

- **A race of one path.** Given a single path, `raceVTask` and `raceIO` return it as it is, so it runs on the thread that runs the race and sees what that thread sees.
- **A supplier given an executor.** `supplyAsync` runs it wherever that executor does.
- **The opt-in engine.** With the [`hkj-structured-jdk25` module](../tooling/preview_engine.md), `Par` and `Scope` fork through the JDK's own scope. A fork there sees every binding of the forking thread, registered or not. Of its `ThreadLocal`s, it holds the registered ones, as on the default engine.

On a thread of the last kind, `TRACE_ID.get()` throws a `NoSuchElementException`. Code that asks `isBound()` first, as `ContextLogger` and `ExternalServiceClient` do, leaves the trace id out and reports nothing.

[Which threads see a binding](../monads/context_scoped.md#which-threads-see-a-binding) lists the operators of `VTask`, `Scope` and `VStreamPar`. A `VStreamPath`'s parallel operators run through `VStreamPar`.

### A controller that returns a path {#a-controller-that-returns-a-path}

Spring runs a controller method on the request's thread, so the method sees what [a servlet filter](context_security.md#establishing-security-context) bound. When the method returns a `VTaskPath` or a `VStreamPath`, the [Spring Boot starter](../spring/spring_boot_integration.md#the-requests-context) runs it on a thread of its own, and carries the registered keys onto that thread. So the path reads the request's trace id there:

<!-- verify -->
```java
@GetMapping("/orders/{id}")
VTaskPath<Order> order(@PathVariable String id) {
    // The steps of find read the trace id the filter bound
    return orderService.find(id);
}
```

[Register a key of your own](../monads/context_scoped.md#a-key-of-your-own), and the starter carries it too. It carries a `ThreadLocal` only once it is registered, as [A thread-local of your own](../monads/context_scoped.md#a-thread-local-of-your-own) shows, so the logging MDC is empty in the path until then. Register the MDC in a bean, as [The Request's Context](../spring/spring_boot_integration.md#the-requests-context) does, or fill it from the keys inside a step, as [Bridging to SLF4J MDC](#bridging-to-slf4j-mdc) shows.

The starter runs a returned `IOPath` on the request's thread, where every binding and `ThreadLocal` is in place.

An operator in the last row of the table still loses the request inside a returned path, and so do a `VStreamPath`'s `parEvalMapUnordered` and a `VStreamPar.merge`. Read the key, or the MDC's values, in an earlier step, then bind or set them again in the work you give the operator, as [Onto a thread that sees none](../monads/context_scoped.md#onto-a-thread-that-sees-none) shows.

---

## Summary

| ScopedValue | Purpose | Typical Source |
|-------------|---------|----------------|
| `TRACE_ID` | Distributed tracing | Generated or from `X-Trace-ID` header |
| `CORRELATION_ID` | Link related requests | From `X-Correlation-ID` or same as trace |
| `LOCALE` | Response formatting | From `Accept-Language` header |
| `TENANT_ID` | Multi-tenant isolation | From header, subdomain, or path |
| `REQUEST_TIME` | Latency tracking | `Instant.now()` at request start |
| `DEADLINE` | Timeout propagation | Calculated from timeout policy |

~~~admonish info title="Hands-On Learning"
Practise request tracing patterns in [Tutorial 03: RequestContext Patterns](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/context/Tutorial03_RequestContextPatterns.java) (12 exercises).
~~~

~~~admonish tip title="See Also"
- [Context Effect](../monads/context_scoped.md) - Core Context documentation
- [SecurityContext Patterns](context_security.md) - Authentication and authorisation
- [VTaskPath](path_vtask.md) - Virtual thread effect paths
- [Scope](../monads/vtask_scope.md) - Structured concurrency
~~~

---

**Previous:** [Reader, State and Writer Paths](advanced_effects.md)
**Next:** [SecurityContext](context_security.md)
