# Thymeleaf and htmx Showcase

A short tour built with Higher-Kinded-J, Thymeleaf and htmx. Run it, open it in a
browser, and click through.

```bash
./gradlew :hkj-spring:thymeleaf-example:bootRun   # http://localhost:8082
```

In a GitHub Codespace the dev container forwards port 8082, so the Ports tab opens it.

## What to try

- **Previous and Next.** htmx asks for the panel alone and swaps it into the page. The address bar
  follows, so the back button and a reload still work. The first step has no Previous link and the
  last has no Next: the page holds both as a `Maybe`, and the template renders each link with
  `hkj:just`.
- **The step after the last.** The tour does not have it, so the controller's `Either` is a `Left`.
  The starter renders it at 404, in the view the `Left` names, and htmx 4 swaps a 404 in like any
  other response.

## How it is built

| File | Role |
|---|---|
| `tour/Tour.java` | The steps. `page(number)` answers a `Maybe<StepPage>`. A step may name a demo. |
| `tour/StepPage.java` | A step with the steps either side of it, each a `Maybe<Step>`. |
| `tour/StepNotFound.java` | The `Left`. A `ViewCarrier`, so it names the view it renders in. |
| `tour/Samples.java` | The values the demos read. |
| `tour/TourController.java` | Returns `Either<StepNotFound, ModelAndView>`: the whole page for a visit, the panel alone when htmx sends `HX-Request-Type: partial`, each with `Vary: HX-Request-Type`. |
| `templates/tour.html` | The page, and the panel fragment htmx swaps. `hkj:just` renders each link only where there is a step to go to. |
| `templates/demos.html` | One fragment for each feature the tour shows working. |
| `TourPagesTest.java` | Renders every page and panel, as a browser and htmx ask for them. |
| `TourSliceTest.java` | Renders the tour in a `@WebMvcTest` slice, which has the dialect too. |

The application needs four dependencies beside the starter:

```kotlin
implementation("io.github.higher-kinded-j:hkj-spring-boot-thymeleaf")
implementation("org.springframework.boot:spring-boot-starter-thymeleaf")
runtimeOnly("org.webjars.npm:htmx.org:4.0.2")
runtimeOnly("org.webjars:webjars-locator-lite")
```

The webjar locator lets the template load `/webjars/htmx.org/dist/htmx.min.js` without the version
in the path, and Spring Boot writes the versioned path into the page.

## Adding a panel

Each feature the tour shows working is one step with a demo. To add one, such as an expression
object for another Higher-Kinded-J type:

1. Add the values the demo reads to `Samples`.
2. Add a fragment that renders them to `templates/demos.html`.
3. Add a step to `Tour` that names the fragment as its demo.
4. Assert the rendered values in `TourPagesTest`.

The tour counts its steps itself, so nothing else changes.

## See also

- [Thymeleaf and htmx](https://higher-kinded-j.github.io/latest/spring/thymeleaf_and_htmx.html), the
  book's page on the module
- [Bean Validation and Views](https://higher-kinded-j.github.io/latest/spring/bean_validation_and_views.html),
  for how the starter renders a page controller's `Either`
- [The Spring integration's README](../README.md)
