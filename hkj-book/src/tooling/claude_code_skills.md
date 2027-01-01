# Claude Code Skills: In-Editor Guidance for HKJ

~~~admonish info title="What You'll Learn"
- What Claude Code skills are and how they help with HKJ development
- How to install skills into your project with one command
- Which folder each coding agent reads skills from, and how to install into each
- How to tell which release your installed skills describe
- What each of the eight HKJ skills covers
- How skills trigger automatically and how to invoke them directly
~~~

---

## What Is Claude Code?

[Claude Code](https://docs.anthropic.com/en/docs/claude-code) is an AI coding assistant from Anthropic that runs in your terminal, IDE (VS Code, JetBrains), or browser. You describe what you want to do in natural language, and Claude reads your code, suggests changes, runs commands, and answers questions about your codebase.

**Skills** are project-specific knowledge files that teach Claude about the libraries and patterns used in your project. Without skills, Claude relies on general knowledge. With HKJ skills installed, Claude understands the Effect Path API, Focus DSL, effect handlers, and the library's idioms well enough to give accurate, library-specific guidance.

---

## What It Looks Like

With HKJ skills installed, you can ask Claude questions in natural language and get answers grounded in the library's actual API:

```
You: I have a method that returns null when a user isn't found,
     and throws an exception when validation fails. How should
     I model this with HKJ?

Claude: Use EitherPath with a sealed error hierarchy:

        sealed interface UserError {
            record NotFound(String id) implements UserError {}
            record ValidationFailed(List<String> errors) implements UserError {}
        }

        public EitherPath<UserError, User> findUser(String id) {
            return Path.maybe(repository.findById(id))
                .toEitherPath(new UserError.NotFound(id))
                .via(user -> validateUser(user)
                    .mapError(UserError.ValidationFailed::new));
        }
```

The `hkj-guide` skill triggers automatically because the question mentions error handling patterns that match its description keywords. Claude knows the `Path` factory methods, the `toEitherPath` conversion, and the `via`/`mapError` chaining patterns because the skill provides that reference material.

Other examples of questions the skills handle:

- *"Generate lenses for my Order record"* triggers `hkj-optics`
- *"Map my Customer record to a CustomerDto"* triggers `hkj-mapping`
- *"How do I write a test interpreter for my effect algebra?"* triggers `hkj-effects`
- *"How do I return Either from a Spring controller?"* triggers `hkj-spring`
- *"Where should I call unsafeRun?"* triggers `hkj-arch`

---

## Prerequisites

You need Claude Code installed in your development environment. Choose one:

- **Terminal**: Install the [Claude Code CLI](https://docs.anthropic.com/en/docs/claude-code)
- **VS Code**: Install the Claude Code extension from the marketplace
- **JetBrains**: Install the Claude Code plugin from the JetBrains marketplace

Skills are project-level files that live in your repository's `.claude/skills/` directory. Once installed, they are available to anyone on the team who uses Claude Code with the project. Other coding agents read the same skills from other folders, which the build can install into too, as [Skills for Other Coding Agents](#other-agents) says.

---

## Installing Skills

### Gradle

The HKJ Gradle plugin bundles all eight skills. Install them with a single task:

```bash
./gradlew hkjInstallSkills
```

This copies the skill files from the plugin into `.claude/skills/` at the root of your build, the directory holding the settings file (`settings.gradle` or `settings.gradle.kts`). Every project that applies the plugin has its own `hkjInstallSkills` task, and each installs into that same directory. An install writes only the files that differ, so a multi-project build holds one copy: the first install brings it up to date, and the rest find nothing to do. An included build is a build of its own, so it installs into its own root.

To install automatically during every build, enable the `skills` property in the extension DSL:

```gradle
hkj {
    skills = true
}
```

When `skills` is `true` in a project, its install runs before its `classes` task, so the skills stay up to date when you upgrade the plugin. The install logs a line only when it changes something.

### Maven

The HKJ Maven plugin provides an equivalent goal:

```bash
mvn hkj:install-skills
```

It installs into `.claude/skills/` at the root of the build, once however many modules the build has. Maven takes the root to be the directory holding `.mvn`, or else the directory of the POM it starts from. So give a multi-module project a `.mvn` directory: without one, a build started from a module's directory installs into that module, whether it runs the goal or `<skills>true</skills>` runs it. A root POM that does not apply the plugin needs it in its `<pluginManagement>`, or Maven cannot find the goal there.

To install them during every build instead, set `skills` in the plugin's `<configuration>`:

```xml
<configuration>
    <skills>true</skills>
</configuration>
```

### Skills for Other Coding Agents {#other-agents}

The skills use the open `SKILL.md` format, so other coding agents read them too, each from its own folders. Each agent's own documentation, linked here, is the authority, since these folders have moved between its releases:

| Agent | Project folders it reads skills from |
|-------|--------------------------------------|
| [Claude Code](https://code.claude.com/docs/en/skills) | `.claude/skills` |
| [GitHub Copilot](https://docs.github.com/en/copilot/concepts/customizations/agent-skills) | `.github/skills`, `.claude/skills` and `.agents/skills` |
| [Cursor (Grok Build)](https://docs.grok.com/build/agents-window/skills), in its Agents Window | `.cursor/skills` and `.agents/skills`, and `.claude/skills` and `.codex/skills` for compatibility |
| [Codex](https://learn.chatgpt.com/docs/build-skills) | `.agents/skills` |
| [Gemini CLI](https://github.com/google-gemini/gemini-cli/blob/main/docs/cli/skills.md) | `.gemini/skills` and `.agents/skills` |
| [Antigravity](https://antigravity.google/docs/skills) | `.agents/skills` |

So the default, `.claude/skills`, reaches Claude Code, Copilot and Cursor, and `.agents/skills` reaches every agent here but Claude Code. A team that also uses Codex, Gemini CLI or Antigravity names both folders, and each gets its own copy, with its own stamp:

```gradle
hkj {
    skills = true
    skillsDirs = ['.claude/skills', '.agents/skills']   // listOf(...) in build.gradle.kts
}
```

```xml
<configuration>
    <skills>true</skills>
    <skillsDirs>
        <skillsDir>.claude/skills</skillsDir>
        <skillsDir>.agents/skills</skillsDir>
    </skillsDirs>
</configuration>
```

Copilot and Cursor read both folders, so they may list each HKJ skill twice. Each listed skill's description takes room in the agent's context, and a second copy doubles that. The default stays `.claude/skills` alone for that reason, and so that a build adds no second folder to a repository unless it asks. A team with no Claude Code user can name `.agents/skills` alone. A build that names other folders still checks `.claude/skills`, where an older plugin installed, and says when a copy there has fallen behind. Add `.claude/skills` back to `skillsDirs` to keep that copy current, or remove its `hkj-*` directories.

In a Gradle multi-project build, each project installs into and reports on the folders its own `hkj` block names, so give every project that applies the plugin the same `skillsDirs`, as a convention plugin does. Maven installs into and reports on every folder any module names.

### Telling an Agent Which Release to Write For {#agents-md}

Codex, Copilot, Cursor and Antigravity read an `AGENTS.md` at the root of the project, and Gemini CLI does when its `context.fileName` setting names it. Claude Code reads it only when the project has no `CLAUDE.md` or `CLAUDE.local.md`, so a project with one imports it there, with a line `@AGENTS.md`. These lines tell an agent which release to write for, and where that release's documentation is:

```markdown
## Higher-Kinded-J

This project uses Higher-Kinded-J (HKJ). Write for the HKJ release this build uses, not the newest one you know: the `version` in the `hkj` block or the plugin's `<configuration>` if set, else the HKJ plugin's version, or the `hkj-core` version in a build without the plugin.
That release's documentation index is https://higher-kinded-j.github.io/vX.Y.Z/llms.txt, with the release in place of X.Y.Z. For a -SNAPSHOT version, use https://higher-kinded-j.github.io/latest/llms.txt, which follows the main branch.
The hkj-* skills in .claude/skills or .agents/skills describe the release their .hkj-skills-version file names.
```

The plugins leave `AGENTS.md` to you: it is your file, and a plugin writing into it would have to merge with your edits.

### Manual Installation

If you are not using either build plugin, copy skills directly from the repository:

```bash
# Pin to your release: `main` tracks the unreleased snapshot, whose skills describe
# APIs your version does not have. The build plugins always install the matching set.
HKJ_VERSION=0.6.0   # the Higher-Kinded-J release your build depends on
git clone --depth 1 --branch "v$HKJ_VERSION" https://github.com/higher-kinded-j/higher-kinded-j.git /tmp/hkj-skills
cp -r /tmp/hkj-skills/.claude/skills/hkj-* .claude/skills/
rm -rf /tmp/hkj-skills
```

### Verifying Installation

From the root of your build, list the skills in each folder the build names:

```bash
ls .claude/skills/hkj-*/SKILL.md   # by default, or if skillsDirs names it
ls .agents/skills/hkj-*/SKILL.md   # if skillsDirs names it
```

Each folder should hold eight `SKILL.md` files, and a `.hkj-skills-version` naming the Higher-Kinded-J release they describe. The diagnostics task (`./gradlew hkjDiagnostics` or `mvn hkj:diagnostics`) reports whether `skills` is on, and if it is, the folders it installs into.

---

## The Eight Skills

| Skill | What It Helps With | Invoke Directly |
|-------|--------------------|-----------------|
| `hkj-guide` | Choosing Path types, project setup, migrating imperative code, fixing compiler errors | `/hkj-guide` |
| `hkj-optics` | `@GenerateLenses`, `@GenerateFocus`, Focus DSL, deep immutable updates, external type import, `Edits`, `ValidatedPrism` | `/hkj-optics` |
| `hkj-mapping` | `@GenerateMapping` (record <-> DTO), `@GenerateMerge`, `@GenerateAssembly`, `@GenerateErrorEnvelope` | `/hkj-mapping` |
| `hkj-effects` | `@EffectAlgebra`, Free monad programs, interpreters, `EffectBoundary`, mock-free testing | `/hkj-effects` |
| `hkj-bridge` | Combining effects with optics: `.focus()` on paths, `toEitherPath()`, unified pipelines | `/hkj-bridge` |
| `hkj-spring` | Spring Boot starter, `Either`/`Validated` responses, `@EnableEffectBoundary`, `@Interpreter` beans | `/hkj-spring` |
| `hkj-arch` | Functional core / imperative shell design, boundary placement, domain modelling with Java 25 | `/hkj-arch` |
| `hkj-test` | AssertJ assertion helpers for HKJ types (including VTaskPath / VStreamPath / VTaskContext and Kind-narrowing wrappers for List / OptionalKind / Stream / Id), transformer assertion unwrappers, law checks for type classes and optics, JEP 511 module imports | `/hkj-test` |

### How Skills Trigger

Skills trigger in two ways:

1. **Automatically**: Claude matches your question against each skill's keyword description and loads the most relevant one. For example, asking about `@GenerateLenses` triggers `hkj-optics` because those keywords appear in its description.

2. **Directly**: Type `/hkj-guide` (or any skill name) at the Claude prompt to load a specific skill. This is useful when you know which domain you need help with.

The `hkj-guide` skill serves as a navigator. If you are unsure which skill you need, start with `/hkj-guide` and it will suggest the appropriate domain skill.

---

## What Each Skill Contains

Each skill provides condensed reference material optimised for Claude to use when answering your questions:

**hkj-guide** provides a Path type decision tree, creation/extraction cheatsheet for all Path types (including `VResultPath` and `EitherOrBothPath`), operator quick reference (`map`, `via`, `recover`, `mapError`, `focus`), type conversion matrix, ForPath comprehension entry points, `NonEmptyList`, the open-arity accumulating assembly (`fields()` / `accumulate()`), and Gradle/Maven setup instructions. Supporting files cover migration recipes (try/catch to TryPath, Optional to MaybePath, etc.), service layer patterns, and resilience patterns, now led by the path-native combinators (`withRetry`, `withTimeout`, `withCircuitBreaker`, `withBulkhead`) and the railway-aware semantics of `VResultPath`, where a typed `Left` is never retried and never trips the breaker.

**hkj-optics** provides an annotation reference table, step-by-step Focus DSL walkthrough, FocusPath/AffinePath/TraversalPath hierarchy, optic-path labelling (`segments()` / `pathString()`), collection navigation (`.each(Each)`, `.some(Affine)`, `.via(FocusPaths.listAt(i))`, `.nullable()`), the `Edits` multi-edit builder with `Update<S>`, `ValidatedPrism` for parse-don't-validate boundaries, and external type import with `@ImportOptics` and `@OpticsSpec`. Supporting files cover the full optic composition matrix, a cookbook of recipes, container type support (26 types across JDK, Eclipse Collections, Guava, Vavr, Apache Commons), and indexed optics.

**hkj-mapping** covers the compile-time data-assembly generators: `@GenerateMapping` for bidirectional record <-> DTO mapping (spec interfaces, `@MapField` renames, `ValidatedPrism` leaves, derived wire fields, `@OptionalBridge` for a nullable wire component, elementwise lifting through `List`, `Set`, reference arrays, `Optional` and `Map`, nested and recursive records), `@GenerateMerge` for building one target from N sources, `@GenerateAssembly` for staged validated construction, and `@GenerateErrorEnvelope` for sealed error hierarchies with a typed context record. The unifying rule it teaches: `build` is total, `parse` is fallible and accumulates every `FieldError`. A supporting file walks through a complete DTO boundary, including law-checking the round-trip with `MappingLaws`.

**hkj-effects** provides the `@EffectAlgebra` pattern (sealed interface + CPS records), what the annotation processor generates, `@ComposeEffects` wiring, interpreter implementation guide, `EffectBoundary` and `TestBoundary` usage, and program analysis. Supporting files walk through the payment processing example, interpreter patterns (production, test, audit), and Free monad basics.

**hkj-bridge** covers both bridging directions (optics to effects via `toXxxPath()`, effects to optics via `.focus()`), a behaviour table showing what happens for each effect type when an AffinePath focus is absent, and four practical pipeline patterns. A supporting file provides the full capstone example (before/after comparison).

**hkj-spring** covers the starter setup, controller return types (`Either`, `Validated`, `CompletableFuturePath`, `VTaskPath`, `VStreamPath`, `FreePath`), HTTP status code mapping, the `EffectBoundary` adoption ladder (Levels 0-5), `@Interpreter` beans with profile switching, `@EnableEffectBoundary` auto-wiring, and `@EffectTest` test slices. A supporting file walks through the example application.

**hkj-arch** covers the functional core / imperative shell pattern, how Java 25 features (records, sealed interfaces, pattern matching, virtual threads) enable it, mapping HKJ types to core vs shell, boundary design (where to call `.run()` and `.unsafeRun()`), `EffectBoundary` as the named boundary, testing without mocks, and common anti-patterns. Supporting files provide before/after architecture examples and domain modelling patterns.

**hkj-test** covers picking the right assertion class for a given HKJ subject (a 26-row decision table from `Either` through to `Free`, `EitherF`, the Path/context wrappers `VTaskPath` / `VStreamPath` / `VTaskContext`, and the Kind-narrowing wrappers `ListAssert` / `OptionalKindAssert` / `StreamAssert` / `IdAssert`), idioms grouped by type-shape (discriminated unions, `Lazy`, Reader/Writer/State, IO/VTask/VStream, transformers), the transformer-unwrapper pattern, the law checks for type class instances, optics and mappings, the Java 25 `import module org.higherkindedj.test;` shortcut, and common mistakes (forgetting `whenExecuted()` / `whenRun()`, reusing a stateful assertion, omitting the unwrap function). A supporting file describes the `AssertContract<S, A>` pattern for users writing their own AssertJ extensions.

---

## Updating Skills {#updating-skills}

Skills are versioned with the build plugin. Each install writes a stamp into each folder, such as `.claude/skills/.hkj-skills-version`, naming the release the skills describe:

```properties
# The Higher-Kinded-J release the hkj-* skills in this directory describe.
# The HKJ build plugin writes this file each time it installs them.
version=0.6.0
```

With `skills = true` in the Gradle extension, each build that runs a project's `classes` task, as `build` and `test` do, also installs whatever differs from the plugin's skills. With `<skills>true</skills>` in the Maven plugin's configuration, each build that compiles does. At the end of each build, the plugin reads the stamp in each folder and tells you when the skills there are out of step: Gradle before its `BUILD SUCCESSFUL` line, Maven after its build summary. A build whose own install brought them up to date has nothing to say.

| The plugin finds | It says |
|------------------|---------|
| Skills stamped with its own release | Nothing |
| Skills stamped with another release, older or newer | A warning naming both releases and the task to run |
| HKJ skills with no stamp | One line suggesting a reinstall |

Skills installed by hand, or by an older plugin, carry no stamp. Re-run the install to bring them up to date:

```bash
# Gradle
./gradlew hkjInstallSkills

# Maven
mvn hkj:install-skills
```

The skills describe the plugin's own release, which is the library's too unless the build sets `version` in the `hkj` block, or in the Maven plugin's `<configuration>`, to another. The stamp then matches the plugin and says nothing, so keep the plugin and the library on one release.

### Removing Copies in Modules {#copies-in-modules}

The plugins install only into the folders the build names from its root, and never delete a copy anywhere else. An older plugin installed a copy into each module, and nothing updates those copies, so they drift from the release you build with. Claude Code reads a module's own skills while it works in that module, so a stale copy can mislead it. Each build names every copy stamped with another release or none, in any module an older plugin could have installed into. Gradle checks each module that applies the plugin. Maven checks every module of the reactor, since an older `mvn hkj:install-skills`, run over a reactor, ran in each. Install the skills at the root first, if it holds none, then list the copies from the root of your project:

```bash
find . -path ./.claude -prune -o -path '*/.claude/skills/hkj-*' -prune -print
```

For another folder the build names, such as `.agents/skills`, put its name in place of `.claude/skills` and `.claude`.

It also lists an included build's own copy, and any folder the build installs into on purpose, one that `skillsDirs` names inside a module or a task's `outputDir` points to: keep those. Remove the rest, with `git rm -r` if you commit your skills.

---

## Version Control

Commit each folder the build installs into, `.claude/skills/` by default, to your repository. This ensures every team member gets the same skill set when they use Claude Code with the project, without needing to run the install task individually.

Add to `.gitignore` only if your team prefers not to commit generated files. In that case, each developer runs the install task after cloning.

---

~~~admonish info title="Key Takeaways"
* **Skills are project-level knowledge files** that teach Claude Code about HKJ's API and patterns
* **Eight skills** cover the library's major domains, from basic Path selection to architecture guidance
* **One command** installs all skills, once, at the root of the build: `./gradlew hkjInstallSkills` or `mvn hkj:install-skills`
* **`skillsDirs` names the folders** the skills go into: add `.agents/skills` for Codex, Gemini CLI and Antigravity
* **Skills trigger automatically** when your question matches a skill's domain keywords
* **Direct invocation** via `/hkj-guide` etc. is available when you know which domain you need
* **Skills update with the plugin** version, keeping guidance in sync with the library
* **A stamp names the release** the installed skills describe, and the plugin warns when it differs from its own
~~~

~~~admonish tip title="See Also"
- [Build Plugins](gradle_plugin.md) - Full Gradle and Maven plugin configuration reference
- [Diagnostics](diagnostics.md) - Checking your HKJ configuration, including skills status
~~~

~~~admonish tip title="Further Reading"
- **Anthropic**: [Claude Code documentation](https://docs.anthropic.com/en/docs/claude-code) - Installation, features, and configuration
- **Anthropic**: [Extend Claude with skills](https://docs.anthropic.com/en/docs/claude-code/skills) - How Claude Code skills work, writing custom skills
~~~

---

**Previous:** [PCollections Optics](pcollections_optics.md)
**Next:** [Testing With hkj-test](test_assertions.md)
