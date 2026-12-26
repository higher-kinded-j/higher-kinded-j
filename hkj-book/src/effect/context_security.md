<!-- description: Carry the signed-in user through a Java request with SecurityContext, check roles and permissions where the work is done, and know which forked work sees the principal. -->

# SecurityContext: Authentication and Authorisation Patterns

<!-- source: Quint (Robert Shaw), Jaws (Universal Pictures, 1975), directed by Steven Spielberg, the USS Indianapolis speech; wording as in the Daily Jaws transcript; other transcripts have "a shark, he's got" -->
> *"The thing about a shark is he's got lifeless eyes. Black eyes. Like a doll's eyes. When he comes at ya, doesn't seem to be livin'... until he bites ya."*
>
> — Quint, *Jaws*

The unauthorised request looks just like any other. Same headers, same format, same endpoint. It doesn't seem malicious, until it's accessing data it shouldn't, performing actions reserved for administrators, or exfiltrating information that will cost you millions. By the time you notice, the damage is done.

<!-- source: Cormac McCarthy, No Country for Old Men (2005); wording checked in the novel -->
> *"You think when you wake up in the mornin yesterday dont count. But yesterday is all that does count."*
>
> — Cormac McCarthy, *No Country for Old Men*

Yesterday's unvalidated request is today's security incident. Yesterday's missing role check is today's data breach. So carry the signed-in user with the request, and check that user's rights again at each boundary.

