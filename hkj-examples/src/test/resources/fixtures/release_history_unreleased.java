// Fixture for hkj-book/src/release-history/unreleased.md
//
// The page opens with the "Coming in 0.7.0" band, whose lead card quotes the signature of the
// example application's sign-up method, which the OpenAPI module documents. Only the names that
// signature uses are declared here, with the shapes the example application gives them.
//
// NOTE: imports in a fixture serve the snippets it is spliced into. Spotless excludes
// src/test/resources/fixtures so an "unused import" cleanup cannot break fixtures
// (see build.gradle.kts).

import org.higherkindedj.hkt.either.Either;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.RequestBody;

sealed interface DomainError permits UserNotFoundError {}

record UserNotFoundError(String userId) implements DomainError {}

record User(String id, String email) {}

record SignupRequest(String email, String firstName, String lastName) {}
