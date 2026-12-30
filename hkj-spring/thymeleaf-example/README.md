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
- **Book a table.** Leave out the name, give a guest an email address with no @, and write a long
  diet note. The form comes back at 422 with each error beside its field, and htmx swaps it in. Name
  both guests and the booking takes three seats, when two are left: that error is about the whole
  booking, so it shows above the form.

## How it is built

| File | Role |
|---|---|
| `tour/Tour.java` | The steps. `page(number)` answers a `Maybe<StepPage>`. A step may name a demo. |
| `tour/StepPage.java` | A step with the steps either side of it, each a `Maybe<Step>`. |
| `tour/StepNotFound.java` | The `Left`. A `ViewCarrier`, so it names the view it renders in. |
| `tour/Samples.java` | The values the demos read. |
| `tour/TourController.java` | Returns `Either<StepNotFound, ModelAndView>` from one handler. It takes a `PageOrFragment`, so a visit gets the whole page and htmx the panel alone. |
| `templates/tour.html` | The page, and the panel fragment htmx swaps. `hkj:just` renders each link only where there is a step to go to. |
| `templates/demos.html` | One fragment for each feature the tour shows working. |
| `booking/BookingForm.java` | The form as posted, every field a string. Its compact constructor gives a missing list or map an empty default. |
| `booking/Bookings.java` | The parser. Reports every problem at once, each `FieldError` at its path, as a mapper does. |
| `booking/FormRejected.java` | The form's `Left`. A `ViewCarrier` and an `HttpStatusCarrier`, so it shows the form again at 422. |
| `booking/BookingController.java` | Returns `Either<FormRejected, String>`. `BindingResults.reject` puts the errors in the form's `BindingResult`. |
| `templates/bookings.html` | The booking page, and the form fragment htmx swaps. |
| `messages.properties` | A message for one path of the form, in place of the parser's. |
| `TourPagesTest.java` | Renders every page and panel, as a browser and htmx ask for them. |
| `TourSliceTest.java` | Renders the tour in a `@WebMvcTest` slice, which has the dialect too. |
| `BookingPagesTest.java` | Posts the booking form, as a browser and htmx do, and reads each error beside its field. |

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
