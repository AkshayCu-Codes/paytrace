package io.github.akshaycu.paytrace;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.Duration;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Signing up, signing in and leaving. */
@RestController
@RequestMapping("/api")
class AccountController {

    record Credentials(@NotBlank @Email @Size(max = 254) String email, @NotNull @Size(min = 10, max = 72) String password) {
        String plainEmail() {
            return email.strip().toLowerCase(Locale.ENGLISH);
        }
    }

    record Session(boolean signedIn, String email, boolean demo, boolean ai) {}

    private final AccountRepository accounts;
    private final AuthenticationManager logins;
    private final PasswordEncoder passwords;
    private final Limits limits;
    private final boolean ai;
    private final HttpSessionSecurityContextRepository sessions = new HttpSessionSecurityContextRepository();

    AccountController(AccountRepository accounts, AuthenticationManager logins, PasswordEncoder passwords, Limits limits,
                      @Value("${paytrace.ai.enabled}") boolean ai) {
        this.accounts = accounts;
        this.logins = logins;
        this.passwords = passwords;
        this.limits = limits;
        this.ai = ai;
    }

    @GetMapping("/session")
    Session session(Principal owner) {
        if (owner == null) return new Session(false, null, false, ai);
        String email = accounts.emailOf(owner.getName()).orElse(null);
        return new Session(true, email, email == null, ai);
    }

    @PostMapping("/account")
    @ResponseStatus(HttpStatus.CREATED)
    void signUp(@Valid @RequestBody Credentials c, HttpServletRequest request, HttpServletResponse response) {
        // bcrypt reads at most 72 bytes, and some characters take more than one.
        if (c.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This password is too long. Use a shorter one.");
        }
        limit("sign-up:" + request.getRemoteAddr(), 20, Duration.ofHours(1));
        String id = accounts.create(c.plainEmail(), passwords.encode(c.password()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "This email already has an account. Log in instead."));
        signIn(authenticated(id, "ROLE_SHOP"), request, response);
    }

    @PostMapping("/account/demo")
    @ResponseStatus(HttpStatus.CREATED)
    void tryDemo(HttpServletRequest request, HttpServletResponse response) {
        limit("demo:" + request.getRemoteAddr(), 30, Duration.ofHours(1));
        signIn(authenticated(accounts.createDemo(), "ROLE_DEMO"), request, response);
    }

    @PostMapping("/session")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logIn(@Valid @RequestBody Credentials c, HttpServletRequest request, HttpServletResponse response) {
        limit("log-in:" + request.getRemoteAddr(), 100, Duration.ofMinutes(15));
        limit("log-in:" + request.getRemoteAddr() + ":" + c.plainEmail(), 10, Duration.ofMinutes(15));
        signIn(logins.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(c.plainEmail(), c.password())), request, response);
    }

    @DeleteMapping("/session")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logOut(HttpServletRequest request) {
        endSession(request);
    }

    @DeleteMapping("/account")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteAccount(Principal owner, HttpServletRequest request) {
        accounts.delete(owner.getName());
        endSession(request);
    }

    @ExceptionHandler
    ProblemDetail wrongLogin(AuthenticationException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, "The email or password is not right.");
    }

    @ExceptionHandler
    ProblemDetail invalid(MethodArgumentNotValidException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Enter a valid email address and a password of 10 to 72 characters.");
    }

    private void limit(String key, int max, Duration window) {
        if (!limits.allow(key, max, window)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many tries. Wait a while and try again.");
        }
    }

    private static Authentication authenticated(String id, String role) {
        var authorities = AuthorityUtils.createAuthorityList(role);
        return UsernamePasswordAuthenticationToken.authenticated(new User(id, "", authorities), null, authorities);
    }

    private void signIn(Authentication login, HttpServletRequest request, HttpServletResponse response) {
        // A new session, so an ID someone planted before the login is useless and no earlier shop's data is kept.
        endSession(request);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(login);
        SecurityContextHolder.setContext(context);
        sessions.saveContext(context, request, response);
    }

    private static void endSession(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null) session.invalidate();
        SecurityContextHolder.clearContext();
    }
}
