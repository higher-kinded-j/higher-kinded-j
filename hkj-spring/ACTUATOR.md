# Spring Boot Actuator Integration

This guide covers the Spring Boot Actuator integration for higher-kinded-j, providing comprehensive monitoring and health checking for functional programming constructs in your Spring applications.

## Table of Contents

- [Overview](#overview)
- [Quick Start](#quick-start)
- [Components](#components)
  - [HkjMetricsService](#hkjmetricsservice)
  - [HkjResilienceMetrics](#hkjresiliencemetrics)
  - [HkjRetryMetrics](#hkjretrymetrics)
  - [HkjMetricsEndpoint](#hkjmetricsendpoint)
  - [HkjAsyncHealthIndicator](#hkjasynchealthindicator)
  - [HkjCircuitBreakerHealthIndicator](#hkjcircuitbreakerhealthindicator)
  - [HkjVirtualThreadHealthIndicator](#hkjvirtualthreadhealthindicator)
- [Configuration](#configuration)
- [Metrics Details](#metrics-details)
- [Health Checks](#health-checks)
- [Integration Examples](#integration-examples)
- [Production Considerations](#production-considerations)
- [Testing](#testing)

## Overview

The higher-kinded-j Actuator integration provides:

- **Metrics tracking** for Either, Validated, VTask, VStream, and EffectBoundary operations
- **Custom actuator endpoint** exposing HKJ configuration and metrics
- **Health indicators** for the async executor, virtual threads and each circuit breaker
- **Micrometer integration** for metrics export to monitoring systems

### Benefits

- Monitor functional error handling in production
- Track success/failure rates for Either, Validated, VTask, and VStream
- Validate thread pool health for async operations
- Track virtual thread performance and streaming element counts
- Export metrics to Prometheus, Graphite, or other systems
- Gain insights into validation patterns with Validated

## Quick Start

### 1. Add Dependencies

The Actuator integration is included in `hkj-spring-boot-starter`:

```xml
<dependency>
    <groupId>io.github.higher-kinded-j</groupId>
    <artifactId>hkj-spring-boot-starter</artifactId>
    <version>${hkj.version}</version>
</dependency>

<!-- Spring Boot Actuator -->
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-actuator</artifactId>
</dependency>
```

### 2. Enable Actuator Features

```yaml
# application.yml
hkj:
  actuator:
    metrics-enabled: true    # Enable HKJ metrics (default: true)

# Expose actuator endpoints
management:
  health:
    hkj-async:
      enabled: true          # Async executor health indicator (default: true)
  endpoints:
    web:
      exposure:
        include: health,info,metrics,hkj
```

> The `hkj-async` health indicator only registers when the application defines an `Executor` bean
> named `hkjAsyncExecutor` — the starter does not create one. Any `Executor` is accepted: a
> `ThreadPoolTaskExecutor` reports full pool statistics, while other types (e.g. a virtual-thread
> executor) report `UP` with a `type` detail (or `DOWN` if the executor is shut down).

### 3. Access Metrics

Start your application and access:

- **HKJ Endpoint**: `http://localhost:8080/actuator/hkj`
- **Health**: `http://localhost:8080/actuator/health`
- **Metrics**: `http://localhost:8080/actuator/metrics`

## Components

### HkjMetricsService

The `HkjMetricsService` tracks metrics for all functional constructs using Micrometer.

It needs a `MeterRegistry` bean, which Spring Boot's metrics starter, `spring-boot-starter-micrometer-metrics`, configures; `spring-boot-starter-actuator` brings that starter in. An application without the bean starts, and records no HKJ metrics.

#### Tracked Metrics

| Metric Name | Type | Description |
|-------------|------|-------------|
| `hkj.either.invocations` | Counter | Either invocations (tagged: success/error) |
| `hkj.either.errors` | Counter | Either errors (tagged: error_type) |
| `hkj.validated.invocations` | Counter | Validated invocations (tagged: valid/invalid) |
| `hkj.validated.error_count` | Summary | Number of errors in Invalid cases |
| `hkj.either_t.invocations` | Counter | Legacy async invocations (tagged: success/error) — registered for dashboard compatibility, not recorded by the current handlers |
| `hkj.either_t.errors` | Counter | Legacy async errors (tagged: error_type) |
| `hkj.either_t.async.duration` | Timer | Legacy async operation duration |
| `hkj.either_t.exceptions` | Counter | Legacy async exceptions (tagged: exception_type) |
| `hkj.vtask.invocations` | Counter | VTask invocations (tagged: success/error) |
| `hkj.vtask.errors` | Counter | VTask errors (tagged: error_type) |
| `hkj.vtask.duration` | Timer | VTask virtual thread operation duration |
| `hkj.vstream.invocations` | Counter | VStream invocations (tagged: success/error) |
| `hkj.vstream.errors` | Counter | VStream errors (tagged: error_type) |
| `hkj.vstream.aborted` | Counter | VStream errors where the request ended and the stream did not fail |
| `hkj.vstream.elements` | Summary | Number of elements emitted per VStream |

#### Usage

Metrics are automatically recorded by the return value handlers. Each `Either`, `EitherPath`, `Validated`, `ValidationPath`, `VTaskPath` or `VStreamPath` a controller returns is counted once. The other types a controller can return, such as `MaybePath` or `CompletableFuturePath`, are not counted.

One that Spring's own async types complete with is counted too, once it is answered: a `CompletableFuture<Either<E, A>>`, a `Callable` or a `DeferredResult`.

An `Either` or a `Validated` that its handler does not answer is not counted:

- One inside a `ResponseEntity` or a `VTaskPath`.
- One that an `@ExceptionHandler` method returns.
- Any, once its handler is turned off, as `hkj.web.either-path-enabled=false` does.

Do not record a value that a handler counts, or it is counted twice. Use the service directly for one that no handler counts, such as the result of a scheduled job:

```java
@Component
public class UserImportJob {
    private final HkjMetricsService metricsService;

    @Scheduled(cron = "0 0 3 * * *")
    public void importUsers() {
        Either<ImportError, Integer> result = // ... your logic

        // No controller returns this one, so no handler counts it
        result.ifLeft(error -> metricsService.recordEitherError(error.getClass().getSimpleName()));
        result.ifRight(_ -> metricsService.recordEitherSuccess());
    }
}
```

### HkjResilienceMetrics

Binds every `CircuitBreaker` and `Bulkhead` bean in the application to Micrometer, each meter tagged `name` with the bean's name. It registers when `hkj.actuator.metrics-enabled` is true (the default), and binds nothing when the application has neither.

| Metric Name | Type | Description |
|-------------|------|-------------|
| `hkj.circuit_breaker.state` | Gauge | The breaker's state: 0 closed, 1 half-open, 2 open |
| `hkj.circuit_breaker.calls` | Counter | Calls through the breaker (tagged `outcome`: successful/failed/rejected) |
| `hkj.circuit_breaker.transitions` | Counter | The breaker's changes of state |
| `hkj.bulkhead.active` | Gauge | Calls the bulkhead is running now |
| `hkj.bulkhead.available` | Gauge | Permits the bulkhead has free |

Each meter reads the breaker's or bulkhead's own counts when it is scraped, so the counters start from whatever the breaker had counted when it was bound.

### HkjRetryMetrics

Counts the retries of every `RetryPolicy`, whether it is a bean or built in code, on every Path and generated HTTP client. It registers when `hkj.actuator.metrics-enabled` is true (the default).

| Metric Name | Type | Description |
|-------------|------|-------------|
| `hkj.retry.retries` | Counter | Attempts that failed and were to be tried again (tagged: error_type) |
| `hkj.retry.exhausted` | Counter | Retries that ran out of attempts (tagged: error_type) |

`error_type` is the simple class name of the failure. For a retry that selects typed errors it is the error's class, and for an HTTP error response the class of the exception that carries it, such as `ServiceUnavailable`. A failure, or a typed error, wrapped in a `CompletionException`, an `ExecutionException` or a `VTaskExecutionException` is tagged as the failure inside. An anonymous class has no simple name, so its full class name is used. An enum constant is tagged with its enum's name, even when the constant has a body. A counter appears once it has something to count.

`hkj.retry.exhausted` counts whatever the caller then received, a fallback value or a `Left` included. A policy of one attempt, such as `RetryPolicy.fixed(1, delay)`, counts too, though nothing was retried. A failure the policy does not retry is not counted, so an exception under `RetryPolicy.noRetry()` never is. A typed error or HTTP error response is counted even then when the `retryOn` predicate given to `withRetry` selects it, since that predicate decides it, not the policy. A retry stopped with attempts left, by an interrupt or an open circuit, is not counted, but an open circuit's rejection on the last attempt is. For the rejections of a `CircuitBreaker` bean, read `hkj.circuit_breaker.calls`.

The counts cover the whole JVM, so two application contexts in one JVM each count the other's retries. Closing a context stops its counting.

### HkjMetricsEndpoint

A custom actuator endpoint providing a comprehensive snapshot of HKJ configuration and metrics.

#### Endpoint URL

```
GET /actuator/hkj
```

#### Response Structure

```json
{
  "configuration": {
    "web": {
      "eitherPathEnabled": true,
      "validationPathEnabled": true,
      "completableFuturePathEnabled": true,
      "vtaskPathEnabled": true,
      "vstreamPathEnabled": true,
      "defaultErrorStatus": 400
    },
    "jackson": {
      "customSerializersEnabled": true
    }
  },
  "metrics": {
    "either": {
      "successCount": 150,
      "errorCount": 25,
      "totalCount": 175,
      "successRate": 0.857
    },
    "validated": {
      "validCount": 200,
      "invalidCount": 50,
      "totalCount": 250,
      "validRate": 0.800
    },
    "eitherT": {
      "successCount": 0,
      "errorCount": 0,
      "totalCount": 0,
      "successRate": 0.0
    },
    "vtask": {
      "successCount": 340,
      "errorCount": 15,
      "totalCount": 355,
      "successRate": 0.958
    },
    "vstream": {
      "successCount": 120,
      "errorCount": 5,
      "totalCount": 125,
      "successRate": 0.960,
      "abortedCount": 2
    }
  }
}
```

#### Using in Monitoring

```bash
# Check success rates
curl http://localhost:8080/actuator/hkj | jq '.metrics.either.successRate'

# Monitor configuration
curl http://localhost:8080/actuator/hkj | jq '.configuration.web'

# Track all metrics
watch -n 5 'curl -s http://localhost:8080/actuator/hkj | jq .metrics'
```

### HkjAsyncHealthIndicator

Monitors the health of the async thread pool executor used by CompletableFuturePath operations.

#### Health Statuses

| Status | Condition |
|--------|-----------|
| `UP` | Thread pool is healthy, queue has capacity |
| `DOWN` | Thread pool shutdown or queue is full |
| `OUT_OF_SERVICE` | Async executor not configured |

#### Health Response

```json
{
  "status": "UP",
  "components": {
    "hkjAsync": {
      "status": "UP",
      "details": {
        "activeCount": 2,
        "poolSize": 10,
        "corePoolSize": 10,
        "maxPoolSize": 20,
        "queueSize": 5,
        "queueCapacity": 100,
        "queueRemainingCapacity": 95
      }
    }
  }
}
```

#### Details Explained

- **activeCount**: Currently executing tasks
- **poolSize**: Current number of threads in pool
- **corePoolSize**: Minimum number of threads to keep alive
- **maxPoolSize**: Maximum number of threads allowed
- **queueSize**: Number of tasks waiting in queue
- **queueCapacity**: Maximum queue size
- **queueRemainingCapacity**: Available queue slots

### HkjCircuitBreakerHealthIndicator

Reports every `CircuitBreaker` bean in the application, under its bean name. It registers only when the application defines at least one.

#### Health Statuses

| Status | Condition |
|--------|-----------|
| `UP` | No breaker is open; a half-open breaker is letting a trial call through |
| `UP`, or the configured status | A breaker is open |

An open breaker is guarding against a dependency that is failing, which restarting or removing this instance would not mend. Spring Boot answers both `DOWN` and `OUT_OF_SERVICE` with a 503, so by default an open breaker leaves the indicator `UP` and shows only in the details. Set `hkj.actuator.circuit-breaker-open-status` to `OUT_OF_SERVICE` or `DOWN` to fail the health check while a breaker is open.

#### Health Response

```json
{
  "status": "UP",
  "components": {
    "hkjCircuitBreaker": {
      "status": "UP",
      "details": {
        "paymentsBreaker": {
          "status": "OPEN",
          "successfulCalls": 120,
          "failedCalls": 5,
          "rejectedCalls": 17,
          "lastStateChange": "2026-12-06T10:15:30Z"
        }
      }
    }
  }
}
```

### HkjVirtualThreadHealthIndicator

Reports the error rates of `VTaskPath` and `VStreamPath` responses, read from the metrics. It is registered whenever `HkjMetricsService` is.

#### Health Statuses

| Status | Condition |
|--------|-----------|
| `UP` | Neither error rate is above the threshold |
| `DOWN` | The error rate of the tasks, or of the streams, is above the threshold |

The threshold is `hkj.virtual-threads.health-error-threshold`, 0.5 by default.

A stream cut off once its response had started, by its timeout, by its client going away or by the application shutting down, did not fail: an endless stream ends no other way. It counts neither as a success nor as an error here, and shows as `vstream.abortedCount`. The `vstream` figures at `/actuator/hkj` still include it in `errorCount`. A stream that answered 504 is an error in both, as a `VTaskPath` that did is.

#### Health Response

```json
{
  "status": "UP",
  "components": {
    "hkjVirtualThread": {
      "status": "UP",
      "details": {
        "vtask.successCount": 340.0,
        "vtask.errorCount": 15.0,
        "vtask.totalCount": 355.0,
        "vtask.successRate": 0.958,
        "vstream.successCount": 120.0,
        "vstream.errorCount": 5.0,
        "vstream.abortedCount": 12.0,
        "vstream.totalCount": 125.0,
        "vstream.successRate": 0.96
      }
    }
  }
}
```

## Configuration

### Complete Configuration Options

```yaml
hkj:
  # Web configuration
  web:
    either-path-enabled: true
    validation-path-enabled: true
    completable-future-path-enabled: true
    default-error-status: 400

  # Jackson serialisation (property prefix is hkj.json)
  json:
    custom-serializers-enabled: true

  # Actuator integration
  actuator:
    metrics-enabled: true
    circuit-breaker-open-status: UP   # Health status while a breaker is open

# Spring Boot Actuator
management:
  health:
    hkj-async:
      enabled: true   # Requires a user-defined "hkjAsyncExecutor" bean
    hkj-circuit-breakers:
      enabled: true   # Registers only when there is a CircuitBreaker bean
    hkj-virtual-threads:
      enabled: true   # Registers when HKJ metrics are enabled
  endpoints:
    web:
      exposure:
        include: health,info,metrics,hkj
      base-path: /actuator
  endpoint:
    health:
      show-details: always
    metrics:
      enabled: true
```

The `CompletableFuturePath` thread pool itself is not configured by the starter — the application defines its own `Executor` bean (see the example module's `AsyncConfig`) and names it `hkjAsyncExecutor` if the health indicator should monitor it.

### Conditional Configuration

Disable metrics if not needed:

```yaml
hkj:
  actuator:
    metrics-enabled: false  # No HKJ meter will be registered
```

Disable async health checks:

```yaml
management:
  health:
    hkj-async:
      enabled: false  # Health indicator will not be registered
```

## Metrics Details

### Either Metrics

Track success and error rates for synchronous Either operations.

**Use Cases:**
- Monitor API error rates
- Track validation failures
- Identify error patterns

An `Either` or `EitherPath` is counted by what the controller returned, whether it is answered as JSON or as a view. A `Left` is an error whatever its status, so a 404 for a missing user counts towards the error rate. The last query below leaves such an error out.

`error_type` is the simple class name of the `Left`:

- An enum constant takes the name of its enum, so a query that leaves out that name leaves out every constant of the enum.
- A collection takes its own class, not the class of the errors in it: `ArrayList`, or `List12` or `ListN` for a `List.of`.
- An anonymous class has no simple name, so it takes its full one.

`hkj.either.errors` appears once there is an error to count.

**Example Queries:**

```promql
# Prometheus query for Either error rate
sum(rate(hkj_either_invocations_total{result="error"}[5m]))
  /
sum(rate(hkj_either_invocations_total[5m]))

# Track specific error types
sum by (error_type) (hkj_either_errors_total)

# Error rate without an error you expect, such as a missing user
(sum(rate(hkj_either_errors_total{error_type!="UserNotFoundError"}[5m])) or vector(0))
  /
sum(rate(hkj_either_invocations_total[5m]))
```

### Validated Metrics

Track validation success and accumulated error counts.

**Use Cases:**
- Monitor form validation success rates
- Track validation error distributions
- Identify common validation failures

`hkj.validated.error_count` records the `errorCount` of each `Invalid`, as its response body gives it. It appears with the first `Invalid`.

Only a `Validated` or `ValidationPath` that a controller returned is counted. A request that Spring rejects for a failed `@Valid` or constraint annotation is not, since its controller never ran. A controller that takes a `BindingResult` does run, so the `Invalid` it returns is counted.

**Example Queries:**

```promql
# Prometheus query for validation success rate
sum(rate(hkj_validated_invocations_total{result="valid"}[5m]))
  /
sum(rate(hkj_validated_invocations_total[5m]))

# Average errors per invalid validation
rate(hkj_validated_error_count_sum[5m])
  /
rate(hkj_validated_error_count_count[5m])
```

### Legacy Async (EitherT) Metrics

The `hkj.either_t.*` meters (`invocations`, `errors`, `async.duration`, `exceptions`) are registered for dashboard compatibility with earlier releases, and their counts are exposed under the `eitherT` key of `/actuator/hkj`. The current `CompletableFuturePath` handler does not record into them — for live async metrics use the VTask meters below, or record into `HkjMetricsService` manually from your own code.

### VTask Metrics

Track virtual thread async operations with success rates and durations.

**Use Cases:**
- Monitor virtual thread task performance
- Track VTask error rates
- Identify slow virtual thread operations

`error_type` is the simple class name of the exception the task failed with, or `timeout` for a task that ran past its timeout. It does not follow the status: a task that fails keeps its exception's name, even where `hkj.web.vtask-failure-status` is 504. An anonymous class has no simple name, so it takes its full one.

**Example Queries:**

```promql
# Prometheus query for VTask error rate
sum(rate(hkj_vtask_invocations_total{result="error"}[5m]))
  /
sum(rate(hkj_vtask_invocations_total[5m]))

# VTask p95 latency
histogram_quantile(0.95,
  rate(hkj_vtask_duration_seconds_bucket[5m]))

# VTask error type distribution
sum by (error_type) (hkj_vtask_errors_total)
```

The p95 query needs `percentiles-histogram` on for `hkj.vtask.duration`, as [Configure Endpoint](#2-configure-endpoint) shows.

### VStream Metrics

Track SSE streaming operations on virtual threads with element counts.

**Use Cases:**
- Monitor streaming throughput
- Track VStream error rates
- Measure average elements per stream

`error_type` is the simple class name of the exception that ended the stream. A checked exception arrives wrapped, so its type is `VTaskExecutionException`. An anonymous class has no simple name, so it takes its full one. Four types are not exceptions:

- `timeout`: the stream timed out before its response started, and the client got a 504.
- `StreamAborted`: the request timed out later, or completed, before the stream ended.
- `ClientDisconnected`: the client had gone when the stream wrote.
- `ApplicationShutdown`: the application shut down before the stream ended.

A healthy endless stream ends in one of the last three, which `hkj.vstream.aborted` counts as well. Leave them out of an alert, as the last query below does.

**Example Queries:**

```promql
# Prometheus query for VStream success rate
sum(rate(hkj_vstream_invocations_total{result="success"}[5m]))
  /
sum(rate(hkj_vstream_invocations_total[5m]))

# Average elements per stream
rate(hkj_vstream_elements_sum[5m])
  /
rate(hkj_vstream_elements_count[5m])

# VStream error type distribution
sum by (error_type) (hkj_vstream_errors_total)

# Streams that failed, without those that only ended with their request
sum(rate(hkj_vstream_errors_total{error_type!~"StreamAborted|ClientDisconnected|ApplicationShutdown"}[5m]))
```

## Health Checks

### Async Executor Health

The async health indicator monitors thread pool saturation and queue fullness.

#### Healthy State

```json
{
  "status": "UP",
  "details": {
    "activeCount": 3,
    "poolSize": 10,
    "queueRemainingCapacity": 95
  }
}
```

**Indicates:** Thread pool operating normally with available capacity.

#### Warning Signs

```json
{
  "status": "DOWN",
  "details": {
    "activeCount": 20,
    "poolSize": 20,
    "queueSize": 100,
    "queueRemainingCapacity": 0
  }
}
```

**Indicates:** Queue is full, new async operations will be rejected.

**Action:** Increase the pool size or queue capacity on your `hkjAsyncExecutor` bean:

```java
@Bean(name = "hkjAsyncExecutor")
public Executor hkjAsyncExecutor() {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setMaxPoolSize(40);       // Increase max threads
    executor.setQueueCapacity(200);    // Increase queue size
    executor.initialize();
    return executor;
}
```

### Custom Health Checks

You can create custom health indicators for your functional code:

```java
@Component
public class EitherRateHealthIndicator implements HealthIndicator {

    private final HkjMetricsService metricsService;

    @Override
    public Health health() {
        double errors = metricsService.getEitherErrorCount();
        double total = metricsService.getEitherSuccessCount() + errors;

        return Health.up()
            .withDetail("errorRate", total == 0 ? 0.0 : errors / total)
            .withDetail("total", total)
            .build();
    }
}
```

Show this rate, but do not answer `DOWN` on it. The counts run from start-up, cover every controller, and take a 404 as an error, so one missing user could take a new instance out of service. Alert on the rate instead, as [Alerting Rules](#alerting-rules) shows.

## Integration Examples

### Prometheus Integration

#### 1. Add Prometheus Dependency

```xml
<dependency>
    <groupId>io.micrometer</groupId>
    <artifactId>micrometer-registry-prometheus</artifactId>
</dependency>
```

#### 2. Configure Endpoint

```yaml
management:
  endpoints:
    web:
      exposure:
        include: health,info,metrics,prometheus,hkj
  metrics:
    distribution:
      percentiles-histogram:
        hkj.vtask.duration: true
  prometheus:
    metrics:
      export:
        enabled: true
```

The p95 queries, the dashboard panel and the slow-VTask alert need histogram buckets, which a timer publishes only where `percentiles-histogram` is on for it. Without them, the alert never fires.

#### 3. Scrape Configuration

```yaml
# prometheus.yml
scrape_configs:
  - job_name: 'spring-boot-app'
    metrics_path: '/actuator/prometheus'
    static_configs:
      - targets: ['localhost:8080']
```

#### 4. Example Queries

```promql
# Either error rate over time
rate(hkj_either_invocations_total{result="error"}[5m])

# VTask p95 latency
histogram_quantile(0.95,
  rate(hkj_vtask_duration_seconds_bucket[5m]))

# Validated success rate
sum(rate(hkj_validated_invocations_total{result="valid"}[5m]))
  /
sum(rate(hkj_validated_invocations_total[5m]))
```

### Grafana Dashboard

Example Grafana queries for HKJ metrics:

```json
{
  "panels": [
    {
      "title": "Either Success Rate",
      "targets": [
        {
          "expr": "sum(rate(hkj_either_invocations_total{result=\"success\"}[5m])) / sum(rate(hkj_either_invocations_total[5m]))"
        }
      ]
    },
    {
      "title": "VTask Duration (p95)",
      "targets": [
        {
          "expr": "histogram_quantile(0.95, rate(hkj_vtask_duration_seconds_bucket[5m]))"
        }
      ]
    },
    {
      "title": "VStream Elements per Stream (avg)",
      "targets": [
        {
          "expr": "rate(hkj_vstream_elements_sum[5m]) / rate(hkj_vstream_elements_count[5m])"
        }
      ]
    }
  ]
}
```

### Alerting Rules

Set up alerts for critical metrics:

```yaml
# Prometheus alerting rules
groups:
  - name: hkj_alerts
    rules:
      # Alert when Either error rate exceeds 50%. Every Left counts, a 404 included: to leave out
      # one you expect, use the last query under Either Metrics
      - alert: HighEitherErrorRate
        expr: |
          sum(rate(hkj_either_invocations_total{result="error"}[5m]))
            /
          sum(rate(hkj_either_invocations_total[5m])) > 0.5
        for: 5m
        annotations:
          summary: "High Either error rate"
          description: "Either error rate is {{ $value }} (>50%)"

      # Alert when VTask operations are slow
      - alert: SlowVTaskOperations
        expr: |
          histogram_quantile(0.95,
            rate(hkj_vtask_duration_seconds_bucket[5m])) > 5
        for: 5m
        annotations:
          summary: "Slow VTask operations"
          description: "p95 latency is {{ $value }}s (>5s)"
```

## Production Considerations

### Performance Impact

Metrics collection has minimal overhead:

- **Counter increment**: ~5-10 nanoseconds
- **Timer recording**: ~50-100 nanoseconds
- **Memory**: ~1KB per unique metric tag combination

### Tuning Thread Pool

The async pool is your own `hkjAsyncExecutor` bean, so tuning happens in code:

```java
@Bean(name = "hkjAsyncExecutor")
public Executor hkjAsyncExecutor() {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    // Conservative (low traffic):  core 5,  max 10, queue 50
    // Moderate (medium traffic):   core 10, max 20, queue 100
    // Aggressive (high traffic):   core 20, max 50, queue 500
    executor.setCorePoolSize(10);
    executor.setMaxPoolSize(20);
    executor.setQueueCapacity(100);
    executor.setThreadNamePrefix("hkj-async-");
    executor.initialize();
    return executor;
}
```

**Monitoring Guidelines:**

- If `queueRemainingCapacity` often near 0: Increase `queue-capacity`
- If `activeCount` always equals `maxPoolSize`: Increase `max-pool-size`
- If `poolSize` rarely exceeds `corePoolSize`: Decrease `core-pool-size`

### Metrics Retention

Configure Micrometer to limit metric cardinality:

```java
@Configuration
public class MetricsConfig {

    @Bean
    public MeterFilter meterFilter() {
        return MeterFilter.maximumAllowableTags("hkj.either.errors",
            "error_type", 100, MeterFilter.deny());
    }
}
```

### Security

Restrict actuator endpoints in production:

```yaml
management:
  endpoints:
    web:
      exposure:
        include: health,info  # Don't expose metrics in production

# Use Spring Security to protect endpoints
spring:
  security:
    user:
      name: admin
      password: ${ACTUATOR_PASSWORD}
      roles: ACTUATOR_ADMIN
```

```java
@Configuration
public class ActuatorSecurityConfig {

    @Bean
    public SecurityFilterChain actuatorSecurity(HttpSecurity http) throws Exception {
        http
            .securityMatcher(EndpointRequest.toAnyEndpoint())
            .authorizeHttpRequests(authz -> authz
                .requestMatchers(EndpointRequest.to("health")).permitAll()
                .anyRequest().hasRole("ACTUATOR_ADMIN"))
            .httpBasic(Customizer.withDefaults());

        return http.build();
    }
}
```

This chain covers only the actuator endpoints. Spring Boot protects every path by default, but stops once the application defines a `SecurityFilterChain`, so give your other paths a chain of their own.

## Testing

### Testing Metrics Collection

Send the request through Spring MVC. The return value handler does the counting, so a test that calls the controller's method directly counts nothing. This test needs `spring-boot-starter-webmvc-test` on the test classpath.

```java
@SpringBootTest
@AutoConfigureMockMvc
class MetricsIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private MeterRegistry meterRegistry;

    @Test
    void shouldRecordEitherMetrics() throws Exception {
        Counter successes = meterRegistry.counter("hkj.either.invocations", "result", "success");
        // Other tests may have counted in the same application context
        double before = successes.count();

        mockMvc.perform(get("/api/users/1")).andExpect(status().isOk());

        assertThat(successes.count()).isEqualTo(before + 1);
    }
}
```

### Testing Health Indicators

These tests need `spring-boot-starter-webmvc-test` on the test classpath, which brings `spring-boot-resttestclient`.

```java
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class HealthCheckIntegrationTest {

    @Autowired
    private RestTestClient client;

    @Test
    void shouldReportAsyncHealthAsUp() {
        Map<String, Object> health = client.get().uri("/actuator/health")
                .exchange()
                .expectStatus().isOk()
                .expectBody(Map.class)
                .returnResult()
                .getResponseBody();

        assertThat(health.get("status")).isEqualTo("UP");

        Map<String, Object> components = (Map) health.get("components");
        Map<String, Object> hkjAsync = (Map) components.get("hkjAsync");
        assertThat(hkjAsync.get("status")).isEqualTo("UP");
    }
}
```

### Testing Custom Endpoint

```java
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class HkjEndpointIntegrationTest {

    @Autowired
    private RestTestClient client;

    @Test
    void shouldExposeHkjMetrics() {
        Map<String, Object> body = client.get().uri("/actuator/hkj")
                .exchange()
                .expectStatus().isOk()
                .expectBody(Map.class)
                .returnResult()
                .getResponseBody();

        assertThat(body).containsKeys("configuration", "metrics");

        Map<String, Object> metrics = (Map) body.get("metrics");
        assertThat(metrics).containsKeys("either", "validated", "eitherT");
    }
}
```

## Troubleshooting

### Metrics Not Appearing

**Problem:** `/actuator/metrics` doesn't show HKJ metrics

**Solutions:**
1. Check metrics are enabled:
   ```yaml
   hkj:
     actuator:
       metrics-enabled: true
   ```

2. Verify HkjMetricsService bean exists. It needs a `MeterRegistry` bean, as [HkjMetricsService](#hkjmetricsservice) says:
   ```java
   @Autowired(required = false)
   private HkjMetricsService metricsService;

   assertThat(metricsService).isNotNull();
   ```

3. Ensure return value handlers are processing:
   ```java
   // Check handler is registered
   @Autowired
   private RequestMappingHandlerAdapter adapter;

   boolean hasEitherHandler = adapter.getReturnValueHandlers().stream()
       .anyMatch(h -> h instanceof EitherPathReturnValueHandler);
   ```

### Health Check Always DOWN

**Problem:** `hkjAsync` always shows DOWN status

**Solutions:**
1. Check the indicator is enabled and the executor bean exists — the indicator only registers
   when the application defines an `Executor` bean named `hkjAsyncExecutor` (a
   `ThreadPoolTaskExecutor` exposes full pool statistics; other executor types report `UP` with a
   `type` detail):
   ```yaml
   management:
     health:
       hkj-async:
         enabled: true
   ```

2. Verify executor bean:
   ```java
   @Autowired(required = false)
   @Qualifier("hkjAsyncExecutor")
   private ThreadPoolTaskExecutor executor;

   assertThat(executor).isNotNull();
   assertThat(executor.getThreadPoolExecutor()).isNotNull();
   ```

### HKJ Endpoint Returns 404

**Problem:** `/actuator/hkj` returns 404 Not Found

**Solutions:**
1. Expose the endpoint:
   ```yaml
   management:
     endpoints:
       web:
         exposure:
           include: hkj  # Add hkj to exposed endpoints
   ```

2. Check endpoint is registered:
   ```bash
   curl http://localhost:8080/actuator | jq '.._links.hkj'
   ```

## Summary

The higher-kinded-j Actuator integration provides:

- **Comprehensive metrics** for Either, Validated, VTask, VStream, and EffectBoundary
- **Health monitoring** for async thread pools
- **Custom endpoint** for configuration and metrics snapshots
- **Micrometer integration** for export to monitoring systems
- **Production-ready** with security and performance considerations
- **Testing support** with comprehensive test examples

For more information:
- [Main Documentation](README.md)
- [Web Integration](WEB.md)
- [Security Integration](SECURITY.md)
- [Spring Boot Actuator Docs](https://docs.spring.io/spring-boot/docs/current/reference/html/actuator.html)
- [Micrometer Docs](https://micrometer.io/docs)
