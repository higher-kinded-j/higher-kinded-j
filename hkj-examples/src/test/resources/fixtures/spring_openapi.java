// Fixture for hkj-book/src/spring/openapi.md
//
// The page's controllers and error types are the reader's own, so they are declared here with the
// shapes the page assumes: the same DomainError and User as the Spring Boot Integration page.
//
// NOTE: imports in a fixture serve the snippets it is spliced into. Spotless excludes
// src/test/resources/fixtures so an "unused import" cleanup cannot break fixtures
// (see build.gradle.kts).

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import java.util.Optional;
import java.util.OptionalInt;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.spring.web.returnvalue.ErrorStatusResolver;
import org.higherkindedj.spring.web.returnvalue.ErrorTypeStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;

// ---------------------------------------------------------------------------------------------
// The reader's own domain, which the page quite properly elides.
// ---------------------------------------------------------------------------------------------

sealed interface DomainError permits UserNotFoundError, ValidationError {}

record UserNotFoundError(String userId) implements DomainError {}

record ValidationError(String field, String message) implements DomainError {}

record User(String id, String email) {}

record NewUserDto(String email) {}

record UserDto(String id, String email) {}

interface UserService {
  Either<DomainError, User> findById(String id);

  Either<DomainError, UserDto> create(NewUserDto dto);
}

class Fixture {
  static final UserService userService = sample();

  static <A> A sample() {
    throw new UnsupportedOperationException("a fixture value: snippets are compiled, not run");
  }
}
