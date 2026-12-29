# Documentation Style Guide

This document defines the house style for Higher-Kinded-J documentation. Follow these guidelines to ensure consistency across all documentation pages.

## General Principles

- Use **British English** spelling and punctuation (e.g. "colour", "behaviour", "optimisation") in all non-code text: book pages, docs, skills, READMEs, Javadoc and comments, test display names, diagnostics and example output. Code keeps its own spelling: identifiers, keywords, Javadoc `@param` names, configuration keys, CSS and HTML names, string literals that are data, wire values, and third-party names and text, such as a product, an API, an idiom or an epigraph. `.github/scripts/british-spelling-check.cjs` checks the Markdown, comments, Javadoc and display names in CI (run it with `--fix` to correct what it finds); diagnostics and example output are string literals, so a reviewer checks those. A heading that changes spelling changes its anchor: in the book, pin the old one with an explicit `{#id}`; in a GitHub-rendered doc, update the links to it
- Do not use em dashes (—); use commas or semicolons instead. The one sanctioned em dash is the attribution line under an epigraph ("— Edsger W. Dijkstra, *The Humble Programmer*"), as [Opening Quote](#opening-quote) describes
- Avoid double-hyphen separators (` -- `) too, since they render as en-dashes and read like em-dashes. Prefer:
  - A **colon** (`: `) to introduce an expansion after a label (e.g. "`SafeFetch`: Total runner that captures..."). This is the standard form for label-and-description bullets and for "See Also" link descriptions
  - **Parentheses** for asides and dates after a heading (e.g. "`### v0.4.5 (22 May 2026)`", "`### v0.4.6-SNAPSHOT (unreleased)`"). Also for short parenthetical lists inside prose ("its sub-chapters (Quickstart, Core Paths, ..., Reference)")
  - A **full stop** when the dash is really separating two complete thoughts, and treating them as two sentences reads more naturally
- Do not use decorative emojis in documentation. The one exception is the status markers **✅** (correct, supported, "do this") and **❌** (wrong, unsupported, "avoid this"), used sparingly to label good-versus-bad code examples or supported-versus-unsupported rows in a table. Their plain-text equivalents **✓** and **✗** are equally acceptable. Do not use them as decoration or in prose; reserve them for a clear pass/fail signal.
- Address the reader as "you", and name the maintainers as "Higher-Kinded-J" or "the library". Book pages never use "we", which blurs who is acting. The tutorials keep their own "we", the voice of working through an exercise together: the exercise files, and the journey pages under `hkj-book/src/tutorials/`. A page that still says "we" adopts "you" when it is next reworked
- Keep explanations practical and focused on Java developers
- Hold money in `BigDecimal`, as the order cast's `LineItem.price` does, and total it with `Monoids.bigDecimalAddition()`. A `double` cannot hold `0.10` exactly, so a reader who copies a `double` total copies a rounding error.
- Avoid academic jargon; prefer accessible explanations
- Describe behaviour, not provenance: no GitHub issue or pull-request references outside the release history (see [No Issue or PR References](#no-issue-or-pr-references))

## Page Structure

### Title

Each page should start with a level-1 heading (`#`) that describes the topic.

**Type class pages** should use the pattern "TypeName: Brief Description":

```markdown
# Functor: The "Mappable" Type Class
# Monad: Composing Sequential Operations
# Applicative: Combining Independent Effects
```

**Core type pages** use "TypeName: Description", naming the type a reader holds rather than the class of its instance:

```markdown
# Maybe: Representing Optional Values
# Validated: Accumulating Errors
```

Never `# The ValidatedMonad:`. A subtitle goes on the italic line under the H1, as [Headings and Subtitles](#headings-and-subtitles) says, never in an H2, which the search description skips.

### Opening Quote

A chapter or group introduction may open with a quote, and so may a page that crosses into a genuinely new idea. The quote sets up the page's question, and the sentence after it answers in the page's own terms:

```markdown
# Foundations

<!-- source: Edsger W. Dijkstra, "The Humble Programmer", ACM Turing Lecture 1972, EWD340 -->
> _"The purpose of abstracting is not to be vague, but to create a new semantic level in which one can be absolutely precise."_
>
> — Edsger W. Dijkstra, *The Humble Programmer*

Dijkstra's new semantic level, in this chapter, is `Kind<F, A>`...
```

- **At most one per page, at its head.** Never mid-page, and never on a reference page unless its chapter guide names the page as an exception. A page that opens with a table to find the answer puts the quote after that table.
- **The quotation is italic and keeps its own spelling.** The attribution line is `> — Author, *Work*`, with a chapter, act or poem where it helps. No bold, job titles or commentary; name the translator where the wording is theirs.
- **A `<!-- source: ... -->` comment above it records the edition**, so the wording can be checked against it.
- **Quote only what can be sourced.** A line famous mainly as an internet attribution is not.
- **An author appears at most once in a chapter, and a quotation at most once in the book.**
- **The sentence after it uses the quotation**, in the page's own terms. A quote with no bridge is decoration.

### What You'll Learn Section

Every content page should have a "What You'll Learn" admonition near the top, immediately after the title or introductory paragraph:

```markdown
~~~admonish info title="What You'll Learn"
- Transform values inside a container without changing the container's structure
- Tell a functorial mapping from a plain function call, and say which one a signature offers
- Check the functor laws (identity and composition) against your own instance
~~~
```

Items are **outcomes, not topics**: each starts with a verb the reader performs (Declare, Predict,
Fix, Decide, Check), and names something they can do and then verify. Keep to five at most. On a
page that carries [checkpoints](#checkpoints), each item is tested by one.

### In This Chapter Section (Chapter Introductions Only)

Chapter introduction pages (`ch_intro.md`) should use an "In This Chapter" admonition with **expanded descriptions** (1-2 sentences per item) that provide more context than the Chapter Contents list below:

```markdown
~~~admonish info title="In This Chapter"
- **Functor**: The foundational type class that enables transformation of values inside containers without changing the container's structure. Every other abstraction builds on this.
- **Applicative**: When you have multiple independent computations and need to combine their results. Unlike Monad, Applicative allows parallel evaluation since results don't depend on each other.
~~~
```

Guidelines for In This Chapter:
- Each item should have 1-2 sentences explaining the concept's purpose and significance
- Provide context that helps readers understand *why* they would use each topic
- Do not simply duplicate the brief descriptions from Chapter Contents
- Use bold for the topic name followed by a colon (not an en-dash, which the dash rule above exists to avoid)
- A chapter serving distinct audiences may replace this list with a task-routed "Pick your route" list ("Your wire is a record: Basics, then Codecs"), so a reader is sent by their own question rather than by chapter order. Keep one such list per intro: three lists of the same pages is navigation, not orientation

### Chapter Contents Section (Chapter Introductions Only)

Every chapter introduction page (`ch_intro.md`) should include a "Chapter Contents" section that lists all pages in the chapter with links. This helps users on mobile devices or those who have not discovered the sidebar navigation.

```markdown
## Chapter Contents

1. [Page Title](page_file.md): Brief description of the page content
2. [Another Page](another_page.md): Another brief description
3. [Third Page](third_page.md): Third description

---

**Next:** [Page Title](page_file.md)
```

Guidelines for Chapter Contents:
- Use a numbered list matching the order in SUMMARY.md
- Each item should include the page title as a link and a brief description
- Descriptions should be concise (under 10 words), introduced by a colon
- Follow the list with a horizontal rule and a "Next" link to the first page
- A chapter over eight pages may group the list under **Ship** (the path a reader needs to ship), **On demand** (read when the boundary calls for it) and **Look it up** (reference), with the numbering running on across the groups. The grouping makes the reading lane visible without adding sub-chapter intro pages
- Where a chapter keeps [group introductions](#group-introductions), its list names each introduction rather than every page, and each introduction lists its own pages

### Group Introductions

A chapter large enough to keep sub-chapter introductions, one leading each group of On demand pages,
keeps each one short, because a reader arrives there to choose a page rather than to learn:

- **At most 400 words of prose**, and one list of the group's pages. An "In This Chapter" list beside
  a "Chapter Contents" list of the same pages is navigation twice, not orientation.
- **Link the chapter's decision page rather than draw a tree of its own.** A tree redrawn in each
  introduction drifts from the others.
- **Say when to read the group**, and that a reader can skip it until then.

### Example Code Section

If the page has example code in the repository, include an admonition linking to it:

```markdown
~~~admonish example title="See Example Code"
[FunctorExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/basic/functor/FunctorExample.java)
~~~
```

### Section Separators

Use horizontal rules (`---`) to separate major sections for visual clarity.

### Key Takeaways Section

If the page includes a Key Takeaways or Summary section, format it as an info admonition:

```markdown
~~~admonish info title="Key Takeaways"
* **Point one** with explanation
* **Point two** with explanation
* **Point three** with explanation
~~~
```

### See Also Section

Use the "See Also" admonition for **internal** Higher-Kinded-J references:

```markdown
~~~admonish tip title="See Also"
- [Foldable and Traverse](foldable_and_traverse.md): See how Monoids power folding operations
- [Applicative](applicative.md): Learn how Semigroups enable error accumulation
~~~
```

### Related Types Section

When a type has close relationships with other types (e.g., `Maybe` vs `Optional`), use a note admonition:

```markdown
~~~admonish note title="Related Types"
- **`Optional<A>`**: Java's standard library optional with an HKT wrapper
- **`Either<L, A>`**: When you need an error value, not just absence
~~~
```

### Hands-On Learning Section

For pages with associated tutorials, link to them using an info admonition:

```markdown
~~~admonish info title="Hands-On Learning"
Practise Lens basics in [Tutorial 01: Lens Basics](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/optics/Tutorial01_LensBasics.java) (7 exercises).
~~~
```

An exercise count follows the tutorial guide's [Exercise Counts](TUTORIAL-STYLE-GUIDE.md#exercise-counts) rule, which `bookVerify` checks.

### Further Reading Section

Content pages may include a "Further Reading" admonition at the **end** of the page, before the navigation links. This section should contain **external** references only.

**Important:** Do not add a separate markdown heading (`## Further Reading`) before the admonition. The admonition title serves as the heading.

```markdown
~~~admonish tip title="Further Reading"
- **Author/Source Name**, [Article Title](https://example.com/url): Brief description
~~~
```

Guidelines for Further Reading:
- **Prefer internal "See Also" links** over external "Further Reading" links when Higher-Kinded-J already covers the topic
- **Only add external links** if they offer unique value not already covered in Higher-Kinded-J documentation (e.g., foundational articles, unique perspectives, or comprehensive treatments of a topic)
- **Verify all links resolve correctly** before adding them - broken links (404 pages) significantly harm user experience and documentation credibility
- Prefer practical, developer-focused resources over academic papers
- Java-focused resources are preferred where available
- Avoid Vavr references as Higher-Kinded-J provides its own implementations

### Navigation Links

Every content page (except chapter introductions) should end with Previous/Next navigation links:

```markdown
---

**Previous:** [Page Title](page_file.md)
**Next:** [Page Title](page_file.md)
```

Notes:
- The first page in a chapter should only have a **Next** link
- The last page in a chapter should only have a **Previous** link
- A top-level chapter's introduction (`ch_intro.md`) should only have a **Next** link
- A [group introduction](#group-introductions) is a page in its chapter's reading order, so it carries both links
- Exception: a chapter **nested inside another chapter's reading order** (per SUMMARY.md) links both ways at its boundaries, so its `ch_intro.md` carries a Previous link to the preceding sibling page and its last page a Next link onward, each reciprocated by the neighbouring page
- Each link's text is the neighbour's SUMMARY.md title, so a title there follows [Link Text](#link-text): "Advanced Patterns", not "Advanced"
- After adding, moving or renaming a page in SUMMARY.md, regenerate the footers with `python3 .github/scripts/chapter_footers.py --all`. `hkj-book/check.sh` and CI check every chapter of two or more pages, but Project Info, whose pages are copied in when the book deploys

## Content Patterns

### The 80/20 Page Shape

Order every content page so that the 80% use case is served before the 20% is even mentioned:

1. **The practical lane first**: the happy path, worked with real code and *visible results*, written so a reader can stop after it and ship
2. **The refinements**: the declarations and options most boundaries reach for
3. **The fine print last**: precise contracts, edge cases, and processor rules, gathered under a trailing `## The fine print` heading, never interleaved with the teaching flow. A lane admonition may carry one short caveat; it is not a place to put a rule set

A reader should never meet a corner case before the feature it is a corner of. Precision is not lost by this ordering; it is *findable* instead of ambient.

**Mark where the lane ends.** Close the practical lane with a `tip` titled "You can ship now". In one or two sentences, say what the reader can now build. End with one sentence saying the rest of the page is for when they need it. A framework integration keeps its own "At the Spring boundary" tip in the lane, and the page's checkpoints come straight after the ship tip.

**A practical lane must be reproducible.** For a feature that needs a build (generated code, a framework integration), the lane includes the build line and the integration call, so a reader can follow it from a blank project. The chapter introduction states hard prerequisites (JDK version, preview flags, processor path) in its first screen, because readers arrive from a search engine and never pass the home page.

**Where a rule goes, in one test.** What the compiler or processor *enforces* belongs in the fine print, or in the chapter's rules reference page where it has one: the diagnostic will find the reader anyway. What it *cannot* check is taught in the lane, as a warning with an example, because the reader's attention is the only safeguard. When a chapter has a rules reference page, that page is a rule's single home, and the teaching page keeps at most one sentence and a link. A rule short enough to state in that one sentence may stay on the teaching page instead, while the rules page's index links to it.

**Page size.** A content page aims for 900 to 1,800 words of prose. Over 2,000, split it or demote its fine print. Keep any unbroken run of prose under about 400 words: headings do not break a run, but code, a table or a diagram does. Reference pages are exempt from all three.

### Show the Output Early

If a feature's payoff is an error message, a response payload, or a diagnostic, show that output verbatim at the first opportunity, ideally on the chapter's introduction page. Nothing motivates like the artefact itself: a JSON error response with located paths sells accumulating validation better than any paragraph describing it.

A code-comment output inside a compiled include (`// Invalid(NonEmptyList[email: ...])`) counts **only when a test asserts it**, or when a gate runs the example and compares its output. The build compiles an example; it does not run its `main`. The pattern to copy is the boundary capstone: the payoff lives in the example, and its test asserts the messages, in order.

**Format a payoff output for a phone.** Roughly 60 columns, one field per line. A response payload that runs off the side of a 400px screen hides the very thing it was shown for.

### A Type's Page Answers a Search First

A page named after a type is where a search for that type lands, so its opening is for a reader who has read nothing else. Its first screen names the type's Effect Path and links the chapter's page for choosing a type, as a Core Types page's type card does. Its first code shows the type in use, through its own methods or its Effect Path. `Kind` types, witnesses and `widen`/`narrow` calls wait for a "Working with Kind" section later on the page.

### Selling Points: the "Why this matters" Admonition

Where the library does something genuinely differentiating (law-checked guarantees, canonical-form strictness, located errors), say so explicitly in a `tip` admonition titled **"Why this matters"**, placed beside the strict rule or law it justifies:

```markdown
~~~admonish tip title="Why this matters"
Silent normalisation is data mutation nobody asked for. The strictness here is the
property that makes round trips provable, and it is law-checked in every build.
~~~
```

Guidelines: contrast with what the reader has debugged elsewhere (NPE stack traces, silently normalising mappers); state the guarantee and where it is verified; keep the tone confident and concrete, never marketing-brochure. One per page is usually right; they lose force in crowds.

### War Stories and Dialogues

Two narrative modes can make a hard rule stick: a war story and a Socratic dialogue. Use each only where it clearly works better than plain prose. Repeated, either reads as a formula and loses its force, so there is no quota: decide site by site, and say in the pull request why a mode was used, or why a candidate site went without.

**A war story** opens the section on a rule no compiler or processor checks:

- **Where.** At the head of that section, at most one per page. Never in fine print, on a reference page or on a rules page.
- **Shape.** One paragraph of at most about 150 words, in the present tense, framed as a composite ticket ("a ticket like this"), never a real incident. No named people, companies or dates; name a tool only where the failure is its own behaviour, and use only example-safe data.
- **Content.** It shows the silent failure, names the offending line, and ends on why the tests missed it. The fix follows as compiled code, then the visible warning.
- **It adds no fact**, so a reader who skips it loses nothing. The page refers back to it at least once.

**A Socratic dialogue** carries reasoning a reader must follow step by step, such as why a spec gets the methods it does:

- **Where.** At most one per chapter, opening the page whose reasons are its content.
- **Shape.** A blockquote of short turns between **You:** and whatever is being questioned, under about 200 words, handing over to the code, picture or table that shows what it argued.
- **It adds no fact** either: the page states each of its claims again, plainly.

### Signposting Integrations: the "At the Spring boundary" Admonition

Pages whose feature has a Spring (or other framework) integration signpost it in a `tip` admonition whose title begins **"At the Spring boundary"**. The consistent title makes the integration story scannable across the book: a reader wiring a controller can skim for the phrase.

### Documenting What Does Not Exist

An unsupported capability gets **one sentence** in prose saying it is "not supported yet": never a paragraph or an admonition labouring what cannot be done, and never a link to the issue tracking it:

```markdown
Mapping to a spreadsheet row is not supported yet.
```

The sentence states what the reader can and cannot do today. When the capability lands, the sentence goes. (This mirrors the "not supported yet" comment convention in code.)

Where the chapter has a limits or rules reference page, the same absence also takes **one row there**, so an evaluator can see the whole set in one place rather than discovering it a sentence at a time.

Outside that one sentence, rule prose carries no "for now", "yet", "today", "still" or "has always": they date the page and narrate delivery order, which the [no issue or PR references](#no-issue-or-pr-references) rule already rules out.

**One carve-out: a supported version.** A statement about a dependency the library tracks is a fact that legitimately dates, and writing it open-endedly claims a future nobody has tested. State the release the library is built on and mark it as current ("built on Spring Boot 4.1 today"), so the sentence is true when written and visibly needs revisiting when the library moves. The JDK is stated as a floor, "Java 25 or later": the library's class files carry no preview marker, so a later JVM loads them. A module tied to one release, as `hkj-structured-jdk25` is to JDK 25, says so.

### Counts in Prose

A count of types, pages, instances or exercises is a claim, and it drifts as the library grows: two pages that each count the same list soon disagree. State a count only where a script or a test derives it, as the tutorial exercise counts are. Otherwise link the list that holds the items, or name the set without a number ("every core type", "the type classes on this page").

### No Issue or PR References

Book pages, skills, javadoc, code comments, diagnostics and test names describe behaviour and the reason for it, not where it came from. Do not link or cite GitHub issues or pull requests (no "([#654](...))", "the #653 doctrine" or "since #660"), and do not narrate delivery order ("the first slice", "a follow-up", "until the next release"). Name the concept instead: "the collision sweep", not "the #654 sweep".

The test for any reference is whether a reader a year or two from now would find it useful. An issue number almost never passes: it points at a planning discussion that closes, moves or goes stale, while the page it sits in is read long after.

The **release history** (`hkj-book/src/release-history.md` and the pages under `hkj-book/src/release-history/`) is the one exception. There, a link from a version to the issue or pull request behind each change is exactly what a reader wants, so release entries keep them.

### House Terminology Budget

Coined terms (*leaf*, *wire*, *tier*, *leg*, *canon*) are good names, but every page must survive a reader who has not memorised them. On each page: define or link a coinage at first use (the glossary is the target), and prefer restating plainly over compounding coinages ("a wire `null` becomes a located error" rather than "the doctrine applies"). If a sentence needs three coinages to parse, rewrite it.

Four rules keep the budget honest:

- **Every coinage has a glossary entry**, in the glossary's House terms section, and each page links its first use. "Link a coinage" only works when there is something to link to.
- **One coinage, one meaning, book-wide.** Do not give a term a second sense on another page (a *leg* that is an HTTP route here and a branch of generated code there), and do not reuse a name the library already owns.
- **At most four new coinages per page.** Beyond that, link the rest rather than introducing them again.
- **The budget covers another chapter's vocabulary too**, not only this book's coinages: `asIso()`, `asLens()`, "section law", "tier arithmetic". A sentence in the practical lane may name one, with a one-clause plain gloss. Otherwise it belongs in the fine print.

### Java Idiom Anchors

Most readers arrive from everyday Java, not from this library. When a page introduces an abstraction or a house coinage, name the closest familiar Java idiom in one or two sentences, then say what the new shape adds. An anchor is a bridge, not a definition: it may be approximate on reads, provided the "what it adds" sentence names the difference.

| Abstraction | Familiar Java idiom | What it adds |
|---|---|---|
| `Kind<F, A>` | `Stream<Order>`: a shape (Stream) holding an element type (Order) | lets a function abstract over the shape itself |
| `EitherPath<E, A>` | a method that throws a checked exception | the error is a typed value you can map, recover and accumulate |
| `Lens.modify` | a record "with" copy method | composes through nested records |
| a mapping spec | a MapStruct `@Mapper` interface | one declaration gives both directions, and a failed parse locates every bad field |
| a leaf (`ValidatedPrism`) | a Jackson serialiser and deserialiser pair for one field | a failed parse is a value carrying the field's name, not an exception |
| a Focus path | a JPA metamodel or QueryDSL path, such as `QUser.user.address.city` | it writes as well as reads, returning a new record |
| a `Prism` | an `instanceof` pattern and the variant's constructor | composes with other optics, and builds the variant back |
| a `Traversal` | `stream().map(f).toList()` over a list field, put back with a wither | does the rebuild for you, at any depth |

Guidelines:
- One anchor per concept, not a list of metaphors: a reader carries one picture away, and a list asks them to choose
- An anchor must agree with the abstraction on a write. A lens returns a new record, so "a JavaBean property", which mutates in place, is a defect, not an approximation
- Anchor at the concept's first appearance on the page, before its precise definition; later mentions link back rather than anchor again
- Prefer idioms from the JDK, Spring, Jackson, Bean Validation and MapStruct, which readers already use
- Say where the analogy breaks ("unlike a MapStruct mapper, the spec interface is never injected")
- A chapter with many coinages keeps its own anchor table in one place (such as its introduction, its glossary entries or one teaching page) and links to it
- Tutorials keep the same rule in their class javadoc (`docs/TUTORIAL-STYLE-GUIDE.md`, "Java Idiom Anchors"); keep the two tables consistent

### Prose Limits

The guide's readability rules, stated so a review can check them:

- **Sentences.** In the practical lane, average under 20 words and never exceed 35; nowhere over 50. An inline code span counts as one word. A sentence over the limit becomes two sentences, a list, or a table row.
- **Clause load.** At most two subordinate clauses per sentence, and not both a colon and a semicolon. Never put a clause that carries its own subordinate clause inside a parenthesis, and never parenthesise a whole paragraph.
- **Bullets.** One rule per bullet, opening with the rule as a bold, complete sentence of 12 words or fewer. Teaching bullets stay under 40 words, fine-print bullets under 60. An exception gets its own bullet or row.
- **When prose becomes a table.** Three or more cases varying along the same dimensions (shape, outcome, reason, fix); a paragraph enumerating variants ("on a record ..., on a bean ..., on a sparse spec ..."); or any passage answering "which of these applies to me?". Use a numbered list where order matters.
- **One home per rule.** Other pages link to it in one clause and never restate it, because restatements drift apart.
- **Name the agent.** "The processor refuses this", "Declare the type arguments". A verdict with no actor ("is refused, as a bridged component is") reads as a specification, not as help.
- **State conditions positively**, and avoid stacked negation ("none of the members that nothing else fills").
- **No "above" or "below".** Name the destination and link it.
- **Fine print is still prose for people**: one-sentence reason, the fix as code or an imperative, and the diagnostic quoted rather than paraphrased.

The book's CI counts, per page, what these limits and the page-size and em-dash rules ask a reviewer to check: sentences over 35 and over 50 words, bullets over 60, prose runs over 400 words, dashes, and "above" or "below". It compares the counts with a committed baseline, and a count that rises fails the pull request's Book Checks. The counts cover every page, reference pages and fine print included. `node .github/scripts/book-readability-check.cjs --page <path under hkj-book/src>` lists what a page's counts are made of. A rise asks for the sentence, bullet or run to be rewritten. When a rise is deliberate, such as a reference page gaining a long row, raise that page's ceiling with `--accept <page>` and give the reason in the commit message. `--update` lowers the baseline after a change improves a page, and never raises it. The pull request quotes the counts it lowered. `hkj-book/check.sh` runs the same check with the book's other checks.

### Checkpoints

A content page may carry checkpoints: a question the reader answers before reading on. They make a long page recoverable, and let an expert test out of a section instead of reading it.

````markdown
~~~admonish question title="Checkpoint: predict the errors" id="check-absence-invariant"
Which errors does `parse` report for this request, and in what order?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-absence-invariant-answer"
**Both, in declaration order.** ... Where this lives: [A record's own invariants](absence.md#constructor-invariants).
~~~
````

Rules:
- **The question is visible**, never collapsed, and carries the searchable nouns (annotation names, method names, message fragments)
- **The answer is a sibling** `success` admonition with `collapsible=true`. Admonitions do not nest, so the answer cannot live inside the question
- **Both carry an explicit `id=`**, so a link from outside the book survives a checkpoint being added above it
- **An answer adds no fact.** It applies a rule the page already teaches visibly, and ends with a "Where this lives" link. Its only unique content is the proof
- **The question asks about a fresh instance** that probes a misconception. A question that recombines the example just shown only tests memory
- **The answer is proved by the build**: a test assertion, or a `verify:rejects` snippet whose diagnostic is the answer. Never by an output comment nothing runs
- **Two per teaching page, as the target and the limit**, placed straight after the "You can ship now" tip, so passing one certifies that stopping there is safe
- **Checkpoints are optional in a chapter**, and a chapter adopts them all at once, in a reworking pass of its own, rather than a page at a time
- **A chapter's self-check page is the exception**: it is all checkpoints, numbered in their titles ("Checkpoint 3: ...") so an answer can name another, and ordered from recall to writing code
- **Its questions interleave the pages** rather than follow them, and a question may withhold a noun that would name its answer
- **It closes the chapter's Ship group**, carries no "What You'll Learn", and ends with a routing key that turns a score into a next step

### Collapsing

Collapse reasoning, never the thing a reader is searching for. A rule statement, a diagnostic, a fix and a limit stay visible; the derivation behind them may fold into a collapsed "Why". Browser find-in-page opens a closed `<details>` in current versions, but not in older ones or in print, and the reader has to know the text is there to look for it.

The one exception is a [checkpoint](#checkpoints) answer, which is safe to collapse precisely because it states no fact of its own.

### Anchors

`.github/scripts/book-anchor-check.cjs` fails a pull request's Book Checks on a link or fragment that lands on no heading, and `hkj-book/check.sh` runs it locally. It accepts heading ids only, so link the heading around an admonition rather than its `id=`. Three rules keep links working:

- **A heading linked from outside its page carries an explicit `{#id}`**, so its wording can change without breaking the link
- **A heading that moves to another page keeps its id**, and gains an entry in the legacy-anchor map, `hkj-book/theme/legacy-anchors.js`, so old links still land on it
- **A heading reworded because its old id would mislead**, such as one that carried a time estimate or a count that has since changed, takes a legacy-anchor entry instead of a pin, so the stale words leave the address bar too
- **A redirect target is document-relative** (`beans.html`), never an absolute versioned URL, or a reader of an older version is sent to the current one

A page redirect keeps the fragment: the book's redirect template, `hkj-book/theme/redirect.hbs`, carries the hash across, so a deep link into a page that moves whole lands on the same section while its id is unchanged. (A reader without JavaScript gets the plain meta refresh, which lands at the top.) No redirect runs for a page that still exists, so a redirect cannot rescue a *section* that moves while its page stays. Prefer keeping the page and moving content within it; where a section must move, pin the id and add the legacy-anchor entry in the same change.

### Link Text

Link text names its destination. Never "below", "above" or "here", and never a bare adjective ("bridged", "refused"), which a screen reader's link list reads out with no context. "See [the sparse PATCH tier](...)", not "see [below](...)".

### Reference Pages

A lookup page (an at-a-glance page, a limits index, an error catalogue, a migration table) opens with the thing the reader came for: its triage table or its matrix. It carries no "What You'll Learn" and no "Key Takeaways", and no epigraph unless its chapter guide names the page as an exception. It links its example code in a foot line, or in an Example Code box where its chapter guide asks for one. The reader visits it holding a question and pays the preamble on every visit.

An FAQ is a reference page too. It opens with its questions in a table, each linked to its answer beside a one-line answer, and each answer's first sentence answers the question before it explains.

A catalogue of messages or limits takes this shape:

1. **A triage table first**, "Find your message" or "Find your limit": a short distinctive fragment, linked to its entry, beside what it means in under ten words. Readers arrive holding a compiler message or a question, not reading top to bottom
2. **Fix-first entries**: a one-sentence summary, then **Fix.**, then the reasoning folded into a collapsible "Why" where it runs past a couple of lines
3. **A severity line** where the page needs one: whether the thing stops the build, warns, or is silent until runtime
4. **One diagram** of which stage spoke (your declaration, the processor, the generated file, your call site)

Entries state their rule and fix in the open. Only the reasoning and the reproducer fold.

### Release Notes

The release history is a chapter: a landing page (`release-history.md`), an upgrade guide (`release-history/upgrading.md`), the unreleased notes (`release-history/unreleased.md`) and the released notes. Those are a page per release from 0.4.0, one for 0.3 and one for 0.1 to 0.2. Never rewrite a released version's notes, apart from the band that opens the page at release (step 8 of "At release"); the readability and spelling checks skip them.

A pull request that changes what a user sees adds its entry to `unreleased.md`:

- **File the entry under its area.** The areas are Mapping, Optics, Effect Paths, Spring, Testing, Build and tooling, and Documentation, in that order. A change to something already in the notes updates that entry rather than adding a second.
- **Keep an entry to one bullet of about 60 words.** A bold lead says what a user can now do, then the issue link, a sentence or two, and a link to the page that holds the detail, where the book has one. The mechanism, the edge cases and a message's exact wording belong on that page.
- **Put its upgrade impact in "Upgrading from" the last release.** A change a running program can notice goes under its area in "What a running program can notice". A shape that stops compiling goes in the table in "What stops a build that compiled". A deprecation goes in "Deprecated for removal", and in "Removals" on `upgrading.md`.

The readability check holds each entry to the prose limits, but not the page to a run length, since a page of entries has no prose run to break up.

At release:

1. **Finish every edit in `unreleased.md` first.** Once it is renamed, the readability and spelling checks stop reading it, so the cut is a rename and a new title only.
2. **Rename it to the version's page**, `vX_Y_Z.md`. Its title becomes `# vX.Y.Z (D Month YYYY) {#vXYZ-d-month-yyyy}`, as in `# v0.4.11 (5 October 2026) {#v0411-5-october-2026}`. Put the `[vX.Y.Z on GitHub](...)` line under it, in place of the not-released line.
3. **Start a fresh `unreleased.md` for the next version.** Keep the skeleton: the title, the not-released line, At a glance, the area headings, and the Upgrading section's headings and tables, emptied.
4. **Repoint what linked to the old unreleased page.** `grep -rn unreleased hkj-book/src hkj-book/theme .github/scripts/announcement.json` finds them: the landing page's first row and its "Following `main`?" bullet, the Upgrading page's section for the release, the legacy-anchor entry for the old unreleased heading, and a site announcement's link. The home page's band links to its page by itself.
5. **Update the landing page and the Upgrading page.** Add the version's row to "Releases at a glance", and its new features to "Since which version?". The Upgrading page's section for the release links to the version page's Upgrading section rather than repeating it, and a section for the next version starts as a pointer to the fresh `unreleased.md`.
6. **Add the page to `SUMMARY.md`,** and chain its Previous and Next links with `python3 .github/scripts/chapter_footers.py reference`. The previous newest release's Previous link then names it, the one edit a released page takes.
7. **Hold the band to the release's headlines.** Before the cut, make the cards in `unreleased.md`'s band the release's strongest headlines, each linked to the page that teaches it, as [The Home Page Band](#the-home-page-band) says. `home.md` holds only the band's marker, so the home page follows the band to the version's page by itself.
8. **Turn the version's band into its "New in" band.** `unreleased.md` already carries a "Coming in" band, so the rename in step 2 brings it along. Drop `hkj-spotlight-snapshot` from its classes and write "New in X.Y.Z" in its eyebrow. A page with no band gets one under the `[vX.Y.Z on GitHub]` line, as its first block. Rename the fixture `release_history_unreleased.java` to `release_history_vX_Y_Z.java`, since the gate looks for a fixture named for the page. The page keeps its band after the home page moves on to the next version. The fresh `unreleased.md` starts without a band, or a fixture, until `main` gains a headline.

### The Home Page Band

The band of cards under the badges on the home page shows what a version brings. It is written once, on that version's page in the release history. `home.md` holds only a marker, `<!-- hkj-spotlight -->`, where the `hkj-spotlight` preprocessor (`.github/scripts/hkj_spotlight_preprocessor.py`) puts the band. It takes the band from `release-history/unreleased.md` when that page has one, and otherwise from the newest release page that has one. It rewrites the band's links for the home page and adds a head link to the page the band came from. The band takes one of two forms:

- **"New in X.Y.Z"** shows the newest release. Step 8 of "At release" sets it on that release's page, so the tag freezes it into that release's copy of the book. `/latest/` keeps showing it until `main` gains a headline of its own. On the home page its head link reads "All changes in X.Y.Z".
- **"Coming in X.Y.Z"** shows what `main` adds for the next release, from `unreleased.md`, so only `/latest/` ever shows it. A second class on the section, `hkj-spotlight-snapshot`, turns the band's accent teal and dashes the lead card. On the home page its head link reads "All changes so far".

A band holds a lead card, which spans the band and always shows, and a pool of others. `hkj-book/theme/spotlight.js` shows two of the others at a time, with a "Show two more" button for the next two. It shuffles their order once per visit, so the home page and the release page show the same pair, and a reload moves on to the next two. With an odd number of others, the last turn shows the first card again beside the last. Without the script a reader sees the first two, so put the strongest there.

A headline is a change a reader would upgrade for, rather than a fix or a refinement. When `main` gains one, the pull request that adds it, or one soon after, gives it a card in `unreleased.md`'s band:

1. **Add the band the first time.** Copy the last release's band under the line that says how to try the snapshot. Add `hkj-spotlight-snapshot` to its classes, write "Coming in X.Y.Z" in its eyebrow, and make the new headline its lead card. Add the fixture `release_history_unreleased.java` for the lead card's code. The home page switches to the new band by itself, and the last release's copy of the book keeps that release's band.
2. **Add the card to the pool.** There is no limit, since a reload shows the next two. Every card added makes the others less likely to be seen, though, so keep to headlines, and drop a card that a later change has overtaken. The lead card holds the headline whose one line of code shows the most.
3. **Give every card a chip, a title and an entry.** The chip is a word or two. The title is a bold link on a line of its own, to the page that teaches the change, and the change has its entry further down the page.
4. **Keep the lead card's code under `<!-- verify -->`.** The snippet gate compiles it against `main`, with names from the page's fixture.

Each card is HTML around Markdown. Keep a blank line on each side of the Markdown, or mdBook passes it through as raw text. Write links in Markdown, relative to `release-history/` (`../optics/...`), not as `<a href>`. mdBook then rewrites `.md` to `.html`, the anchor check sees them, and the preprocessor can rewrite them for the home page. The band on its own page has no head link, since that page is the one the link would point at.

`hkj_spotlight_preprocessor.py --check` holds every band to these rules, in Book Checks and in `hkj-book/check.sh`. It checks for one lead card, a chip and a title on each card, and the eyebrow and class each page calls for. It also refuses a head link on a release page and a band written by hand outside the release history.

Keep the `hkj-spotlight` class names and the marker. A re-deploy of an old tag builds its pages with the current theme and preprocessor, so a renamed class or marker breaks the band in every release's copy.

### Site Announcements

A site announcement is one line of news above every page of the book: an event, a survey, a release candidate to try, or the date a deprecation takes effect. What a release brings belongs in the home page band instead.

It lives in `.github/scripts/announcement.json`, which holds `{}` when there is none. Each deploy of `/latest/` checks the file and copies it to the site root, where `hkj-book/theme/announcement.js` reads it. The bar shows on `/latest/` and on every release's copy from 0.6.0. A copy built before 0.6.0 shows none, unless a re-deploy rebuilds it with the current theme.

Merging the pull request starts that deploy, since it runs on any change under `.github/scripts/`. The bar appears or goes once the deploy and the GitHub Pages build finish, and a browser may keep the old file for ten minutes more.

```json
{
  "id": "survey-2026",
  "text": "The 2026 user survey is open until 30 November.",
  "showUntil": "2026-11-30",
  "link": "https://example.org/hkj-survey-2026",
  "linkText": "Take the survey"
}
```

- **Show one at a time, in one sentence.** The check holds `text` to 160 characters and `linkText` to 40, so the bar stays a line or two on a phone.
- **Write plain text.** The bar shows the text as written, so HTML or Markdown in it shows as tags and brackets.
- **Spell it the British way.** The spelling check does not read JSON, so the review must.
- **Always give a last day.** `showUntil` is the last day it shows, by the reader's own calendar, and the bar hides itself after that without a deploy. Replace the file's contents with `{}` once it has passed.
- **Give new news a new `id`.** A reader who closes the bar does not see that `id` again. A reworded announcement keeps its `id`, but a correction every reader must see takes a new one.
- **Link to an https URL or a path under `/latest/`.** A path such as `/latest/release-history.html` names the same page from every copy, where a relative link would not. `link` and `linkText` go together.
- **Keep the file.** `{}` removes an announcement, and a missing file stops the `/latest/` deploy.

Book Checks and the deploy run `.github/scripts/announcement-check.cjs` on the file. It fails on a field it does not know, a missing field, a date it cannot read, HTML or Markdown in the text, or a link the bar would not show.

To see the bar locally, run `hkj-book/serve.sh`, then copy the file into `hkj-book/book/`. mdBook clears that folder on its next rebuild. A `/latest/` link has no page on the local server, and a closed bar stays closed until the `hkj-announcement-dismissed` entry is cleared from the browser's local storage.

Keep the file readable by the 0.6.0 script, since every copy reads it with the script it was built with. Add optional fields only; never rename, remove, loosen or change the meaning of one. Keep the `/announcement.json` path and the `hkj-announcement-dismissed` key too.

### Headings and Subtitles

Use a question heading where readers arrive holding that question: decision points, troubleshooting, and fine-print entries.

```markdown
## When should you use Monad vs Applicative?
## Why doesn't my bean mapping get `asIso()`?
## Which surfaces throw instead of locating?
```

In the practical lane, a heading names what is taught, or states a thesis, which is the stronger form where the page has a point to make ("Null has an address, not a stack trace", "Bind in the caller, not on the spec").

- Headings use **sentence case**, matching the treated pages (capstone pages keep their Title Case).
- **Before rewording a heading, pin its old anchor** with `{#id}`: see [Anchors](#anchors).
- A content page may carry **one italic subtitle** under its H1: a single sentence under 20 words, imperative or a plain promise, carrying no coinage the page has not glossed.

### Search Descriptions

Search results, link previews and the page's structured data show a one-sentence description, which CI takes from the page itself, in this order:

1. A `<!-- description: ... -->` line, when the page has one.
2. The italic subtitle line (`_..._`) under the H1. An italic H2 tagline does not count.
3. The "What You'll Learn" bullets, as many as fit in 160 characters.
4. The first paragraph of prose.

A top-level chapter introduction, one that `SUMMARY.md` lists at the left margin, opens with a quote, an image or a figurative tagline. None of those describes the page out of context, so the introduction states its description on its first line:

```markdown
<!-- description: Replace a hand-written or MapStruct DTO mapper with code generated at compile time that reports every bad request field at once, each by its path. -->

# Mapping at the Boundary
```

Write it as one sentence of at most 160 characters that says what a reader can do, in the words they would search with. Give any other page one only when its subtitle and bullets would read badly out of context. `.github/scripts/book_sources.py` applies this order and cuts a longer description at a word, with an ellipsis; no check fails.

### Comparison Tables

When comparing related concepts, use markdown tables:

```markdown
| Aspect | Functor | Applicative | Monad |
|--------|---------|-------------|-------|
| Key method | `map` | `ap`, `map2` | `flatMap` |
| Combines | One effect | Independent effects | Sequential effects |
| Use case | Transform values | Parallel validation | Chained operations |
```

Tables work well for:
- Comparing type classes
- Summarising optic types
- Contrasting implementation approaches

### Problem-Solution Structure

When documenting patterns, techniques, or recipes, prefer a problem-solution structure that connects the technique to a real need:

```markdown
### Pattern Name

**The problem:** What challenge does this address? (1-2 sentences)

**The solution:** Code showing the pattern

**Why this works:** Brief rationale (optional, for complex patterns)
```

This structure:
- Engages readers by showing relevance before code
- Makes documentation scannable (readers can skip patterns that do not match their problem)
- Provides context that makes the code memorable

Example:

````markdown
### Fallback Chain

**The problem:** You have multiple sources for the same data, each with different trade-offs.
Try the preferred source first, then fall back to alternatives.

**The solution:**

```java
EitherPath<Error, Config> config =
    Path.either(loadFromFile())
        .recoverWith(e -> Path.either(loadFromEnv()))
        .recoverWith(e -> Path.right(Config.defaults()));
```

Each `recoverWith` only triggers if the previous step failed.
````

### Type Class/Monad Page Structure

Pages documenting type classes or monadic types should follow this structure:

1. **Title** (with descriptive subtitle)
2. **What You'll Learn** admonition
3. **Example Code** link (if applicable)
4. **Introductory paragraph** explaining the purpose
5. **Core concepts** (interface, operations, laws)
6. **Practical examples** (code with explanations)
7. **Common use cases** or "When to use"
8. **Comparison with related types** (if applicable)
9. **Summary or Key Takeaways**
10. **See Also** (internal links)
11. **Further Reading** (external links)
12. **Navigation** (Previous/Next)

A type class page also follows three rules:

- **A type class page names the Path equivalent first.** Before its first `Kind` example, one sentence names the Path method that does the same job for one container, such as `MaybePath.map`, and links Effect Paths.
- **A type class page states its laws in a `Laws` note.** The note states each law pointwise, for functions that never return `null`, and includes a test region that checks the laws with `hkj-test`'s helpers, such as `FunctorLaws`. Where `hkj-test` has no helper for a law, the note says its check is not supported yet.
- **A type class page credits behaviour to the instance that has it.** It says what the type class promises, and names the instance for anything more: accumulating errors is what `Validated`'s `ap` does, not what `Applicative` promises. Where instances differ, a table shows what each one does. A type class method is an interface call on the instance passed in, so a page never calls it compile-time dispatch.

## Diagrams

Two diagram media are in use, each with its ground:

- **Mermaid** (rendered by `mdbook-mermaid`) for *flows and decisions*: decision trees ("which tier does my spec get?"), boundary flows (request → parse → response), sequence-like mechanisms (error paths composing outward), and before/after contrasts. Prefer mermaid wherever the reader follows arrows to an outcome.
- **ASCII**, inside an accessible `<pre>`, for *type shapes and railways*: boxed type diagrams, the railway view, and signature asymmetries (`build : Domain -> DTO`). Transformer pages keep their existing all-ASCII rule (see "Monad Transformer Pages").

Choosing between them, and between one diagram and two:

- Use a **`sequenceDiagram`** where a value travels through participants and comes back changed, such as an error gaining its path as it surfaces
- Use a **grid** (a table, or ASCII) when a decision turns on two independent axes. A flowchart imposes an order those axes do not have
- **A diagram that needs a paragraph to explain its branches is two diagrams.** So is one whose labels run to four lines

### The Diagram Law

Every diagram is a mermaid diagram, a table, or ASCII inside an accessible `<pre>`:

- **No UML and no SVG.** A PlantUML class diagram or a drawn SVG cannot be checked against the code, so it drifts from it, and it bakes in one theme's background. Draw the mechanism in mermaid, or set the comparison out as a table
- **No line art outside an accessible `<pre>`.** In a code fence, a table or a sentence, box-drawing characters and shapes such as ● and ▶ are read out glyph by glyph, with nothing to say what they draw. Put the drawing in `<pre class="hkj-ascii-diagram" role="img" aria-label="...">`, with the class `hkj-railway-diagram` instead for a railway, and the label [Diagrams Everyone Can Read](#diagrams-everyone-can-read) asks for. In code or prose, write `->` or a word
- **A railway takes its colours from classes**, never from a `style` attribute, which ignores the theme. `hkj-rail-ok` marks the success track, `hkj-rail-err` the failure track, `hkj-rail-warn` what accumulates beside the value (a log, warnings) and `hkj-rail-info` what every step reads or threads on (a state, an environment). Each is the theme's own accent, readable in light and dark. A track still carries a label word, such as `Success` or `Log`

Every new diagram keeps the law. `hkj-book/check.sh` and Book Checks enforce it on the chapters listed in `DIAGRAM_LAW_CHAPTERS`, in `.github/scripts/book-prose.cjs`. A chapter joins that list once every page complies, and its chapter guide then says so. In those chapters, `.github/scripts/book-diagram-check.cjs` fails an SVG and line art outside an accessible `<pre>`, and the mermaid check fails a flowchart or state node whose `classDef` sets no fill or no text colour. Two checks hold on every page of the book: a `style` attribute in a `<pre>` fails, and so does a mermaid diagram that lacks an `accTitle` or an `accDescr`.

### Theme-Safe Mermaid Colours

The book renders in both light (Latte) and dark (Frappé/Macchiato/Mocha) themes, and mermaid renders **once at page load** (a theme switch between light and dark triggers a reload via `mermaid-init.js`). Every diagram must therefore be self-contained:

- Give **every node** an explicit `classDef` with both `fill` and `color` (text); never inherit the page background
- Use the house palette: mid-tone pastel fills with near-black text, readable on both light and dark page backgrounds:

```text
classDef wire fill:#8caaee,stroke:#1e66f5,color:#232634
classDef domain fill:#a6d189,stroke:#40a02b,color:#232634
classDef tier fill:#a6d189,stroke:#40a02b,color:#232634
classDef error fill:#e78284,stroke:#d20f39,color:#232634
classDef decision fill:#e5c890,stroke:#df8e1d,color:#232634
```

- Semantics stay consistent across the book: blue = wire/outside data or neutral process steps, green = domain/trusted/successful outcomes (including the outcome leaves of a decision flow), red = errors/rejections/failing steps, yellow = decision points
- Never encode meaning in colour alone; every node carries a label that works in monochrome
- Keep diagrams small (roughly 12 nodes or fewer); a diagram that needs scrolling should be two diagrams
- The explicit-`classDef` rule applies to flowcharts and state diagrams (states take the same palette via `classDef`/`class`). Sequence diagrams have no per-node `classDef`: their lines, lifelines and typed-participant icons are theme-managed by `mermaid-init.js`'s light/dark switch, which is already theme-safe; merge specific `themeVariables` only when a filled element needs the palette, and never override `theme` per diagram (a fixed theme would break whichever page background it was not designed for)

### Diagrams Everyone Can Read

- **Declare `accTitle` and `accDescr`** on every mermaid diagram. Without them a screen reader announces the node labels in document order and none of the arrows
- **Put the diagram's conclusion in a sentence** beside it ("In words: a bean whose properties are only read maps parse-only"). It serves screen-reader users, print, and anyone skimming
- **Keep the natural width at or below the 750px content column.** A wider diagram is scaled down to fit, so a 16px label can render at 4px on a phone. Prefer `TD` over `LR` for anything with long labels, and shorten labels before accepting the shrink
- **ASCII diagrams** use `<pre class="hkj-ascii-diagram" role="img" aria-label="...">`, whose label carries the same sentence. Box-drawing characters are read out glyph by glyph otherwise, so avoid long rules as separators

## Admonition Types

Use the following admonition types consistently:

| Type | Usage |
|------|-------|
| `info` | "What You'll Learn", "Key Takeaways", "Hands-On Learning", "In This Chapter" |
| `tip` | "Further Reading", "See Also", "Why this matters", "At the Spring boundary", "You can ship now", "Plain Java wins here" |
| `example` | Links to example code |
| `note` | Important clarifications, "Related Types", additional context |
| `warning` | Potential pitfalls or common mistakes |
| `question` | A [checkpoint](#checkpoints) question, never collapsed |
| `success` | A checkpoint answer, always `collapsible=true` |
| `abstract` | A Core Types page's type card, "*Type* at a glance" |

## Code Formatting

### Java code in hkj-book must be verified

Hand-written Java in a book page drifts: nothing compiles it, so it rots silently and readers copy
code that does not build. Prefer, in this order:

1. **Include it from a compiled example.** Anchor the code in
   `hkj-examples/src/main/java/org/higherkindedj/example/book/**` and `{{#include}}` it. The page then
   renders code the build compiles *and runs*, so it cannot drift, and a runnable example also proves
   the output comments the page asserts. Put each output comment on a line of its own, after the
   statement whose value it shows, and print that same value: bind it to a variable in the region and
   print the variable after it. A comment at the end of a code line is not checked, and nor is a value
   the example computes again outside the region. Only a comment in a recognised shape is a claim: a
   number, a boolean or `Nothing`, or a printed value opening with `[`, `Name(` or `Name[`. The gate
   reads any other comment as explanation and checks nothing, so shape a printed value to be claimed.
   A page that shows a program's whole output as a block after the code includes that block from a
   golden file too, and `BookExampleOutputTest` holds the file to what `main` prints
   (`hkj-examples/BOOK-SNIPPETS.md` says how to register one).
2. **Mark the fence `<!-- verify -->`.** The gate compiles a copy of it against the real library and
   the real annotation processor. Use this only when the snippet cannot be runnable code (a shape
   written against abstract type variables, for instance).
3. **Mark a refused shape `<!-- verify:rejects "quoted diagnostic" -->`**, or `verify:reports` where
   the code builds and the processor or the HKJ checker raises a note or a warning about it. A page
   that says "the processor rejects this" is making a claim, and this is what holds it to one; the
   quoted fragment is what rots when a diagnostic is reworded.
4. A plain fence, verified by nothing, is a last resort. Three ratchets fail the build if the number
   of includes, verified snippets or quoted diagnostics falls, so it cannot become the default by
   accident.

**A verified diagnostic must be visible.** The fragment quoted in a `verify:rejects` or
`verify:reports` marker lives in an HTML comment, which no reader can see, search or find with
Ctrl-F. Show the same message as visible text beside the block, and never collapse a block whose
purpose is to show a diagnostic. A page that says "the processor refuses this" is making a claim
the reader will one day paste into a search box; give them the words.

**A claim about another library is proved with that library.** What Jackson binds, rejects or
truncates, for example, is asserted in the page's test through the real library, never stated from
memory.

**Code a chapter shows on more than one page is included from one region.** A showcase, such as the
Foundations chapter's one-liner, is written once in a compiled example, and each page that shows it
includes that region. A typed copy is checked by nothing, and drifts from the original at its first
change.

See `hkj-examples/BOOK-SNIPPETS.md`, and run `./gradlew :hkj-examples:test :hkj-examples:bookVerify`.

### Code Blocks

Use triple backticks with language specifier:

````markdown
```java
// Java code here
```
````

**A page shows its imports.** Its first snippet shows the import lines a reader would type, static imports such as `MAYBE` or `maybe()` included, as single-type imports. A page that uses `import module org.higherkindedj.core;` says the library must be resolved as a module: required in `module-info.java`, or added with `--add-modules`.

### Resilience Chains

Chain the `with*` combinators innermost first: `withCircuitBreaker`, `withRetry`, `withBulkhead`, `withTimeout`. Each wraps everything chained before it, so this is the nesting `ResilienceBuilder` applies. Write a builder's calls in the same order, though it accepts any. Static combinators, such as `EitherPath.withRetry(step, policy)`, `Retry.retryTask` and `breaker.protect`, nest by argument: put the breaker innermost there too. A time limit on each attempt is the breaker's `callTimeout`, not a second `withTimeout` inside the retry.

A retry stops at an open circuit by itself, unless its policy retries the rejection and waits it out with `delayFrom(RetryAfterHint::read)`, so a chain needs no predicate to exclude `CircuitOpenException`. Give a retry a policy that names what it retries, such as `retryOn(UncheckedIOException.class)`, where only some failures are worth repeating: `retryOn` matches the class thrown, not its cause. `RetryAfterHint::read` reads a server's `Retry-After` and the circuit's wait alike, so a request-path policy that waits for the server and should stop at the circuit names what it retries. On `VResultPath` and `EitherPath`, that stop does not reach the `Left` a breaker's `onOpen` gives: a `retryOn` predicate that selects it retries it, so leave it out unless the policy reads its wait.

Put the breaker straight after the retry only with a comment, in the chain or in the comment lines just above it, that contains "breaker outside the retry" followed by why. A string that holds those words does not count. "The Breaker Outside the Retry", in `hkj-book/src/resilience/combined.md`, gives the cost. `BookResilienceOrderTest` checks the order of every fluent chain in the Java fences of the book and the skills, and in the examples and tutorials. It does not read static nesting, retry policies, or code in comments.

### Inline Code

Use backticks for:
- Method names: `map`, `flatMap`, `of`
- Class names: `Functor`, `Monad`, `Kind<F, A>`
- Package names: `org.higherkindedj.hkt`

## Terminology

- Use "type class" (two words) not "typeclass"
- Use "Higher-Kinded-J" when referring to the library by name
- Use "higher-kinded types" or "HKT" when referring to the concept

## File Naming

- Use lowercase with underscores for markdown files: `monad_error.md`
- Match the SUMMARY.md structure for consistency

## Chapter Structure

Within a chapter, pages should follow this order:
1. Chapter introduction (`ch_intro.md`)
2. The pages a reader needs to ship, ordered by what they do first. Where the everyday API is built on concepts, these pages teach the API and then name what it is made of. A chapter that groups its contents calls them **Ship**
3. The concept pages and the more advanced topics, read when a task needs them (**On demand**)
4. Reference pages, for a reader holding a question (**Look it up**)

### Chapter Guides

A chapter can add rules of its own in a guide beside this one: which page a change goes on, where
each kind of rule lives, how its examples are laid out. A change to such a chapter follows both
guides, and the chapter guide links here rather than repeating this guide.

| Chapter | Directory | Guide |
|---|---|---|
| Mapping at the Boundary | `hkj-book/src/mapping/` | [Mapping Chapter Guide](MAPPING-CHAPTER-GUIDE.md) |
| Optics | `hkj-book/src/optics/` | [Optics Chapter Guide](OPTICS-CHAPTER-GUIDE.md) |
| Foundations | `hkj-book/src/hkts/`, `functional/` and `monads/`, as `SUMMARY.md` lists them | [Foundations Chapter Guide](FOUNDATIONS-CHAPTER-GUIDE.md) |
| Effect Path API | `hkj-book/src/effect/` and `resilience/` | [Effect Chapter Guide](EFFECT-CHAPTER-GUIDE.md) |

To give a chapter a guide, write `docs/<CHAPTER>-CHAPTER-GUIDE.md` and add its row here. Procedure
and traps for Claude Code sessions go in the `book-authoring` skill, as a
`reference/<chapter>.md` file beside its `SKILL.md`, with a matching line in that skill.

### One Cast per Chapter

A chapter keeps **one running cast** of example types, so a reader's attention goes to the feature rather than to a new pair of records in every section. Introducing a new pair needs a reason: the feature needs a shape the cast does not have. A chapter whose examples accumulate one-off types (a new domain record per section) reads as a series of unrelated notes, and nothing accumulates towards its capstone.

- **Reuse a cast member where its shape fits the feature**, including the tier it lands in: a type that turns a plain copy into a validated one changes what the page teaches.
- **A new shape comes from the cast's world.** Name a supporting type for its role there (a courier beside a customer), and never clone a cast member under a new name for the same role.
- **A guest star from outside that world needs a stated reason.** First ask whether the cast's world could hold a type with those components. If it could not, say why in a comment above the type. A width proof with placeholder components needs no role.

## Problem-First Structure for Advanced Topics

Pages in advanced topic chapters should lead with a concrete problem before introducing the abstraction:

1. **Show the pain**: A short code snippet (5-15 lines) demonstrating the problem the reader faces without this tool
2. **Name the problem**: One or two sentences explaining why this hurts
3. **Show the solution**: The same scenario using the documented tool
4. **Explain**: How and why the solution works

This structure ensures readers understand *why* they need a concept before learning *how* it works. Reference material (type signatures, witness types, helper utilities) should still be present but positioned after the narrative arc, typically inside admonitions so the teaching flow is not interrupted.

**The pain is the reader's best Java, not a strawman**, on any page that shows the pain. Show the code a careful developer would write today: a Lombok `@With` chain rather than a hand-written constructor cascade, Jackson's JSON Pointer rather than a hand-rolled tree walk. A reader who knows a better way stops trusting the page at the weak example. Where plain Java wins, say so in a tip titled "Plain Java wins here", and say what the library adds anyway, if anything.

## Monad Transformer Pages

Pages documenting individual monad transformers (e.g. `eithert_transformer.md`, `readert_transformer.md`) follow a stricter template than general advanced topics. The goal is to ensure every transformer page reads consistently and emphasises the Effect Path API as the recommended starting point.

### Required Page Structure

Each per-transformer page must use the following structure, in this order:

1. **Title** with descriptive subtitle and optional epigraph
2. **What You'll Learn** admonition
3. **See Example Code** admonition with link to the runnable example
4. **Path First, Stack Later** note that points readers at the equivalent Path type
5. **The Problem**: 5 to 15 lines of imperative code demonstrating the pain
6. **The Solution**: the same scenario expressed through the transformer, ideally with a `For` comprehension
7. **The Railway View**: ASCII diagram showing the success and failure tracks
8. **How It Works**: ASCII type diagram (no UML or generated SVGs) and short explanation of the type parameters
9. **Setting Up the Monad**: constructor for the `*Monad` instance, plus a Witness/Helper note
10. **Key Operations**: table or admonition listing the core methods
11. **Creating Instances**: tour of the static factory methods
12. **Real-World Example**: one substantial worked example using `For` comprehension
13. **Transforming the Outer Monad with `mapT`**: short section with a `mapT` example and a `mapT vs map` note
14. **Common Mistakes** warning admonition
15. **See Also** admonition with internal links
16. **Further Reading** (optional) with external links
17. **Navigation** (Previous/Next)

### Effect Path First in Examples

Code samples on transformer pages should follow this order of preference:

1. **First example**: show the problem solved with the corresponding Effect Path type (e.g. `EitherPath`, `MaybePath`). This emphasises that most readers do not need the raw transformer.
2. **Second example**: show the transformer-based solution using `For.from(...)` syntax to keep witness types localised.
3. **Reference material**: explicit `flatMap` chains and raw `Kind<>` ceremony belong in admonitions or later sections, not in the headline example.

The pattern is: *Effect Path first, transformer second, raw `Kind` only when illustrating the underlying mechanism.*

### `For` Comprehension Over Raw `flatMap`

Real-world examples must prefer `For.from(monad, ...)` over chained `flatMap` calls. The witness types are noisy when written inline; `For` keeps them at the top of the comprehension and lets the body read like a sequence of named bindings.

When a chained `flatMap` example is genuinely useful (e.g. to show the mechanism), keep it short and place it after the `For` example, not before.

### No UML or SVG Class Diagrams

Per-transformer pages should not embed UML or generated SVG class diagrams. They are difficult to maintain, add little to the reader's understanding, and do not match the lightweight, code-first style of the rest of the chapter. Use the boxed ASCII type diagram (under "How It Works") and the railway diagram (under "The Railway View") instead.

### Reducing `Kind` Ceremony

The single biggest barrier to reading transformer pages is the volume of `EITHER_T.widen(...)`, `OPTIONAL_T.narrow(...)`, and `Kind<XKind.Witness<F, ...>, A>` annotations. Apply the following rules:

- Use `var` for local variables whose type is obvious from context
- Push `widen`/`narrow` calls into a dedicated "Working with Kind" admonition rather than scattering them through the headline example
- Prefer `For.from(monad, ...)` so that `Kind<>` types appear at the comprehension boundary and not inside every step
- When a code sample demonstrates a single concept, omit unrelated ceremony

### Cross-References

Every transformer page should link to:

- The corresponding **Effect Path type** (e.g. `EitherT` links to `EitherPath`)
- The relevant **MTL capability** if one exists (e.g. `ReaderT` links to `MonadReader`)
- The **Stack Archetypes** page when an archetype matches the transformer's primary use case

## Checklist for New Pages

When creating a new documentation page, ensure:

- [ ] Title is clear and descriptive
- [ ] "What You'll Learn" admonition is present
- [ ] Example code links are included (if applicable)
- [ ] Sections are separated with horizontal rules
- [ ] "Key Takeaways" uses info admonition (if applicable)
- [ ] The practical lane ends at a "You can ship now" tip (content pages)
- [ ] "See Also" section for internal links (if applicable)
- [ ] "Further Reading" section with validated external links
- [ ] Previous/Next navigation links at the end
- [ ] British English spelling throughout
- [ ] No decorative emojis (the ✅/❌ status markers are allowed)
- [ ] No GitHub issue or pull-request references (the release history is the only exception)
- [ ] All code examples are properly formatted, and every Java block is included from a compiled example or carries a verify marker
- [ ] Prose limits met: no sentence over 35 words in the lane, one rule per bullet, rules with three or more cases as tables
- [ ] Fine print is in a trailing section, not interleaved; enforced rules live in the chapter's rules page where it has one
- [ ] Coinages glossed or linked at first use, and a Java idiom anchor where a new abstraction appears
- [ ] Diagrams declare `accTitle`/`accDescr` and are summarised in a sentence
- [ ] Headings linked from elsewhere carry an explicit `{#id}`
- [ ] Any quoted diagnostic is visible, not only inside a verify marker

## Checklist for Chapter Introductions

When creating a chapter introduction page (`ch_intro.md`), ensure:

- [ ] Title reflects the chapter theme
- [ ] Opening quote and introductory prose
- [ ] For a top-level chapter, a `<!-- description: ... -->` first line, since the quote cannot describe the page (see Search Descriptions)
- [ ] "In This Chapter" admonition with **expanded descriptions** (1-2 sentences per item, not just brief phrases)
- [ ] "Chapter Contents" section with numbered links and brief descriptions
- [ ] "In This Chapter" and "Chapter Contents" are distinct (expanded context vs. brief navigation)
- [ ] **Next** link to the first page in the chapter (no Previous link, unless the chapter is nested inside another chapter's reading order; see Navigation Links)
- [ ] Hard prerequisites (JDK version, preview flags, processor path) stated in the first screen
- [ ] British English spelling throughout
- [ ] No decorative emojis (the ✅/❌ status markers are allowed)
