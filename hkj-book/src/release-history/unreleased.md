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

### What stops a build that compiled {#build-changes}

| Area | Now fails the build | Do this | Issue |
|---|---|---|---|

### Deprecated for removal in 0.8.0 {#deprecated}

| Deprecated | Replacement | Recipe |
|---|---|---|

---

**Previous:** [Upgrading](upgrading.md)
**Next:** [v0.6.0](v0_6_0.md)
