package com.pesabook.security;

import java.util.Set;

/**
 * What a token can be allowed to do.
 *
 * Reading, moving money and deciding on held money are separate scopes, because
 * the client that sends payments should not be the one that approves them.
 */
public final class Scopes {

    public static final String READ = "payments:read";
    public static final String WRITE = "payments:write";
    public static final String REVIEW = "payments:review";

    public static final Set<String> ALL = Set.of(READ, WRITE, REVIEW);

    private Scopes() {
    }
}
