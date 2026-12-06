# Unreleased: 0.7.0

_Not released yet: these changes are on `main`, and the `latest` book describes them._

To try them, depend on `0.7.0-SNAPSHOT` from the snapshots repository, as [Gradle SNAPSHOT Configuration](../tooling/manual_setup.md#gradle-snapshot-configuration) shows.

~~~admonish info title="At a glance"
- **Nothing has changed since 0.6.0 yet.** The [0.6.0 notes](v0_6_0.md) describe the latest release.
~~~

---

## Mapping {#mapping}

---

## Optics {#optics}

---

## Effect Paths {#effect-paths}

---

## Spring {#spring}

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
- **A configured status outside 100 to 999 stops the application at startup** ([#1659](https://github.com/higher-kinded-j/higher-kinded-j/issues/1659)). A typo in `hkj.web.error-status-mappings`, or in a property that holds one status such as `hkj.web.try-failure-status`, used to start cleanly and nothing reported it until that response was first written. The context now fails, naming the key and the value. A custom `ErrorStatusCodeStrategy` that answers outside the range fails the response instead, naming the error type, as a resolver's answer already did. See [Error Status Mapping](../spring/spring_boot_integration.md#error-status-mapping).

### What stops a build that compiled {#build-changes}

| Area | Now fails the build | Do this | Issue |
|---|---|---|---|

### Deprecated for removal in 0.8.0 {#deprecated}

| Deprecated | Replacement | Recipe |
|---|---|---|

---

**Previous:** [Upgrading](upgrading.md)
**Next:** [v0.6.0](v0_6_0.md)
