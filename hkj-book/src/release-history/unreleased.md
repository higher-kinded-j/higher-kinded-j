# Unreleased: 0.7.0

_Not released yet: these changes are on `main`, and the `latest` book describes them._

To try them, depend on `0.7.0-SNAPSHOT` from the snapshots repository, as [Gradle SNAPSHOT Configuration](../tooling/manual_setup.md#gradle-snapshot-configuration) shows.

~~~admonish info title="At a glance"
- **A list or set that `Monoids` and `Semigroups` combine cannot be changed**, so a change to one no longer shows in every value that shares it.
- **A configured HTTP status outside 100 to 999 stops the application at startup**, where it used to wait for the first response that needed it.
~~~

---

## Mapping {#mapping}

---

## Optics {#optics}

---

## Effect Paths {#effect-paths}

---

## Spring {#spring}

- **A status outside 100 to 999 stops the application at startup** ([#1659](https://github.com/higher-kinded-j/higher-kinded-j/issues/1659)). A typo in `hkj.web.error-status-mappings`, or in a property that holds one status, used to start cleanly and go unreported. The context now fails, naming the key and the value. A custom `ErrorStatusCodeStrategy` outside the range fails the response, naming the error type. See [Error Status Mapping](../spring/spring_boot_integration.md#error-status-mapping).
- **A failure that declares a 4xx status is logged below ERROR** ([#1658](https://github.com/higher-kinded-j/higher-kinded-j/issues/1658)). Every failure handler used to write the failure and its stack trace at ERROR, whatever status it was written with. A failure written with a 4xx, whether it declared that status or the handler is configured with one, is now a single WARN line naming its type, its message and the status, with no stack trace. A 5xx stays at ERROR with its stack trace, and each failure is still counted in the metrics. See [Logging a failure](../spring/spring_boot_integration.md#logging-a-failure).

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
- **A failure written with a 4xx status is logged below ERROR** ([#1658](https://github.com/higher-kinded-j/higher-kinded-j/issues/1658)). It is one WARN line with no stack trace, where it used to be an ERROR with one, so a log alert that counted those ERROR lines no longer sees them. Watch WARN, or count the metrics the handlers already record, if such failures must still alert. A 5xx is unchanged.

### What stops a build that compiled {#build-changes}

| Area | Now fails the build | Do this | Issue |
|---|---|---|---|

### Deprecated for removal in 0.8.0 {#deprecated}

| Deprecated | Replacement | Recipe |
|---|---|---|

---

**Previous:** [Upgrading](upgrading.md)
**Next:** [v0.6.0](v0_6_0.md)
