# Unreleased: 0.7.0

_Not released yet: these changes are on `main`, and the `latest` book describes them._

To try them, depend on `0.7.0-SNAPSHOT` from the snapshots repository, as [Gradle SNAPSHOT Configuration](../tooling/manual_setup.md#gradle-snapshot-configuration) shows.

~~~admonish info title="At a glance"
- **A retry can wait as long as the failure asks**, such as a server's `Retry-After` or an open circuit's time left, where it used to follow its backoff schedule.
- **A list or set that `Monoids` and `Semigroups` combine cannot be changed**, so a change to one no longer shows in every value that shares it.
- **A configured HTTP status outside 100 to 999 stops the application at startup**, where it used to wait for the first response that needed it.
~~~

---

## Mapping {#mapping}

---

## Optics {#optics}

---

## Effect Paths {#effect-paths}

- **A retry can wait as long as the failure asks** ([#800](https://github.com/higher-kinded-j/higher-kinded-j/issues/800)). `RetryPolicy.delayFrom(RetryAfterHint::read)` waits for a server's `Retry-After` or an open circuit's time left instead of the backoff, capped at `maxDelay`. A typed `withRetry` reads a wait from a `Left`, and `RetryEvent.delaySource()` tells a listener which set the wait. See [Letting the Failure Choose the Delay](../resilience/retry.md#letting-the-failure-choose-the-delay).

---

## Spring {#spring}

- **The HTTP client keeps the `Retry-After` of an error body it cannot decode** ([#800](https://github.com/higher-kinded-j/higher-kinded-j/issues/800)). `ResponseErrorDecodeException` carries the header, so `RetryPolicy.delayFrom(RetryAfterHint::read)` waits as long as the server asks. A custom decoder keeps it by building the exception with `new ResponseErrorDecodeException(response, cause)`. See [Resilience with `VTaskPath`](../spring/declarative_http_clients.md#resilience-with-vtaskpath).
- **A status outside 100 to 999 stops the application at startup** ([#1659](https://github.com/higher-kinded-j/higher-kinded-j/issues/1659)). A typo in `hkj.web.error-status-mappings`, or in a property that holds one status, used to start cleanly and go unreported. The context now fails, naming the key and the value. A custom `ErrorStatusCodeStrategy` outside the range fails the response, naming the error type. See [Error Status Mapping](../spring/spring_boot_integration.md#error-status-mapping).

---

## Testing {#testing}

---

## Build and tooling {#build-and-tooling}

---

## Documentation {#documentation}

---

## Upgrading from 0.6.0 {#upgrading}

### Before you upgrade {#before-you-upgrade}

### What a running program can notice {#runtime-changes}

- **A list or set that `Monoids.list()`, `Monoids.set()`, `Semigroups.list()` or `Semigroups.set()` combines cannot be changed** ([#1700](https://github.com/higher-kinded-j/higher-kinded-j/issues/1700)). A change to one, such as `path.written().add(...)` after a `via`, showed in every value that shared it. It now throws `UnsupportedOperationException`, as does the set from `SelectiveAnalyzer.collectPossibleEffects`. Copy first, or append with `tell`.
- **A configured status outside 100 to 999 stops the application at startup** ([#1659](https://github.com/higher-kinded-j/higher-kinded-j/issues/1659)). This covers every entry of `hkj.web.error-status-mappings`, `hkj.web.either.default-error-status` and its legacy alias, and each handler's own status: `hkj.web.maybe-nothing-status`, `hkj.web.try-failure-status`, `hkj.web.validation-invalid-status`, `hkj.web.validation-field-error-status`, `hkj.web.io-failure-status`, `hkj.web.async-failure-status`, `hkj.web.vtask-failure-status`, `hkj.web.vstream-failure-status` and `hkj.web.free-path-failure-status`, even a value no response ever reached. Correct the value, or take it out so the default applies.
- **`RetryPolicy.fixed` caps a wait at 5 minutes, not at its own delay** ([#800](https://github.com/higher-kinded-j/higher-kinded-j/issues/800)). Its `maxDelay()` is now 5 minutes, or the delay when longer, so a `Retry-After` can ask for more. A `withBackoffMultiplier` over 1 now grows its waits, and a longer `withInitialDelay` now sets every wait, up to that cap. To keep the old cap, add `.withMaxDelay(delay)`.
- **`RetryEvent` has a fifth component, `delaySource`** ([#800](https://github.com/higher-kinded-j/higher-kinded-j/issues/800)). Its `toString` and `equals` include it, and so does a serialiser that writes record components, such as Jackson. An event from a policy without `delayFrom` names `BACKOFF`.
- **`CircuitOpenException` and `RetryEvent` refuse a null** ([#800](https://github.com/higher-kinded-j/higher-kinded-j/issues/800)). Building either with a null argument now throws `NullPointerException`, naming the argument. The library never passes one, so only code that builds them itself can notice.

### What stops a build that compiled {#build-changes}

| Area | Now fails the build | Do this | Issue |
|---|---|---|---|
| Effect Paths | A record pattern that takes `RetryEvent` apart into four components | Add a fifth, for `delaySource` | [#800](https://github.com/higher-kinded-j/higher-kinded-j/issues/800) |

### Deprecated for removal in 0.8.0 {#deprecated}

| Deprecated | Replacement | Recipe |
|---|---|---|

---

**Previous:** [Upgrading](upgrading.md)
**Next:** [v0.6.0](v0_6_0.md)