`SecurityContext` provides patterns for propagating authentication state and performing authorisation checks within the scoped context system. [`Par`](../monads/vtask_monad.md#parallel-composition-with-par) and [`Scope`](../monads/vtask_scope.md) run tasks at the same time on virtual threads, and a check in a task they fork reads the same user as the code that forked it. [Security Context in Concurrent Operations](#security-context-in-concurrent-operations) names the threads that see no user.

~~~admonish info title="What You'll Learn"
- Propagating authentication state through concurrent operations
- Implementing role-based access control with `hasRole` and `requireRole`
- Guarding operations with authorisation checks
- Handling unauthenticated and anonymous contexts safely
- Propagating authentication tokens to downstream services
- Combining security context with request context
~~~

~~~admonish example title="Example Code"
- [SecurityContextExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/context/SecurityContextExample.java) - Complete security pattern examples
~~~

---

## The SecurityContext Utility Class

`SecurityContext`, in `org.higherkindedj.hkt.context`, provides pre-defined `ScopedValue` instances for authentication and authorisation. It is not Spring Security's class of the same name, and binding one does not set the other:

| Key | Type | Holds |
|---|---|---|
| `PRINCIPAL` | `Principal` | The authenticated user, or `null` for an anonymous one |
| `ROLES` | `Set<String>` | The roles granted to the user: an empty set for an anonymous one |
| `PERMISSIONS` | `Set<String>` | The permissions granted to the user, such as `document:read`, for a system that needs more than roles |
| `AUTH_TOKEN` | `String` | The token to send to downstream services, typically a JWT or an OAuth token |
| `SESSION_ID` | `String` | The session, for audit and tracking |

~~~admonish warning title="Security Principle: Defence in Depth"
Never rely solely on context propagation for security. Always:
1. Validate authentication at system boundaries (API gateway, filters)
2. Check authorisation before sensitive operations
3. Log security-relevant events with full context
4. Assume any layer could be bypassed and verify at each level
~~~

---

## Principal: User Identity

The `PRINCIPAL` represents the authenticated user. It can be:
- **Non-null**: An authenticated user
- **Null**: An anonymous/unauthenticated user
- **Unbound**: No security context reached this thread. Either nothing established one, which is a configuration error, or the code runs on [a thread that sees no user](#security-context-in-concurrent-operations)

A `Context` always gives a value, so `Context.ask(PRINCIPAL)` fails for an anonymous user. Read the principal with `asks`, as `isAuthenticated` and `principalIfPresent` do.

### Defining a Principal

<!-- verify -->
```java
/**
 * Simple principal implementation.
 * Extend with additional claims as needed.
 */
public record UserPrincipal(
    String id,
    String username,
    String email,
    Instant authenticatedAt
) implements Principal {

    @Override
    public String getName() {
        return username;
    }
}
```

### Establishing Security Context {#establishing-security-context}

At your authentication boundary (filter, interceptor):

<!-- verify -->
```java
public class SecurityFilter implements Filter {

    private final AuthenticationService authService = new AuthenticationService();

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
            throws IOException, ServletException {

        HttpServletRequest request = (HttpServletRequest) req;

        // Attempt authentication
        AuthResult authResult = authService.authenticate(request);

        // Establish security context
        ScopedValue.where(SecurityContext.PRINCIPAL, authResult.principal())
            .where(SecurityContext.ROLES, authResult.roles())
            .where(SecurityContext.PERMISSIONS, authResult.permissions())
            .where(SecurityContext.AUTH_TOKEN, authResult.token())
            .where(SecurityContext.SESSION_ID, authResult.sessionId())
            .run(() -> {
                try {
                    chain.doFilter(req, res);
                } catch (IOException | ServletException e) {
                    throw new RuntimeException(e);
                }
            });
    }
}

record AuthResult(
    Principal principal,      // null if anonymous
    Set<String> roles,        // empty if anonymous
    Set<String> permissions,  // empty if anonymous
    String token,             // null if anonymous
    String sessionId          // always present for tracking
) {
    static AuthResult anonymous(String sessionId) {
        return new AuthResult(null, Set.of(), Set.of(), null, sessionId);
    }
}
```

---

## Authentication Checks

Each check on this page returns a [`Context`](../monads/context_scoped.md), which does nothing until it runs. So a statement such as `SecurityContext.requireRole("ADMIN");` on its own checks nobody. Chain the guarded work onto the check and turn it into a [`VTask`](../monads/vtask_monad.md), as the examples do, or call `run()` on it.

### isAuthenticated: Query Authentication State

`isAuthenticated()` gives `true` for an authenticated user and `false` for an anonymous one. Branch on it inside the task, so the check reads the user when the task runs:

<!-- verify -->
```java
VTask<Response> handleRequest(Request request) {
    return SecurityContext.isAuthenticated()
        .toVTask()
        .flatMap(authenticated -> authenticated
            ? handleAuthenticatedRequest(request)
            : handleAnonymousRequest(request));
}
```

### requireAuthenticated: Enforce Authentication

`requireAuthenticated()` gives the principal, and fails with `SecurityContext.UnauthenticatedException` for an anonymous user. Use it to protect an endpoint:

<!-- verify -->
```java
VTask<UserProfile> getMyProfile() {
    return SecurityContext.requireAuthenticated()
        .map(principal -> profileService.getProfile(principal.getName()))
        .toVTask();
}
```

### principalIfPresent: Optional Access

`principalIfPresent()` gives the principal as a `Maybe`, which is `Nothing` for an anonymous user. Use it for a feature that serves both:

<!-- verify -->
```java
VTask<String> getGreeting() {
    return SecurityContext.principalIfPresent()
        .map(maybePrincipal -> maybePrincipal
            .map(p -> "Welcome back, " + p.getName() + "!")
            .orElse("Welcome, guest!"))
        .toVTask();
}
```

---

## Role-Based Access Control

### hasRole: Query Role Membership

`hasRole(role)` gives `true` when the user has the role. `hasAnyRole(roles...)` asks for at least one of several roles, and `hasAllRoles(roles...)` for every one. An anonymous user has an empty set of roles, so a check for any role gives `false`.

### Using Role Checks for Conditional Logic

<!-- verify -->
```java
VTask<DashboardData> getDashboard() {
    return SecurityContext.hasRole("ADMIN")
        .flatMap(isAdmin -> isAdmin
            ? Context.<Set<String>, DashboardData>succeed(getAdminDashboard())
            : Context.<Set<String>, DashboardData>succeed(getUserDashboard()))
        .toVTask();
}

VTask<List<MenuItem>> getMenuItems() {
    return SecurityContext.hasAnyRole("ADMIN", "MANAGER")
        .map(canManage -> {
            List<MenuItem> items = new ArrayList<>();
            items.add(MenuItem.HOME);
            items.add(MenuItem.PROFILE);

            if (canManage) {
                items.add(MenuItem.REPORTS);
                items.add(MenuItem.SETTINGS);
            }

            return items;
        })
        .toVTask();
}
```

### requireRole: Enforce Role Membership

`requireRole(role)`, `requireAnyRole(roles...)` and `requireAllRoles(roles...)` make the same checks, and give `Unit` when the check passes. When it does not, they fail with `SecurityContext.UnauthorisedException`, whose message names the roles required.

### Using requireRole as a Guard

<!-- verify -->
```java
// Pattern: Guard clause at the start of a method
VTask<Report> generateFinancialReport(ReportRequest request) {
    return SecurityContext.requireRole("FINANCE")
        .flatMap(_ -> Context.<Set<String>, Report>succeed(reportService.generate(request)))
        .toVTask();
}

// Pattern: Guard with detailed error
VTask<Unit> deleteUser(String userId) {
    return SecurityContext.requireRole("ADMIN")
        // Only a refusal becomes a ForbiddenException. An unbound key stays the error it is
        .mapError(e -> e instanceof SecurityContext.UnauthorisedException
            ? new ForbiddenException("Cannot delete user: " + e.getMessage())
            : e)
        .flatMap(_ -> Context.<Set<String>, Unit>succeed(userService.delete(userId)))
        .toVTask();
}

// Pattern: Multiple guards combined
VTask<AuditLog> viewAuditLog(String resourceId) {
    return SecurityContext.requireAnyRole("ADMIN", "AUDITOR")
        .flatMap(_ -> Context.<Set<String>, AuditLog>succeed(auditService.getLog(resourceId)))
        .toVTask();
}
```

---

## Permission-Based Access Control

For systems needing finer granularity than roles, `hasPermission(permission)` and `requirePermission(permission)` check `PERMISSIONS` as `hasRole` and `requireRole` check `ROLES`:

<!-- verify -->
```java
VTask<Document> readDocument(String documentId) {
    return SecurityContext.requirePermission("document:read")
        .flatMap(_ -> Context.<Set<String>, Document>succeed(documentService.get(documentId)))
        .toVTask();
}

VTask<Unit> updateDocument(String documentId, DocumentUpdate update) {
    return SecurityContext.requirePermission("document:write")
        .flatMap(_ ->
            Context.<Set<String>, Unit>succeed(documentService.update(documentId, update)))
        .toVTask();
}

VTask<Unit> deleteDocument(String documentId) {
    return SecurityContext.requirePermission("document:delete")
        .flatMap(_ -> Context.<Set<String>, Unit>succeed(documentService.delete(documentId)))
        .toVTask();
}
```

---

## Resource-Level Authorisation

Beyond role/permission checks, you often need to verify access to specific resources:

<!-- verify -->
```java
public class DocumentAuthorisation {

    /**
     * Check if the current user can access a specific document.
     */
    public Context<Principal, Boolean> canAccess(Document document) {
        return SecurityContext.principalIfPresent()
            .map(maybePrincipal -> maybePrincipal
                .map(principal -> isOwnerOrShared(principal, document))
                .orElse(document.isPublic()));
    }

    /**
     * Require access to a specific document.
     */
    public Context<Principal, Document> requireAccess(Document document) {
        return canAccess(document).flatMap(allowed -> allowed
            ? Context.succeed(document)
            : Context.fail(new ForbiddenException(
                "Access denied to document: " + document.id())));
    }

    private boolean isOwnerOrShared(Principal principal, Document document) {
        return document.ownerId().equals(principal.getName())
            || document.sharedWith().contains(principal.getName());
    }
}

// Usage
public VTask<Document> getDocument(String documentId) {
    return VTask.delay(() -> documentRepository.findById(documentId))
        .flatMap(document -> documentAuth.requireAccess(document).toVTask());
}
```

---

## Token Propagation to Downstream Services

When calling external services, propagate authentication tokens:

<!-- verify -->
```java
public class AuthenticatedHttpClient {
    // The JDK's client, not the inbound request this page reads context out of.
    private final java.net.http.HttpClient httpClient =
        java.net.http.HttpClient.newHttpClient();

    /**
     * Make an authenticated HTTP request.
     * Automatically includes the auth token from security context.
     */
    public <T> VTask<T> get(String url, Class<T> responseType) {
        return VTask.of(() -> {
            java.net.http.HttpRequest.Builder builder = java.net.http.HttpRequest.newBuilder()
                .uri(URI.create(url))
                .GET();

            // Propagate auth token if present
            if (SecurityContext.AUTH_TOKEN.isBound()) {
                String token = SecurityContext.AUTH_TOKEN.get();
                if (token != null) {
                    builder.header("Authorization", "Bearer " + token);
                }
            }

            // Also propagate trace context
            if (RequestContext.TRACE_ID.isBound()) {
                builder.header("X-Trace-ID", RequestContext.TRACE_ID.get());
            }

            java.net.http.HttpResponse<String> response = httpClient.send(
                builder.build(),
                java.net.http.HttpResponse.BodyHandlers.ofString());

            return Fixture.parseResponse(response, responseType);
        });
    }

    /**
     * Make a request with explicit token override.
     * Useful for service-to-service calls with different credentials.
     */
    public <T> VTask<T> getWithToken(String url, String token, Class<T> responseType) {
        // Bind inside the task, so the request is sent when the task runs, not when it is built
        return () -> ScopedValue
            .where(SecurityContext.AUTH_TOKEN, token)
            .call(get(url, responseType)::execute);
    }
}
```

---

## Security Context in Concurrent Operations

`SecurityContext` registers its keys, so a task that `Scope` or `Par` forks sees the user the forking thread has bound. [Register a key of your own](../monads/context_scoped.md#a-key-of-your-own) the same way. The binding must be in place when the task runs, not when `validateOrder` builds it:

<!-- verify -->
```java
VTask<OrderValidation> validateOrder(Order order) {
    // Each forked task sees the keys bound where this task runs
    return Scope.<ValidationResult>allSucceed()
        // Has access to PRINCIPAL, ROLES, etc.
        .fork(validateInventory(order))
        // Also has security context
        .fork(validatePaymentMethod(order))
        // Security context available here too
        .fork(validateShippingAddress(order))
        .join()
        .map(OrderValidation::combine);
}

VTask<ValidationResult> validatePaymentMethod(Order order) {
    return VTask.delay(() -> {
        // Can check permissions for payment validation
        Principal principal = SecurityContext.PRINCIPAL.get();
        if (principal == null) {
            return ValidationResult.failure("Authentication required for payment");
        }

        // Verify the payment method belongs to the user
        if (!paymentService.belongsTo(order.paymentMethodId(), principal.getName())) {
            return ValidationResult.failure("Payment method does not belong to user");
        }

        return ValidationResult.success();
    });
}
```

```
┌──────────────────────────────────────────────────────────────────────┐
│              Security Context Propagation in Scope                   │
│                                                                      │
│   Authentication Filter                                              │
│   ┌──────────────────────────────────────────────────────────────┐   │
│   │ ScopedValue.where(PRINCIPAL, user)                           │   │
│   │            .where(ROLES, Set.of("USER", "CUSTOMER"))         │   │
│   │            .where(AUTH_TOKEN, "jwt-token-xyz")               │   │
│   └──────────────────────┬───────────────────────────────────────┘   │
│                          │                                           │
│                          ▼                                           │
│   Order Service                                                      │
│   ┌──────────────────────────────────────────────────────────────┐   │
│   │ Scope.allSucceed()                                           │   │
│   │   │                                                          │   │
│   │   ├── fork(validateInventory)                                │   │
│   │   │      PRINCIPAL = user ✓                                  │   │
│   │   │      ROLES = ["USER","CUSTOMER"] ✓                       │   │
│   │   │                                                          │   │
│   │   ├── fork(validatePayment)                                  │   │
│   │   │      PRINCIPAL = user ✓                                  │   │
│   │   │      AUTH_TOKEN = "jwt-token-xyz" ✓                      │   │
│   │   │                                                          │   │
│   │   └── fork(validateShipping)                                 │   │
│   │          PRINCIPAL = user ✓                                  │   │
│   │          Can call hasRole("CUSTOMER") ✓                      │   │
│   │                                                              │   │
│   └──────────────────────────────────────────────────────────────┘   │
│                                                                      │
└──────────────────────────────────────────────────────────────────────┘
```

On an `IOPath`, a `VTaskPath` or a `VResultPath`, a retry, a bulkhead, a timeout and a circuit breaker run their work on the thread that runs the path, so they see its user too. When a controller returns a `VTaskPath` or a `VStreamPath`, the Spring Boot starter runs it on another thread and [carries the user onto it](context_request.md#a-controller-that-returns-a-path).

~~~admonish warning title="Threads that see no user"
`runAsync`, `detachOnCancel` and a `VStreamPath`'s `parEvalMapUnordered` run their work on a thread that nothing carries the keys to. [Integration with VTask and Scope](context_request.md#integration-with-vtask-and-scope) lists the Path operators, and [Which threads see a binding](../monads/context_scoped.md#which-threads-see-a-binding) the stream ones.

A `requireRole` there fails with a `NoSuchElementException`, not an `UnauthorisedException`, so the call is refused with an error rather than a 403. Code that asks `isBound()` first gets no such warning: the [HTTP client](#token-propagation-to-downstream-services) sends no token, and the [audit log](#audit-logging-with-security-context) names the user `unknown`.
~~~

---

## Audit Logging with Security Context

Log security-relevant events with full context. An unbound `PRINCIPAL` is not an anonymous user, so the log keeps the two apart:

<!-- verify -->
```java
public class SecurityAuditLogger {
    private static final ContextLogger log = new ContextLogger(SecurityAuditLogger.class);

    public void logAccess(String resource, String action) {
        String sessionId = SecurityContext.SESSION_ID.isBound()
            ? SecurityContext.SESSION_ID.get()
            : "no-session";

        log.info("AUDIT: user={} session={} action={} resource={}",
            userName(), sessionId, action, resource);
    }

    public void logAccessDenied(String resource, String action, String reason) {
        log.warn("AUDIT_DENIED: user={} action={} resource={} reason={}",
            userName(), action, resource, reason);
    }

    private static String userName() {
        if (!SecurityContext.PRINCIPAL.isBound()) {
            return "unknown";  // No security context reached this thread
        }
        Principal principal = SecurityContext.PRINCIPAL.get();
        return principal != null ? principal.getName() : "anonymous";
    }

    public void logAuthenticationSuccess(Principal principal) {
        log.info("AUTH_SUCCESS: user={} at={}",
            principal.getName(),
            Instant.now());
    }

    public void logAuthenticationFailure(String attemptedUsername, String reason) {
        log.warn("AUTH_FAILURE: attempted_user={} reason={} at={}",
            attemptedUsername, reason, Instant.now());
    }
}
```

---

## Exception Types

The checks throw two exceptions of the library's own. Both are nested in `SecurityContext`, and both extend `RuntimeException`:

| Exception | Thrown by | Answer with |
|---|---|---|
| `SecurityContext.UnauthenticatedException` | `requireAuthenticated()` | 401 |
| `SecurityContext.UnauthorisedException` | `requireRole`, `requireAnyRole`, `requireAllRoles`, `requirePermission` | 403 |

Nothing sets that status for you. Catch them around the call that runs the work, as [the request handler](#combining-security-and-request-context) does. When a path that a controller returns fails with one, the Spring Boot starter makes that call, and answers with its failure status, 500 by default. To answer 403 there, turn the refusal into an exception of your own with `mapError`, as [the `deleteUser` guard](#using-requirerole-as-a-guard) does, and put `@ErrorStatus(403)` on it. [Error Status Mapping](../spring/spring_boot_integration.md#error-status-mapping) describes the annotation.

Define your own for a failure they do not cover, such as access to one resource:

<!-- verify -->
```java
/** Thrown when access to a specific resource is denied. */
public final class ForbiddenException extends RuntimeException {
    public ForbiddenException(String message) {
        super(message);
    }
}
```

---

## Combining Security and Request Context

Security context works alongside request context:

<!-- verify -->
```java
public class SecureRequestHandler {
    private static final ContextLogger log = new ContextLogger(SecureRequestHandler.class);
    private final SecurityAuditLogger audit = new SecurityAuditLogger();

    public Response handle(HttpRequest request) {
        // Establish both contexts together
        AuthResult auth = Fixture.authenticate(request);

        return ScopedValue
            // Request context
            .where(RequestContext.TRACE_ID, request.traceId())
            .where(RequestContext.LOCALE, request.locale())
            .where(RequestContext.REQUEST_TIME, Instant.now())
            // Security context
            .where(SecurityContext.PRINCIPAL, auth.principal())
            .where(SecurityContext.ROLES, auth.roles())
            .where(SecurityContext.PERMISSIONS, auth.permissions())
            .where(SecurityContext.AUTH_TOKEN, auth.token())
            .where(SecurityContext.SESSION_ID, auth.sessionId())
            .call(() -> {
                log.info("Handling request");  // Has trace ID
                audit.logAccess(request.path(), request.method());  // Has principal

                try {
                    return processRequest(request);
                } catch (SecurityContext.UnauthenticatedException e) {
                    audit.logAccessDenied(request.path(), request.method(), e.getMessage());
                    return Response.unauthorized(e.getMessage());
                } catch (SecurityContext.UnauthorisedException | ForbiddenException e) {
                    audit.logAccessDenied(request.path(), request.method(), e.getMessage());
                    return Response.forbidden(e.getMessage());
                }
            });
    }

    private Response processRequest(HttpRequest request) {
        SecurityContext.requirePermission("document:read").run();  // Throws when it is missing
        return Response.ok(request.path());
    }
}
```

---

## Testing Security Patterns

### Testing Role Checks

<!-- verify -->
```java
@Test
void shouldAllowAdminAccess() {
    Principal admin = new UserPrincipal("1", "admin", "admin@example.com", Instant.now());

    Boolean result = ScopedValue
        .where(SecurityContext.PRINCIPAL, admin)
        .where(SecurityContext.ROLES, Set.of("ADMIN", "USER"))
        .call(() -> SecurityContext.hasRole("ADMIN").run());

    assertThat(result).isTrue();
}

@Test
void shouldDenyAccessWithoutRole() {
    Principal user = new UserPrincipal("2", "user", "user@example.com", Instant.now());

    Boolean result = ScopedValue
        .where(SecurityContext.PRINCIPAL, user)
        .where(SecurityContext.ROLES, Set.of("USER"))
        .call(() -> SecurityContext.hasRole("ADMIN").run());

    assertThat(result).isFalse();
}

@Test
void shouldThrowWhenRoleRequired() {
    Principal user = new UserPrincipal("2", "user", "user@example.com", Instant.now());

    assertThatThrownBy(() -> ScopedValue
        .where(SecurityContext.PRINCIPAL, user)
        .where(SecurityContext.ROLES, Set.of("USER"))
        .call(() -> SecurityContext.requireRole("ADMIN").run()))
        .isInstanceOf(SecurityContext.UnauthorisedException.class)
        .hasMessageContaining("ADMIN");
}
```

### Testing Anonymous Access

<!-- verify -->
```java
@Test
void shouldHandleAnonymousUser() {
    Boolean authenticated = ScopedValue
        .where(SecurityContext.PRINCIPAL, (Principal) null)
        .where(SecurityContext.ROLES, Set.of())
        .call(() -> SecurityContext.isAuthenticated().run());

    assertThat(authenticated).isFalse();
}

@Test
void shouldReturnEmptyMaybeForAnonymous() {
    Maybe<Principal> result = ScopedValue
        .where(SecurityContext.PRINCIPAL, (Principal) null)
        .call(() -> SecurityContext.principalIfPresent().run());

    assertThat(result.isNothing()).isTrue();
}
```

---

## Summary

| Method | Returns | Purpose |
|--------|---------|---------|
| `isAuthenticated()` | `Context<Principal, Boolean>` | Check if user is authenticated |
| `requireAuthenticated()` | `Context<Principal, Principal>` | Require authentication or fail |
| `principalIfPresent()` | `Context<Principal, Maybe<Principal>>` | Get principal optionally |
| `hasRole(role)` | `Context<Set<String>, Boolean>` | Check role membership |
| `hasAnyRole(roles...)` | `Context<Set<String>, Boolean>` | Check any role matches |
| `hasAllRoles(roles...)` | `Context<Set<String>, Boolean>` | Check all roles match |
| `requireRole(role)` | `Context<Set<String>, Unit>` | Require role or fail |
| `requireAnyRole(roles...)` | `Context<Set<String>, Unit>` | Require any role or fail |
| `requireAllRoles(roles...)` | `Context<Set<String>, Unit>` | Require all roles or fail |
| `hasPermission(perm)` | `Context<Set<String>, Boolean>` | Check permission |
| `requirePermission(perm)` | `Context<Set<String>, Unit>` | Require permission or fail |

~~~admonish info title="Hands-On Learning"
Practise security patterns in [Tutorial 04: SecurityContext Patterns](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/context/Tutorial04_SecurityContextPatterns.java) (10 exercises).
~~~

~~~admonish tip title="See Also"
- [Context Effect](../monads/context_scoped.md) - Core Context documentation
- [RequestContext Patterns](context_request.md) - Request tracing and metadata
- [Context vs ConfigContext](context_vs_config.md) - When to use each
- [VTask](../monads/vtask_monad.md) - Virtual thread effect type
~~~

---

**Previous:** [RequestContext](context_request.md)
**Next:** [Context vs ConfigContext](context_vs_config.md)
