// Fixture for hkj-book/src/spring/bean_validation_and_views.md
//
// The page's controllers and services are the reader's own, so they are declared here with the
// shapes the page assumes, in the Spring chapter's cast: User, UserRequest, DomainError and
// UserService. DomainError is a plain interface here, not the chapter's sealed one, because the
// page declares FormRejected as one more DomainError, and a snippet cannot join a sealed type.
//
// NOTE: imports in a fixture serve the snippets it is spliced into. Spotless excludes
// src/test/resources/fixtures so an "unused import" cleanup cannot break fixtures
// (see build.gradle.kts).

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.spring.http.HttpStatusCarrier;
import org.higherkindedj.spring.http.ViewCarrier;
import org.higherkindedj.spring.web.validation.BindingResults;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

record User(String id, String email, String firstName, String lastName) {}

record UserRequest(String email, String firstName, String lastName) {}

interface DomainError {}

record UserNotFoundError(String id) implements DomainError {}

record ValidationError(String field, String message) implements DomainError {}

record AuthorizationError(String detail) implements DomainError {}

// The page declares this rejection in one snippet and returns it from the next, which compiles on
// its own: this copy serves the second, and the first shadows it with its own.
record FormRejected(NonEmptyList<FieldError> errors, String viewName)
    implements DomainError, ViewCarrier {}

interface UserService {
  Either<DomainError, User> findById(String id);

  Either<DomainError, User> create(UserRequest request);

  Either<DomainError, User> update(String id, UserRequest request);
}

class Fixture {
  UserService userService;
}
