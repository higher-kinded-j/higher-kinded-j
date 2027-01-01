# Claude Code Skills Distribution

Both the Gradle and Maven plugins can install the HKJ skills into a consumer project's `.claude/skills/` directory, and into any other folder the build names, such as `.agents/skills`, which Codex, Gemini CLI and Antigravity read. Skills give developers contextual, in-editor guidance when working with the library.

## Skills Included

| Skill | Purpose |
|-------|---------|
| `hkj-guide` | Path type selection, project setup, migration recipes, compiler error fixes |
| `hkj-optics` | Focus DSL, annotation-driven optics generation, lens and traversal composition, `Edits`, `ValidatedPrism` |
| `hkj-mapping` | Compile-time record <-> DTO mapping (`@GenerateMapping`), merging (`@GenerateMerge`), validated assembly (`@GenerateAssembly`), error envelopes (`@GenerateErrorEnvelope`) |
| `hkj-effects` | Effect handlers with `@EffectAlgebra`, Free monads, interpreters |
| `hkj-bridge` | Composing effects with optics via the bridge API |
| `hkj-spring` | Spring Boot starter: functional return types in controllers (inbound), plus declarative `@HkjHttpClient` HTTP clients that keep typed errors across service calls (outbound) |
| `hkj-arch` | Functional core / imperative shell architecture patterns for Java 25, `TimeSource` |
| `hkj-test` | AssertJ assertions for HKJ types (`assertThatEither`, ...), the type class and optic law checks, `SteppableClock` |

Each skill has a `SKILL.md` with YAML frontmatter for automatic trigger matching, plus `reference/` files loaded on demand for deeper topics.

## Installing Skills

### Gradle

```gradle
// Run the install task manually
./gradlew hkjInstallSkills

// Or enable automatic installation during the build
hkj {
    skills = true
    skillsDirs = [".claude/skills", ".agents/skills"]   // default: .claude/skills
}
```

### Maven

```bash
mvn hkj:install-skills
```

Or in the POM configuration:

```xml
<configuration>
    <skills>true</skills>
    <skillsDirs>                              <!-- default: .claude/skills -->
        <skillsDir>.claude/skills</skillsDir>
        <skillsDir>.agents/skills</skillsDir>
    </skillsDirs>
</configuration>
```

## How It Works

Skill files are bundled as classpath resources inside each plugin JAR under `META-INF/hkj-skills/`. A `manifest.txt` lists all bundled files. The install reads the manifest and writes each file whose content differs into each folder `skillsDirs` names, `.claude/skills` unless it names others, at the root of the build, then `.hkj-skills-version` in each, naming the plugin's release (read from `hkj-version.properties`). It logs a line for each folder it changes.

Each folder is an install of its own, with its own stamp and its own report. The default stays `.claude/skills` alone: Copilot and Cursor read `.agents/skills` as well, so a second folder may show them each skill twice, and each listed skill's description takes room in the agent's context. A build also adds no folder to a repository unless it asks. A build that names other folders still checks the root's `.claude/skills`, where an older plugin installed and agents still read, and says when a copy there has fallen behind and is no longer updated. A build keeps one copy in each folder:

- **Gradle.** Every project that applies the plugin registers its own `HKJInstallSkillsTask`, whose `outputDirs` default to the extension's `skillsDirs` in the settings directory, and a project with `skills = true` makes its `classes` depend on it. The deprecated `outputDir` is the first of them, and a build that sets it replaces that one, so the task's `installDirs`, which the task declares as its outputs, names the folders it writes. The task is untracked: Gradle always runs it, since another project's install writes the same files, and state Gradle kept for one task would miss an edit made since. Gradle never runs two tasks with the same output at once, and each install writes only what differs, so the first brings the skills up to date and the rest do nothing. Correctness needs no state shared between projects, which holds under isolated projects too.
- **Maven.** A reactor runs `install-skills` in each project, or `<skills>true</skills>` binds it to one. Either way it installs every folder any project of the reactor names, as the reports read them. The goal records each folder's install in the session's data, so only the first installs into it, and an install that fails gives up its claim. It installs into the request's multi-module project directory, the one holding `.mvn` or else that of the starting POM, failing which the top-level project's.

Each file is written to a uniquely named file beside its place and moved over it, so Claude Code never reads half of one, and two processes installing at once do not trip over each other. When an install cannot write to one folder, it still installs into the others, then fails, naming each folder it could not write to. Gradle creates each of a task's output folders before the task runs, so a folder that cannot be created fails the Gradle task before it installs anything. Maven creates them itself, folder by folder.

Once the build has run, each plugin reads the stamp in each folder at the root of the build. It warns when the stamp names another release, and logs one line when HKJ skills carry no stamp. Read after the build, the stamp is current whenever any install ran, so neither plugin needs to know what the build ran.

- **Gradle** reports from `SkillsReport`, a shared build service each project registers as a task completion listener, so Gradle keeps it for every build, one that reuses a configuration cache entry included, and closes it when the build ends. Gradle registers a service by its name alone, so every project registers a folder's root report under one name, `hkjSkillsReport:` and the folder, whatever its classloader: the first registration stands, and the rest subscribe it. A project registers its reports once its build file has run, since only then does it know its folders. A report another classloader registered is another class, so the plugin holds it only as a listener. Reading the registry's names instead would race with projects configured in parallel.
- **Maven** reports from the lifecycle participant's `afterSessionEnd`, on each folder any project of the reactor names, and logs through SLF4J, which Maven gives its extensions.

Neither plugin deletes anything, so a copy an older plugin installed into a module stays until its owner removes it. Each project other than the root whose own copy of a folder, such as its own `.claude/skills`, holds HKJ skills stamped with another release, or none, is told the build no longer updates them, and to install at the root first if it holds none, or only to remove them when the build no longer installs into that folder anywhere. Each plugin checks the projects an older one could have installed into. Gradle checks each project that applies the plugin, through a `SkillsReport` of its own, at the end of every build. Maven checks every project of the reactor when it reads the projects, since an older `mvn hkj:install-skills`, run over a reactor, ran in each. A copy stamped with the plugin's release is one an install keeps current, such as a task whose `outputDir` points there. A project's own folder that the build names from the root, such as `app/.agents/skills` for project `app`, is a folder it installs into, so it gets the root's report instead. Maven judges this from every folder the reactor names. Gradle judges it from the project's own `skillsDirs`, since a plugin has no safe way to read another project's `hkj` block, under isolated projects least of all, so projects that name different folders can get both notices on one folder. The plugin finalises `skillsDirs` when its reports read it, so a later change fails the build rather than leaving the reports behind the install. Every path is printed in full, since a build may run from any directory. The book's Claude Code Skills page says how to find and remove them.

The bundling happens at build time via the `bundleSkills` Gradle task, which copies from the repository root's `.claude/skills/hkj-*` directories into the generated resources directory. Every `hkj-*` skill ships to users, so a skill for contributors to this repository, such as `book-authoring`, must use a name without that prefix.

## Manual Installation

If you are not using either build plugin, copy the skills from the repository directly:

```bash
git clone --depth 1 https://github.com/higher-kinded-j/higher-kinded-j.git /tmp/hkj-skills
cp -r /tmp/hkj-skills/.claude/skills/hkj-* .claude/skills/
rm -rf /tmp/hkj-skills
```
