# Contributing to Higher-Kinded-J

First off, thank you for considering contributing! This project explores modern functional Java, and contributions are welcome.

New here? Read [Choosing an Issue](#choosing-an-issue), [Claiming an Issue](#claiming-an-issue), [Development Setup](#development-setup) and [Pull Requests](#pull-requests) first. The rest is reference, for when a step sends you to it.

## Code of Conduct

This project and everyone participating in it is governed by the [Code of Conduct](CODE_OF_CONDUCT.md). By participating, you are expected to uphold this code. Please report unacceptable behaviour to simulation.hkt@gmail.com.

## How Can I Contribute?

### Reporting Bugs

* Ensure the bug was not already reported by searching on GitHub under [Issues](https://github.com/higher-kinded-j/higher-kinded-j/issues).
* If you're unable to find an open issue addressing the problem, [open a new one](https://github.com/higher-kinded-j/higher-kinded-j/issues/new/choose) with the **Bug Report** form. It asks for the smallest code that shows the bug, which you have run, and the output it printed. Bugs found with an AI assistant are welcome on the same terms.
* For a mistake in the book, the Javadoc, an example or a skill, use the **Documentation Problem** form instead.

### Suggesting Enhancements

* To talk an idea over before you write it up, start a thread in the [Ideas](https://github.com/higher-kinded-j/higher-kinded-j/discussions/categories/ideas) discussions. To ask how to do something with the library, use [Q&A](https://github.com/higher-kinded-j/higher-kinded-j/discussions/categories/q-a).
* To propose a change, [open an issue](https://github.com/higher-kinded-j/higher-kinded-j/issues/new/choose) with the **Feature Request** template. Say what problem it solves and how you would use it. If you would like to build it yourself, say so, and we will agree its shape on the issue before you start.

### Choosing an Issue

Three labels mark issues written for people new to the project. Each is a step up from the one before, so together they make a ladder, from a first change to weighing a design. In each, the *model* is existing code the issue points you to:

| Label | What you do | What the issue gives you | Typical size |
|---|---|---|---|
| [`good first issue`](https://github.com/higher-kinded-j/higher-kinded-j/issues?q=is%3Aissue+is%3Aopen+no%3Aassignee+label%3A%22good+first+issue%22) | Copy the model into a new place | Every step: the files, the change and how to check it | One module, a few files |
| [`good second issue`](https://github.com/higher-kinded-j/higher-kinded-j/issues?q=is%3Aissue+is%3Aopen+no%3Aassignee+label%3A%22good+second+issue%22) | Adapt the model where it does not quite fit | The steps, the model, the traps to watch for, and each judgement call, with our answer or the option we recommend | One module, about five files |
| [`good third issue`](https://github.com/higher-kinded-j/higher-kinded-j/issues?q=is%3Aissue+is%3Aopen+no%3Aassignee+label%3A%22good+third+issue%22) | Weigh a design, then build the option we agree on | The decisions, the options, what to judge them by and how to measure them, but not the answer | Up to two modules, about ten files |

Each label links to its open issues that are not yet assigned; read the comments on one before you claim it, since someone may have claimed it already. One labelled `deps-on-#N` waits for another issue first, as [Claiming an Issue](#claiming-an-issue) explains. Every issue on the ladder has a **Done when** list: when each item on it holds, the work is ready for a pull request. Whichever you choose, claim it first. If none of the free issues appeals, tell us what would, as [Tell Us What Interests You](#tell-us-what-interests-you) describes.

* **A first issue** is where you get to know the build, the checks and how we review. The issue gives every step, so it asks for Java and Git, not a background in functional programming.
* **A second issue** asks you to adapt a pattern rather than copy it. The issue names the build rules your change will meet, such as warnings treated as errors, and the architecture tests that say which packages may use which.
* **A third issue comes in two parts.** First, post a comment on the issue that compares the options: what you measured, with the commands and numbers so that anyone can rerun them, and the option you recommend. We reply, and then you build it and open the pull request. We have tried the options ourselves, so ask on the issue if a measurement puzzles you. An answer that differs from ours, with the evidence behind it, is a good outcome.

Start on the first rung, whatever your experience elsewhere: it is where you learn how this project builds and reviews a change. One merged pull request at a rung is enough to take the next one, and you are welcome to stay on a rung for as long as you like. Issues without a ladder label are open to anyone too, but they give fewer steps: ask on one before you claim it, and we will say whether it needs more of the project than the issue gives. If an unlabelled issue looks as if it would suit one of the rungs, say so in a comment on it.

### Claiming an Issue

**Claim an issue with a comment before you start work on it.** More than once, two people have worked on the same issue at the same time and opened rival pull requests, so that one of them spent the effort for nothing. A claim on the issue prevents that.

To claim an issue, comment on it to say you would like to take it. The first claim on a free issue takes it, and you can start straight away: there is no need to wait for us. We assign it to you when we next look, often with a pointer or two, and from then on nobody else is given it while you work on it. If you reported the issue yourself, with the **Bug Report** or **Documentation Problem** form, and ticked its box to fix it, that tick is your claim. A small fix with no issue, such as a typo, can go straight to a pull request.

Leave an issue alone when it is:

* claimed by someone else, in a comment or by assignment, even if it looks idle (ask on the issue instead, and we will check with them);
* labelled `ticket still in review`: we are still deciding what it should ask for;
* labelled `maintainer`: it is work for the maintainers, and needs knowledge of the project's internals that the issue does not give.

An issue labelled `deps-on-#N` waits for issue N. You can claim it, but wait to start until the label comes off, which happens when issue N closes.

Line numbers in an issue refer to the commit it names. If the code has moved since, search for the text quoted beside them. If your plans change, say so on the issue, and we will free it for someone else. If a claimed issue goes quiet for a long while, we may ask how it is going. Questions are welcome on the issue at any point: an issue that leaves you stuck is one we want to improve.

### Tell Us What Interests You

The project covers several areas. If one of them draws you, tell us wherever you are:

* before you have taken an issue, in a thread in the [General](https://github.com/higher-kinded-j/higher-kinded-j/discussions/categories/general) discussions;
* when you claim one, in your comment, for example "I'd like to take this. I'm most interested in optics.";
* in a pull request, in the template's **Next issue** section.

When we approve a pull request, we suggest a next issue, on the same rung or the next, and in your area where we can. If there is none, you have told us which issue to write next. Issues also carry area labels, such as `optics`, `spring`, `concurrency` and `performance`, if you would rather browse.

* **Effect Paths**: `EitherPath`, `MaybePath`, `VTaskPath` and the rest, which chain steps that can fail
* **Concurrency and resilience**: virtual-thread tasks and streams, `Par` and `Scope`, retry and circuit breakers
* **Foundations**: higher-kinded types, type classes and their laws, and monad transformers
* **Optics**: lenses and prisms that read and update nested records, the Focus DSL, and the code `hkj-processor` generates for them
* **Mapping**: compile-time mapping between records and DTOs, with `@GenerateMapping`, `@GenerateAssembly` and `@GenerateMerge`
* **Effect handlers**: `@EffectAlgebra`, Free programs and their interpreters
* **The compiler plugin**: `hkj-checker`, which reports mistakes javac accepts
* **Spring**: the Spring Boot starter, its HTTP client, and OpenAPI and Thymeleaf support
* **Testing**: AssertJ assertions and law checks for HKJ types, in `hkj-test`
* **Performance**: measured with the JMH benchmarks in `hkj-benchmarks`
* **Documentation**: the book, its examples and the tutorials
* **Build and tooling**: the Gradle and Maven plugins, and the OpenRewrite recipes

### Pull Requests

Working with an AI coding agent? [AGENTS.md](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/AGENTS.md) points it to what this file asks, and to the project's skills; we keep the two in step.

1.  **Claim the issue** with a comment on it, as [Claiming an Issue](#claiming-an-issue) describes. You can start as soon as you have.
2.  **Fork the repository** on GitHub.
3.  **Clone your fork** locally: `git clone https://github.com/<your-username>/higher-kinded-j.git`. Then set up JDK 25 as [Development Setup](#development-setup) describes, or skip both by opening your fork in a GitHub Codespace.
4.  **Create a new branch** for your changes: `git checkout -b name-of-your-feature-or-fix`
5.  **Make your changes,** keeping to what the issue asks, in the shape of the code around them (see [Matching the Code Around It](#matching-the-code-around-it)). If you find another problem on the way, say so in the pull request description, and it can have an issue of its own.
6.  **Add tests** for your changes, and check that they would catch the problem. For a bug fix, keep the new tests, undo the fix under `src/main`, run them, and note which fail and with what message; then restore the fix. For a feature, break the new code instead, for example by returning the wrong value. The pull request template asks for what failed.
7.  **Add a release note** for a change a user can see, documentation included: one bullet in `hkj-book/src/release-history/unreleased.md`, under the heading for its area. Each bullet gives what changed, in bold, then a link to the issue, then a sentence or two, in about 60 words. A change to something already listed updates that entry instead. If someone upgrading would notice it, add it to that page's Upgrading section too. The Style Guide's [Release Notes](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/docs/STYLE-GUIDE.md#release-notes) section has the detail, and the book checks hold each entry to the readability limits. Get the facts right; the layout is tidied at release time. A change only to tests, or to the project's own build, needs no note. When `main` moves on, this file is the one most likely to conflict, so keep both sides' entries.
8.  **Format the code:** run `./gradlew spotlessApply`, or set up the git hook under [Coding Style](#coding-style) once so that every push checks it. The build, and so CI, fails on Java that Spotless would reformat.
9.  **Run the checks:** `./gradlew build javadoc` runs what CI's **Build and test**, **hkj-processor checks** and **Book snippets** jobs run between them: the tests, Spotless, the Javadoc, the book's snippets, and the coverage minimums some modules set. While you work, one module or one test class is quicker, for example `./gradlew :hkj-core:test --tests "EitherPathTest"`. CI's fourth job compares the code `hkj-processor` generates with its golden files, checks the benchmarks' allocation, and runs hkj-core's tests again with `./gradlew :hkj-core:test -PscopeEngine=structured`: [What the build and CI check](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/AGENTS.md#what-the-build-and-ci-check) says how to run the first two. If a test or check fails, commit your work, then run the same command on the project's current `main`, for example in a second worktree made with `git fetch upstream` and `git worktree add ../hkj-main upstream/main` ([Keeping Your Branch Up to Date](#keeping-your-branch-up-to-date) sets up `upstream`). If it fails there as well, your change did not cause it, so name the check and its message in the pull request description. If you changed the book, or a rule the book documents, see [Documentation](#documentation) too.
10. **Check the coverage:** CI's Codecov check fails a pull request unless a test covers every line it adds or changes, outside `hkj-examples` and `hkj-benchmarks`. A run on your fork does not report to Codecov, so the pull request is the first place you would see it. To check first, run `./gradlew test jacocoTestReport` and open the module's report, `<module>/build/reports/jacoco/test/html/index.html`: a red line in a file you changed needs a test.
11. **Check the spelling:** `git add` any new file first, since the check reads only the files git tracks. Then `node .github/scripts/british-spelling-check.cjs` reports American spellings in prose, Javadoc, comments and test display names, as CI does. Add `--fix` to correct them, apart from headings, which it leaves to you. It needs Node.js, which the dev container has.
12. **Commit your changes:** Use clear and descriptive commit messages. `git add` the files you changed or created, including new tests, then `git commit -m 'Add some feature'`.
13. **Push to your fork:** `git push origin name-of-your-feature-or-fix`
14. **Open a Pull Request** against the `main` branch of the original repository, with a title as described in [Pull Request Titles](#pull-request-titles).
15. **Describe your changes** in the Pull Request description, and link the issue as described in [Linking the Issue](#linking-the-issue).
16. Ensure the **GitHub Actions CI checks pass**. [Running CI on Your Fork](#running-ci-on-your-fork) says how to see them before you open the pull request. If a job's **Set up the build** step fails with **Download failed**, a repository most likely refused CI's request. Unless your change adds a plugin or repository, or alters a version, it is unlikely to be the cause: re-run the job or, if you cannot, ask a maintainer to.

### After You Open It

A maintainer reviews the pull request, and asks for any changes in comments on it. Sometimes we push a small fix to your branch ourselves, so leave **Allow edits by maintainers** ticked; GitHub offers it only for a fork owned by your own account, not by an organisation. Answer each comment, push your changes to the same branch, and merge `main` in if the branch falls behind, as [Keeping Your Branch Up to Date](#keeping-your-branch-up-to-date) shows.

Once it is approved, the pull request is squash-merged into `main`. The approval suggests a next issue, as [Tell Us What Interests You](#tell-us-what-interests-you) describes, and the release notes thank everyone whose pull request went into the release, by name.

### Pull Request Titles

A pull request's commits are squashed into one when it is merged, and its title becomes that commit's subject on `main`. Write the title as a sentence that says what the change does, starting with a verb, in British English:

* Make OpticOpFunctor.map apply its function
* Read payment confirmation time from an injected TimeSource
* Add zipWith3 to TrampolinePath and FreePath, rather than `feat(effect): add zipWith3 to TrampolinePath and FreePath`

Leave out a conventional-commit prefix such as `feat:`, `fix:` or `docs(book):`, and the issue number. GitHub adds the pull request's number to the commit, and "Closes #123" in the description links the issue, as [Linking the Issue](#linking-the-issue) describes.

### Linking the Issue

Put "Closes #123" in the description for the issue the pull request finishes. GitHub then closes that issue when the pull request merges. For an issue it does only part of, write "Part of #123" instead, so the issue stays open.

GitHub treats "close", "fix" or "resolve", in any form such as "closes" or "fixed", just before an issue number as a request to close that issue. It does so even inside a sentence such as "this does not close #123", so keep those words away from an issue that should stay open. The sidebar's Development section lists the issues a merge will close; check it once the pull request is open.

### Running CI on Your Fork

CI runs by itself on each pull request against `main`, except for an account that is new to GitHub and has had nothing merged here, whose runs a maintainer approves first. To see the results before you open the pull request, run the same workflows in your fork:

1. On your fork's **Actions** tab, enable workflows. A new fork has them turned off.
2. Choose **Java CI with Gradle, JaCoCo, and Codecov**, and **Book Checks** as well if you changed the book, then **Run workflow** on your branch.

If **Run workflow** is missing, bring your fork's `main` up to date with the **Sync fork** button on its home page. GitHub offers it only for a workflow on the fork's default branch. Then merge `main` into your branch, as [Keeping Your Branch Up to Date](#keeping-your-branch-up-to-date) shows, because the run uses the workflow as your branch has it.

A run you start by hand runs every test and check in the workflow. A pull request's run reuses the results saved on `main` for each task whose inputs are the same, and its log marks those tasks `FROM-CACHE`. On your own machine, add `--rerun-tasks` to a Gradle command to run everything again.

### The Pre-release Checks

CI builds and tests on JDK 25, the release the library is compiled for. The library is also meant to run on every later JDK, and checking that on each pull request would slow every run. So a second workflow, **Pre-release checks**, holds the slow checks:

* the tests on the latest GA JDK, against the classes compiled for Java 25. Three modules are left out, each tied to JDK 25 by what its tests run: `hkj-structured-jdk25`, `hkj-gradle-plugin` and `hkj-openrewrite`;
* a small program that uses each kind of parallel operation, run from the jars with no JVM flag on both JDKs;
* the `releaseReadiness` gate: CI's spelling, formatting, golden file and build checks, then the benchmarks and their assertions.

It runs weekly on `main`, and on demand:

* **On a pull request**, when a maintainer adds the `pre-release-checks` label. This runs the later-JDK tests and the small program, on each push from then on, and not the gate. Ask for it when your change touches `Par`, `Scope`, the parallel stream operations or the engine beneath them.
* **By hand**, from the **Actions** tab, with **Run workflow** on any branch. The manual run can include the full mutation tests.

Before a commit is tagged as a release, the manual run must pass on it with the mutation tests ticked.

### Keeping Your Branch Up to Date

To bring your branch up to date, merge `main` into it, with the pull request's **Update branch** button or from the command line:

```bash
git remote add upstream https://github.com/higher-kinded-j/higher-kinded-j.git   # once
git fetch upstream
git merge upstream/main
```

The pull request is squash-merged, so the merge commit never reaches `main`. Once a review has started, avoid rebasing and force-pushing, which hides what changed since the review. After updating, check that the pull request's Files tab shows only your own changes.

## Development Setup

The quickest start needs nothing installed: open the repository in a [GitHub Codespace](https://codespaces.new/higher-kinded-j/higher-kinded-j), or in VS Code with the Dev Containers extension. The dev container has JDK 25, Node.js and the pinned book tools, so every command on this page runs in it except `hkj-book/docker.sh`, which needs Docker. It serves the book on port 3000, and forwards port 8082 to the Thymeleaf and htmx showcase, which `./gradlew :hkj-spring:thymeleaf-example:bootRun` starts. Run the build and the checks from its terminal.

VS Code's Java extension compiles each module's main and test sources as one, so it reports errors in `hkj-core` that the build does not: trust the terminal.

To set up your own machine instead:

* You need a Java Development Kit (JDK), version **25**. The library compiles for Java 25 with no preview features, but one module, `hkj-structured-jdk25`, uses JDK 25's preview features, so the build runs on that release.
* This project uses Gradle. You can use the included Gradle Wrapper (`gradlew`) to build and test.
    * Build the project: `./gradlew build`
    * Run tests: `./gradlew test`
    * Check `hkj-api`'s and `hkj-core`'s code against their nullness annotations: `./gradlew nullnessCheck` (part of `check` and `build`, not of `test`)
    * Check optic signatures under a nullness checker: `./gradlew :hkj-processor:nullnessTest` (part of `check` and `build`, not of `test`)
    * Run the tests on a later JDK: `./gradlew test -PtestJdk=<n>`, and `./gradlew :hkj-examples:consumerSmoke -PtestJdk=<n>` for a small program run from the jars. The classes are still compiled for Java 25; only the JVM changes. Gradle downloads that JDK if you have none, and skips the three modules [The Pre-release Checks](#the-pre-release-checks) names.
    * Generate JaCoCo coverage reports: `./gradlew test jacocoTestReport` (HTML report at `build/reports/jacoco/test/html/index.html`)

## Project Modules

The project is organised into several modules:

* **hkj-core**: Core library with HKT simulation, Effect Path API, and Optics
* **hkj-api**: Public API interfaces
* **hkj-annotations**: Annotations for code generation
* **hkj-processor / hkj-processor-plugins**: Annotation processor and extensible plugins
* **hkj-checker**: Javac compiler plugin that explains rejected Path chain steps and reports mistakes javac accepts
* **hkj-bom**: Bill of Materials that aligns the versions of the core library, `hkj-test` and the Spring starter
* **hkj-test**: AssertJ assertion helpers for HKJ types (test-scope dependency)
* **hkj-structured-jdk25**: Opt-in: runs `Par` and `Scope` on JDK 25's preview `StructuredTaskScope`; the one module built with `--enable-preview`. [PREVIEW-FEATURES-GUIDE.md](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/docs/PREVIEW-FEATURES-GUIDE.md) says how to build a feature on a preview API without tying the library to one JDK
* **plugins/hkj-gradle-plugin**: Gradle plugin for one-line project setup
* **plugins/hkj-maven-plugin**: Maven plugin for automated build configuration
* **hkj-spring**: Spring Boot integration: the starter and its auto-configuration, the annotations an error uses to declare its HTTP status, an HTTP client, OpenAPI and Thymeleaf support, and example applications
* **hkj-openrewrite**: OpenRewrite recipes for automated migrations
* **hkj-examples**: Example projects
* **hkj-benchmarks**: JMH performance benchmarks
* **hkj-book**: Documentation (mdbook)

## Coding Style

Please follow the [**Google Java Style Guide**](https://google.github.io/styleguide/javaguide.html). Keep code simple, readable, and well-tested. Write prose, Javadoc, comments and test display names in British English, such as "behaviour" and "initialise"; the spelling step of [Pull Requests](#pull-requests) checks it.

[Spotless](https://github.com/diffplug/spotless) formats the Java to that style. It also rewraps Javadoc comments to fit the line length and adds the licence header to a new file. `./gradlew build` checks the formatting, so CI fails a pull request with a file Spotless would change. There are two ways to run it before you push:

* **By hand.** `./gradlew spotlessApply` reformats every module, and `./gradlew :hkj-core:spotlessApply` just one. `./gradlew spotlessCheck` shows what it would change, without changing anything.
* **With a git hook, set up once.** `./gradlew spotlessInstallGitPrePushHook` installs a hook that runs `spotlessCheck` before each push. If the formatting is off, the hook runs `spotlessApply` and stops the push, so you commit the reformatted files and push again.

### Matching the Code Around It

Spotless sets the layout; the rest comes from the code next to yours. Before you write a class, method or test, open its nearest sibling, or the model the issue names, and follow its shape. Reviews most often ask for these:

* **Javadoc on every public class, constructor and method,** as the Google Java Style Guide asks.
* **Imports, not fully qualified names,** unless two types share a simple name.
* **Fields and helpers where the siblings put them:** `final` fields together, before any that change, and private helpers after the methods that use them.
* **Package-private test classes,** each with a class-level `@DisplayName`. [TESTING-GUIDE.md](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/docs/TESTING-GUIDE.md) says how the tests are laid out and which shared harnesses to use.
* **No test that repeats one already there.** Look through the class you add to before writing a new case.

## Adding a Path Type

A Path names its *family* in the capability interfaces it implements: its own class with the value type left open, as in `MaybePath<A> implements Recoverable<MaybePath<?>, Unit, A>`. The family is what lets javac check that a step passed to `via` is the same kind of Path, so choose it with the class, because changing it later breaks every caller.

Choose the variance of each fixed type parameter by how the Path uses it:

| The parameter is | Variance | Family | As in |
|---|---|---|---|
| Only produced, such as an error | Covariant | `XPath<? extends E, ?>` | `EitherPath`, `VResultPath` |
| Only consumed, such as an environment | Contravariant | `XPath<? super R, ?>` | `ReaderPath` |
| Both produced and consumed, such as a state, a log or a witness | Invariant | `XPath<S, ?>` | `WithStatePath`, `WriterPath`, `GenericPath` |
| Absent: the Path has only its value type | None | `XPath<?>` | `MaybePath`, `IOPath` |

Three rules keep the choice sound:

* **Rebuild a step's Path when the Path holds an instance typed on the parameter.** A covariant `ValidationPath` holds a `Semigroup<E>`, and a step typed on a subtype carries a semigroup for that subtype only. So `via`, `then`, `recoverWith` and `orElse` rebuild the result with the receiver's semigroup, and a regression test accumulates a sibling variant after each. Where that is not possible, make the parameter invariant.
* **Use the family in every chaining and combining method.** That is `via`, `then`, `zipWith`, `zipWith3`, `recoverWith`, `orElse`, the accumulating methods and `ForPath`'s steps, so that one rule holds for all of them. Static helpers over a collection of paths, such as `PathOps.sequenceEither`, infer one error type and keep it.
* **Keep the run-time kind check in each of those methods.** Raw types and code compiled against an older release can still pass another kind. Tests reach the check through the `Mismatched` helper in `hkj-core`'s tests.

## Documentation

Changes to the book in `hkj-book/src` follow the [Style Guide](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/docs/STYLE-GUIDE.md). Some chapters add rules of their own, listed in its [Chapter Guides](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/docs/STYLE-GUIDE.md#chapter-guides) table. The [Mapping Chapter Guide](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/docs/MAPPING-CHAPTER-GUIDE.md) is one: it says where a new mapping rule or refusal belongs, so a feature that adds one updates those pages in the same pull request. [BOOK-SNIPPETS.md](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/BOOK-SNIPPETS.md) explains how the build compiles the book's Java.

### The Claude Code Skills

The `hkj-*` skills under `.claude/skills` repeat parts of the book, such as the cheat-sheet rows, the Path tables and their code. They ship inside the Gradle and Maven plugins, and a user installs them into their own project with `./gradlew hkjInstallSkills` or `mvn hkj:install-skills`, as [Claude Code Skills](https://higher-kinded-j.github.io/latest/tooling/claude_code_skills.html) describes. So when you change what the book says about an API, search the skills for the same text, for example `grep -rn "StreamPath" .claude/skills`, and change it there too. `./gradlew :hkj-examples:bookVerify` compiles the snippets the skills mark for checking, as it does the book's.

### Previewing the Book

The quickest route needs only [Docker](https://docs.docker.com/get-docker/), with no Rust, Node or mdbook installed:

```bash
hkj-book/docker.sh serve             # live preview at http://localhost:3000
hkj-book/docker.sh preview v0.4.11   # the same, with changes marked against a tag or commit
hkj-book/docker.sh check             # the book checks CI runs
```

The first run fetches (or builds) an image holding the exact mdbook, preprocessors, Node and Python that CI uses. Later runs start at once, and the page reloads as you save.

Prefer a browser? Open the repository in a GitHub Codespace, or in VS Code with the Dev Containers extension. The dev container serves the book on port 3000 as it starts. It has no Docker, so in it run the scripts `docker.sh` wraps: `hkj-book/check.sh` for the checks, and `hkj-book/preview-changes.sh v0.4.11 3001` for the marked preview, on a port the served book is not using.

With a Rust toolchain you can run `hkj-book/serve.sh` instead, which installs the same pinned tools under `hkj-book/.tools`.

Before opening the pull request, run `./gradlew :hkj-examples:test :hkj-examples:bookVerify` and `hkj-book/check.sh` (or `hkj-book/docker.sh check`, which needs no Node.js). The checks need Node.js with npm, and their first run downloads the pinned mermaid library with `curl`. The Mapping chapter's [Compiler Messages generator](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-book/tools/compiler-messages/README.md) also needs Python 3.

Thank you for contributing!
