# Effect Chapter Guide

This guide holds the rules particular to the book's Effect Path chapter (`hkj-book/src/effect/` and
`hkj-book/src/resilience/`) and the examples behind it. The [Style Guide](STYLE-GUIDE.md) applies
here as everywhere, and this guide links to it rather than repeating it. Follow both in every pull
request that touches the chapter, including a feature pull request that changes what a Path, a
resilience combinator or a context does.

## Reading Lanes

The chapter's pages form three reading lanes, the Style Guide's groups. A change goes on the page
whose reader needs it.

| Lane | Pages | Reader and job |
|---|---|---|
| Ship | `ch_intro`, `quickstart`, `effect_path_overview`, `path_either`, `path_validation`, `forpath_comprehension`, `path_vtask`, `path_vresult`, `capstone`, `self_check` | Reads in order, then stops and writes a service method with typed errors. |
| On demand | Four groups, each under its first page: the other Path types (`path_types`), composition (`composition`, with `migration_cookbook` and `patterns`), Effects with Optics (`focus_integration`), and Advanced Paths (`advanced_topics`, with `advanced_effects` and the three request-context pages under it, the effect handlers and `resilience/`) | Reads one page when a task needs it. |
| Look it up | Look It Up (`look_it_up`) and its pages: `capabilities`, `conversions`, `compiler_errors`, `production_readiness` | Arrives holding a question or a compiler message. |

`SUMMARY.md` holds the order, and the chapter intro's Chapter Contents lists the lanes. The Ship
pages sit directly under the chapter, so the sidebar shows the lane first.

