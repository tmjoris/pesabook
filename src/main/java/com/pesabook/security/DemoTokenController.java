package com.pesabook.security;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;

/**
 * Hands out tokens to anyone, so the public sandbox can be tried with curl.
 *
 * Off unless pesabook.auth.demo-tokens is true. In a real deployment tokens
 * come from the identity provider and this endpoint does not exist.
 */
@RestController
@ConditionalOnProperty(name = "pesabook.auth.demo-tokens", havingValue = "true")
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

    public DemoTokenController(TokenIssuer issuer) {
        this.issuer = issuer;
    }

    @PostMapping("/v1/demo/tokens")
    @ResponseStatus(HttpStatus.CREATED)
    public TokenResponse issue(@Valid @RequestBody TokenRequest request) {
        if (!Scopes.ALL.containsAll(request.scopes())) {
            throw new IllegalArgumentException("scopes must be drawn from " + Scopes.ALL);
        }
        List<String> scopes = request.scopes().stream().sorted().toList();
        return new TokenResponse(issuer.issue(request.subject(), scopes), "Bearer",
                TokenIssuer.LIFETIME.toSeconds(), scopes);
    }
}
