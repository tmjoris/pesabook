package com.pesabook.security;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Set;

/**
 * Hands out tokens to anyone, so the public sandbox can be tried with curl.
 *
 * Answers 404 unless pesabook.auth.demo-tokens is true. In a real deployment
 * tokens come from the identity provider. The switch is read at runtime rather
 * than through a conditional bean, because a native image decides which beans
 * exist when it is compiled, and one binary should serve every environment.
 */
@RestController
public class DemoTokenController {

    public record TokenRequest(
            @NotBlank @Size(max = 64)
            @Pattern(regexp = "^[A-Za-z0-9._@-]+$", message = "letters, digits and . _ @ - only")
            String subject,
            @NotEmpty Set<String> scopes) {
    }

    public record TokenResponse(String accessToken, String tokenType, long expiresIn, List<String> scopes) {
    }

    private final TokenIssuer issuer;
    private final boolean enabled;

    public DemoTokenController(TokenIssuer issuer,
                               @Value("${pesabook.auth.demo-tokens:false}") boolean enabled) {
        this.issuer = issuer;
        this.enabled = enabled;
    }

    @PostMapping("/v1/demo/tokens")
    @ResponseStatus(HttpStatus.CREATED)
    public TokenResponse issue(@Valid @RequestBody TokenRequest request) {
        if (!enabled) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (!Scopes.ALL.containsAll(request.scopes())) {
            throw new IllegalArgumentException("scopes must be drawn from " + Scopes.ALL);
        }
        List<String> scopes = request.scopes().stream().sorted().toList();
        return new TokenResponse(issuer.issue(request.subject(), scopes), "Bearer",
                TokenIssuer.LIFETIME.toSeconds(), scopes);
    }
}
