This is a Spring Boot project that uses the Higher-Kinded-J library, version @HKJ_VERSION@, through its Gradle plugin, with the plugin's Spring Boot integration turned on.

`POST /api/signups` in `SignupController` takes a `SignupRequest` and answers with the `Member` it makes, but checks nothing. Make the controller method return a Higher-Kinded-J `ValidationPath`, so that Higher-Kinded-J's Spring Boot integration answers:

- a good request with 200 and the `Member` as JSON;
- a bad one with a 422 response that names every bad field at once, each error located by the name of its field in the request.

A field is bad when it is missing, or:

- `username` is blank, or is longer than 20 characters;
- `email` has no `@` in it;
- `age` is not a whole number from 18 to 130.

Leave the response to Higher-Kinded-J's Spring Boot integration: write no exception handler or controller advice, build no `ResponseEntity` or `ProblemDetail`, and throw no `ResponseStatusException` or `ErrorResponseException`.