- **A page changes its URL only when it folds into another**, and then `hkj-book/book.toml` takes a
  redirect to the page that now answers it. The redirect carries a reader's `#fragment` across
  only when its target names none, so the folded page's headings keep their ids on the new page,
  or take entries in `hkj-book/theme/legacy-anchors.js`, keyed by the new page with the old id.
  Where those ids would clash with the new
  page's own, such as a second `Creation`, the folded headings take new ids and the redirect names
  the folded section, as OptionalPath's does on the MaybePath page. Readers, other chapters and the HKJ checker's
  messages link to these pages, and mdbook URLs follow files rather than sidebar nesting, so a
  reorder moves nothing. Headings keep their ids as the Style Guide's
  [Anchors](STYLE-GUIDE.md#anchors) rules say. A heading removed from a page takes an entry in
  `hkj-book/theme/legacy-anchors.js`.
- **A page that belongs to another chapter's reader moves in `SUMMARY.md` only.** Its file stays
  where it is, so its URL holds.
- **A new page needs a reader no existing page serves.** It joins its lane or group in the intro's
  contents and takes its place in `SUMMARY.md`.
- **Previous and Next follow `SUMMARY.md`.** After reordering it, regenerate them with
  `python3 .github/scripts/chapter_footers.py effect`, and check them with `--check`.

## What Belongs in This Chapter

**The Effect chapter owns what application code writes on a Path. Foundations owns the type, and
anything written on the type.** So the VTaskPath page keeps `parZipWith`, `withTimeout` and `run()`
on the Path, and links `Par`, `Scope` and `Resource` on their Foundations pages. It does not teach
them again.

Each topic has one home, and other pages link to it. A topic that is not yet in its home moves there
when its page is next rewritten:

| Topic | Home |
|---|---|
| Running steps at once | `composition.md` |
| Retry, breaker, bulkhead, saga | their `resilience/` pages |
| The order of a resilience chain | `resilience/combined.md` |
| The bracket pattern | `path_io.md` |
| Converting between Path types | `conversions.md` |
| Common mistakes in a chain | `composition.md` |
| The Focus bridge | `optics/focus_effects.md` |

**"Context" has two meanings, and each has its own pages.** `ErrorContext`, the Optional contexts,
`ConfigContext` and `MutableContext` wrap a monad transformer; their files are in `effect/`, and
`SUMMARY.md` lists them in the Transformers chapter, after Stack Archetypes. `RequestContext`,
`SecurityContext` and Context vs ConfigContext carry request data in a `ScopedValue`, and sit under
Reader, State and Writer Paths. A page on one names the other only to tell them apart.

## Page Furniture

Each kind of page carries the same parts. The Style Guide defines each part, apart from the Path
card, which [Path Pages](#path-pages) defines. This table says which pages take it, and a page takes
its furniture when it is next rewritten.

| Page | Carries | Leaves out |
|---|---|---|
| Chapter intro | description line, title, italic subtitle, epigraph, a routing table, the lanes, Next | an Example Code box per lane |
| Group intro | italic subtitle, at most 400 words, one compiled example, "Pages in this group", Previous and Next | "What You'll Learn", "Key Takeaways", teaching sections |
| Ship page | subtitle, "What You'll Learn" of at most five outcomes, the payoff code first, a railway where the track changes, two checkpoints, "See Also" of at most four links, Previous and Next | "Key Takeaways", which the checkpoints replace |
| Path page | subtitle, the Path card, the Path in use, Creation and the methods, "The fine print" last, "See Also", Previous and Next | "Key Takeaways" |
| Recipe page (`migration_cookbook`, `patterns`) | subtitle, a table that finds the recipe, an Example Code box, one job for each recipe, "See Also", Previous and Next | "What You'll Learn", "Key Takeaways", checkpoints |
| Look it up page, Look It Up itself included | subtitle, a table for finding the answer first, an Example Code box where the page has example files | "What You'll Learn", "Key Takeaways" |

- **A group's introduction is a file of its own**, as the Style Guide's
  [Group Introductions](STYLE-GUIDE.md#group-introductions) describe, and a page's title names its
  own content. A group whose first page still teaches gets its introduction when that page is next
  rewritten. `path_types` and `composition` are the exceptions: the first section of each is the
  decision table its group is for, so it introduces the group as it is.
- **"Key Takeaways" stays only on a page with no checkpoints.**
- **An epigraph that bridges into its page's subject stays**, whatever kind of page it is on. On a
  Path page it comes after the card, with its bridge, as on the IOPath page, whose "Buy the ticket"
  names the moment `unsafeRun()` is called. On `capabilities`, `conversions` and `patterns` it comes
  after the table that finds the answer. Propose removing one only when it has no bridge, and
  then offer a replacement.
- **A Path page whose type a controller can return carries an "At the Spring boundary" tip**, as
  the Style Guide's rule for signposting integrations says.

## Path Pages

A Path page is where a search for that Path lands, so the Style Guide's
[A Type's Page Answers a Search First](STYLE-GUIDE.md#a-types-page-answers-a-search-first) applies
to it. Its first screen is the Path card, an `abstract` admonition titled "`EitherPath` at a
glance", with these rows:

| Row | Says |
|---|---|
| Holds | the type it wraps, such as `Either<E, A>` |
| Replaces | the Java a reader writes today, such as `try`/`catch` with a result type, `Optional`, or `CompletableFuture.supplyAsync` |
| Fails with | what the failure track carries |
| Runs when | at once, or when `run()` or `unsafeRun()` is called, and on which thread |
| Type page | the Foundations page for the wrapped type |
| Choose it when | one sentence, and a link to Path Types Overview |

The Path in use comes next, then Creation and the methods table. `## The fine print` comes last.

## Claims About Behaviour

- **A sentence about behaviour is proved.** Where a page says when an effect runs, on which thread,
  what an interrupt or a timeout does, or what crosses to another thread, a test proves it, and the
  page includes the region beside the sentence. The snippet gate proves that code compiles, which
  says nothing of when it runs.
- **When a Path runs has one home.** The "When Does It Run, and Where?" table on Path Types Overview
  (`path_types.md#when-does-it-run`) says it for the everyday Paths, and `EffectBehaviourClaims`
  holds each row. A Path card's "Runs when" row links that section when the card is written, and a
  page that says more adds its own test.
- **A copyable chain is a recommendation.** A resilience chain follows the Style Guide's
  [Resilience Chains](STYLE-GUIDE.md#resilience-chains) order, which `BookResilienceOrderTest`
  checks. A page that warns against a practice shows no unmarked example of it: the refused shape
  takes a `verify:rejects` marker, or a comment on the line that says it is the mistake.
- **A look-it-up table is tested against the library.** `BookPathCapabilityTest` builds the
  capability table and the hierarchy from the library. When a Path type changes, it fails and
  prints the text to copy in. `BookPathConversionTest` fails when a conversion has no row or a row
  has no conversion. You write the notes by hand. That test runs each conversion between two
  deferred Paths, to check what its note says about when the source runs.
  `ProductionBookTest` holds the stack traces on Production Readiness, and which chains overflow.
- **A cost is stated in bytes, and held by a benchmark.** Name what a step allocates, take the figure
  from a line in `hkj-benchmarks/allocation-baseline.txt`, which CI checks, and quote no times: they
  differ on every machine.
- **A Before and its After give the same answers.** Each pair on the migration page runs on the same
  inputs in `MigrationBookTest`.
- **A payment is not retried**, unless the example shows the idempotency key that makes the retry
  safe.
- **The request-context table is tested.** `RequestCrossingTest` runs every operator the table on
  `context_request.md` lists. An operator that starts a thread takes a row in the table and in the
  test together.

## Examples

- **A new or rewritten page's compiled examples live in `hkj-examples`** under
  `org.higherkindedj.example.book.effect`, as a `<Topic>Book.java` beside a `<Topic>BookTest.java`
  that holds the page's claims, as the `pathsource` package does. Older programs in
  `org.higherkindedj.example.effect` stay linked from "See Example Code" boxes.
- **A new or rewritten Ship page takes every runnable block as an include** from those files, as the
  Style Guide's [Java code in hkj-book must be verified](STYLE-GUIDE.md#java-code-in-hkj-book-must-be-verified)
  rule says, and its test asserts what the block prints.
- **A new or rewritten page takes its cast from the order service**, which the Mapping and Optics
  chapters use, so a name keeps one shape across the three. A page takes the cast when it is next
  rewritten, so `capabilities` still has its own. The Style Guide's
  [One Cast per Chapter](STYLE-GUIDE.md#one-cast-per-chapter) says when a page may add a type. Off
  the cast, each for the reason given: `@PathSource`'s own types; the `GenericPath` and
  `OptionalPath` sections; a compiler-error reproducer; and the pages on how `Free` works.
- **A stand-in call returns what the reader's framework returns.** On a new or rewritten page a
  repository's `findById` gives an `Optional`, as Spring Data's does. `JpaOrders` is that
  repository.
- **A fixture never gives a JDK, logging or library method a signature the real one lacks.** A
  reader copies the call, not the fixture.

### The Cast Sheet

The order service takes an order through six steps, in the order the capstone runs them. A Ship page teaches its Path on the step this
table gives it, when it is next rewritten.

| Step | What happens | The page that teaches on it |
|---|---|---|
| validate | the request's name, email address and each line are checked, and every fault is kept under its field | ValidationPath |
| find | `jpaOrders.findById(id)` gives an `Optional`, and a missing order becomes `NotFound`; the capstone also refuses one that has shipped or been paid for | Quickstart, The Railway |
| price | the rate and the courier's quote are fetched at the same time; a courier that cannot be reached leaves the standard delivery charge | VTaskPath; ForPath, for `par()` over the same two calls; The Railway, for the courier's quote alone and its fallback |
| pay | the gateway is charged, and its refusal becomes the service's error; the charge has a time limit and is never retried; the ForPath page's version needs the order, its total and the receipt together | EitherPath for the typed errors, VResultPath for the time limit, ForPath for the three values |
| save | the Quickstart's save refuses an order whose record has shipped, with `AlreadyShipped`; the capstone's stores the order as paid, having refused earlier | Quickstart |
| notify | the customer is told, and a failed notice does not fail the order | Capstone: Placing an Order (`capstone.md`), which also runs all six in one method |

The roles those steps call live in `org.higherkindedj.example.book.effect`, the parent of the page
packages, so every page shares them. The Effect API journey's exercises, in `tutorial/effect`, call
them too, so a change to a role changes the exercises and their solutions:

- `JpaOrders`, with `InMemoryJpaOrders`: a repository shaped like Spring Data's, whose search gives
  an `Optional` and whose save refuses nothing. Foundations' `OrderRepository` fills the same role
  with Paths for return types, which is what a reader has once this chapter is read, not before.
- `Rates` and `Courier`: two remote services whose calls block and may throw an `IOException`. They
  have the shape the Foundations VTask page declares for the same roles. `StubRates`
  and `StubCourier` have the ones the ForPath and VTaskPath pages and the capstone call.
- `Notifier`, with `StubNotifier`: the service that tells a customer their order is paid for. Its
  call blocks and may throw, and the stub counts what it was asked to send.
- `PaymentGateway`, with `PaymentReceipt` and `GatewayDeclined`: a charge that answers with a
  receipt or the gateway's own refusal. `StubGateway` stands in for it and counts its charges, so a
  test can say when a card was charged and how many times.
- `OrderError`, in `org.higherkindedj.example.book.foundations`: the service's errors, which the
  Foundations chapter shares. `CheckoutError`, beside it, is an `OrderError` that groups the cases
  checking out adds, so a Foundations switch handles them in one arm: `PaymentDeclined` and
  `PaymentUnavailable` from paying, and `Rejected` and `AlreadyPaid`, which the capstone adds for a
  refused request and for an order that has been paid for. The Mapping chapter's Merge and Envelopes page keeps an `OrderError` of its own, shaped
  for its envelope.

**An On demand or Look it up page takes a job of its own from the same service**, so a reader who
arrives from a search meets the cast the lane uses:

| Page | Its job | Code |
|---|---|---|
| MaybePath | how many of an item an order holds, where no order and no line are both "none" | `maybe/MaybePathBook` |
| TryPath | a price parsed from a supplier's feed, where reading and parsing can each throw | `trypath/TryPathBook` |
| EitherOrBothPath | a line sent as ordered, sent as its replacement with a warning, or refused | `EitherOrBothPathBook` |
| IOPath | a payment written to the ledger with `bracket`, described first and run later | `io/IOPathBook` |
| VStreamPath | the nightly walk through stored orders, a page at a time | `vstream/VStreamPathBook` |
| Composition Patterns | two orders' totals joined, and the rate and the courier asked at the same time | `composition/CompositionBook` |
| Coming from `try`/`catch`, `Optional` and `CompletableFuture` | six jobs, each written both ways, from a courier's quote to a corrected email address | `migration/MigrationBook` |
| Cookbook | a nested checkout form, and an order found, charged for and handed to callers that take no Path | `cookbook/CookbookBook` |
| Type Conversions | an order's price, its delivery charge and its receipt, each crossing to the service's `EitherPath` | `conversions/ConversionsBook` |
| Production Readiness | an order labelled by its first item, where an order with no lines is the bug, and a count of orders by the page | `production/ProductionBook` |
| Effects with Optics, and its worked example | a stored order reached through an effect, and one line's quantity changed | `focus/FocusEffectBook`, `focus/SetQuantityBook`, with `EditError` for the change's own errors |

FreePath, FreeApPath and Custom Paths with `@PathSource` stay off the cast, since each teaches
machinery that a small language of its own shows with nothing else in the way. The Free pages point
to Effect Handlers, where an instruction set meets the order service.

**The lane closes with a self-check.** `self_check.md` is all checkpoints, as the Style Guide's
Checkpoints section describes, and is the one Ship page with no "What You'll Learn", no Path card and no railway. Its code is
`SelfCheckBook` and `SelfCheckBookTest` in `org.higherkindedj.example.book.effect.selfcheck`. A
question there asks about a Ship page only, so a page that leaves the lane takes its question with it.

**The chapter has one Spring endpoint.** `OrderController` sits with the capstone's tests in
`org.higherkindedj.example.book.effect.capstone`, in test scope, so the examples' own artifact stays
free of Spring. `effect-capstone-statuses.properties` gives each `OrderError` its status, except
`NotFound`, which the starter answers with 404 from its name. `OrderControllerTest` holds each
status, and holds the page's transcript against a golden file.

**A railway that shows one run is drawn by the run.** `RailTrace` names each step as a chain is
built and marks the track each one left its value on. When a page first uses it, add a test that
compares its `html()` form with a golden file, and include that file in the railway's `<pre>`, so
the figure cannot drift from the code. A chain whose later steps are reached only when it runs,
such as a `ForPath` comprehension, names them ahead with `expecting`, so a step the run skips is
still drawn. `RailTrace` refuses a line wider than the 44 columns
[Railway Diagrams](#railway-diagrams) allows. A railway that shows a rule, such as what `recover`
does, is still drawn by hand.

## Railway Diagrams

The Style Guide's [Diagrams](STYLE-GUIDE.md#diagrams) rules hold here.
`hkj-book/check.sh` and Book Checks hold the chapter, its Resilience pages included, to the
[Diagram Law](STYLE-GUIDE.md#the-diagram-law): they fail line art outside an accessible `<pre>`, and
a flowchart or state node whose class sets no fill or no text colour. The law also says how a
railway is marked up: the `<pre>` it sits in, its `aria-label`, and the classes that colour its
tracks. A new or redrawn railway keeps two more rules:

- it is at most 44 columns wide, so it fits a phone;
- each track carries a word that names what it holds, such as `Right` and `Left`, so the figure
  reads without colour.

## Checks

Run these before opening the pull request:

```bash
./gradlew :hkj-examples:test :hkj-examples:bookVerify    # the pages' tests, then the book gate
hkj-book/check.sh                                        # headings, links, diagrams, readability
python3 .github/scripts/chapter_footers.py effect --check  # Previous and Next match SUMMARY.md
hkj-book/serve.sh                                        # render with the pinned mdbook
```

`serve.sh` serves until you stop it. On a pull request into `main`, CI runs the same Gradle tasks.
The readability counts are a ratchet, used as the Style Guide's
[Prose Limits](STYLE-GUIDE.md#prose-limits) section describes.

Claude Code sessions in this repository can load the `book-authoring` skill
(`.claude/skills/book-authoring/`), which carries the procedure and the traps. This guide stays the
source of truth for the rules.
