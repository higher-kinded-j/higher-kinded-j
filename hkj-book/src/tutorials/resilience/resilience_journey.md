# Resilience Patterns Tutorials

These tutorials guide us through building fault-tolerant applications with higher-kinded-j's resilience patterns.

**Tutorials**: 4 | **Exercises**: 25
<!-- exercises: resilience/Tutorial01_PathResilience resilience/Tutorial02_CircuitBreaker resilience/Tutorial03_RetryBulkheadResilience resilience/Tutorial04_Saga -->

~~~admonish tip title="Where This Fits in the Bigger Picture"
The [One Line, Six Layers](../../hkts/one_line_six_layers.md) anchor uses `Either` short-circuiting to handle a single failure cleanly. This journey covers the patterns we reach for once one failure is not the whole story: retries, timeouts, downstream-protection, multi-step compensations. Reference material lives under [Resilience Patterns](../../resilience/ch_intro.md) in the Effect chapter.
~~~

## Prerequisites

Before starting, we should be comfortable with:
- `VTask` basics (creating, running, composing)
- The Effect Path API (`VTaskPath`, `VStreamPath`)
- Basic error handling (`handleError`, `recover`)

## Tutorial Track

### Tutorial 1: Path API Resilience

Add a retry, a circuit breaker and a fallback to a call as steps in its chain, and see what the wrong order costs.

**Exercises:**
1. `VTaskPath.withRetry()` with a `RetryPolicy`
2. `VTaskPath.catching()`, `.asMaybe()`, `.asTry()` typed error wrapping
3. `VTaskPath.withCircuitBreaker()` in a fluent chain
4. `VStreamPath.recover()`, a value in place of a failed element
5. `VStreamPath.mapTask()`, which runs a task for each element
6. `VTaskContext` Layer 2 resilience: `.withCircuitBreaker()`, `.retry()`
7. Diagnostic: the breaker goes inside the retry, or it misses most of the failures

**File:** `Tutorial01_PathResilience.java`

### Tutorial 2: Circuit Breaker

Learn to protect services from cascading failures with the circuit breaker pattern.

**Exercises:**
1. Create a circuit breaker with custom configuration
2. Protect a VTask with the circuit breaker
3. Observe the circuit opening after threshold failures
4. Handle `CircuitOpenException`
5. Use `protectWithFallback` for graceful degradation
6. Monitor circuit breaker metrics

**File:** `Tutorial02_CircuitBreaker.java`

### Tutorial 3: Retry, Bulkhead & Combined Resilience

Learn VTask-native retry, concurrency limiting, and combining multiple patterns.

**Exercises:**
1. Use `Retry.retryTask` with a `RetryPolicy`
2. Monitor retries with `RetryEvent`
3. Create a `Bulkhead` to limit concurrency
4. Compose patterns with `ResilienceBuilder`
5. Use convenience methods from `Resilience`

**File:** `Tutorial03_RetryBulkheadResilience.java`

### Tutorial 4: Saga

Learn to coordinate multi-step operations with automatic compensation on failure.

**Exercises:**
1. Create a simple saga with compensation
2. Chain saga steps with dependent data
3. Verify compensation on failure
4. Use `SagaBuilder` for complex workflows
5. Handle saga errors with `runSafe()`

**File:** `Tutorial04_Saga.java`

## Running Tutorials

```bash
# Run tutorial exercises (expected to fail until completed)
./gradlew :hkj-examples:tutorialTest

# Run solutions to verify they work
./gradlew :hkj-examples:test
```

## Solutions

Each tutorial has a corresponding solution file under `hkj-examples/src/test/java/org/higherkindedj/tutorial/solutions/resilience/`. Try to complete the exercises on your own before checking the solutions.

| Tutorial | Solution File |
|----------|--------------|
| `Tutorial01_PathResilience.java` | `solutions/resilience/Tutorial01_PathResilience_Solution.java` |
| `Tutorial02_CircuitBreaker.java` | `solutions/resilience/Tutorial02_CircuitBreaker_Solution.java` |
| `Tutorial03_RetryBulkheadResilience.java` | `solutions/resilience/Tutorial03_RetryBulkheadResilience_Solution.java` |
| `Tutorial04_Saga.java` | `solutions/resilience/Tutorial04_Saga_Solution.java` |

---

**Previous:** [ForPath Parallel](../expression/forpath_parallel_journey.md)
**Next:** [Capstone: One Line, Six Layers Grows Up](../capstone/capstone_journey.md)
