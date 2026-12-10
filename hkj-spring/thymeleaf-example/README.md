# Thymeleaf and htmx Showcase

A short tour in four steps, built with Higher-Kinded-J, Thymeleaf and htmx. Run it, open it in a
browser, and click through.

```bash
./gradlew :hkj-spring:thymeleaf-example:bootRun   # http://localhost:8082
```

In a GitHub Codespace the dev container forwards port 8082, so the Ports tab opens it.

## What to try

- **Previous and Next.** htmx asks for the panel alone and swaps it into the page. The address bar
  follows, so the back button and a reload still work. The first step has no Previous link and the
  last has no Next: the page holds both as a `Maybe`, and the template reads them with `#maybe`.
- **Step 9.** The tour has no step 9, so the controller's `Either` is a `Left`. The starter renders
  it at 404, in the view the `Left` names, and htmx 4 swaps a 404 in like any other response.

## How it is built

| File | Role |
|---|---|
| `tour/Tour.java` | The steps. `page(number)` answers a `Maybe<StepPage>`. |
| `tour/StepPage.java` | A step with the steps either side of it, each a `Maybe<Step>`. |
| `tour/StepNotFound.java` | The `Left`. A `ViewCarrier`, so it names the view it renders in. |
| `tour/TourController.java` | Returns `Either<StepNotFound, String>`: the whole page for a visit, the panel alone when htmx sends `HX-Request-Type: partial`. |
| `templates/tour.html` | The page, and the panel fragment htmx swaps. `#maybe.orNull` binds each neighbour once on a `th:block`. |
| `TourPagesTest.java` | Renders every page and panel, as a browser and htmx ask for them. |

The application needs four dependencies beside the starter:

```kotlin
implementation("io.github.higher-kinded-j:hkj-spring-boot-thymeleaf")
implementation("org.springframework.boot:spring-boot-starter-thymeleaf")
runtimeOnly("org.webjars.npm:htmx.org:4.0.2")
runtimeOnly("org.webjars:webjars-locator-lite")
```

The webjar locator lets the template load `/webjars/htmx.org/dist/htmx.min.js` without the version
in the path, and Spring Boot writes the versioned path into the page.

## See also

- [Thymeleaf and htmx](https://higher-kinded-j.github.io/latest/spring/thymeleaf_and_htmx.html), the
  book's page on the module
- [Bean Validation and Views](https://higher-kinded-j.github.io/latest/spring/bean_validation_and_views.html),
  for how the starter renders a page controller's `Either`
- [The Spring integration's README](../README.md)
